package io.github.gjaku1031.pocketop.guest;

/**
 * 데스크탑이 있는 폰에서 Wine 을 맞출지 정한다 (메인 결정 12-20, ADR-0071). Wine 은 데스크탑의 일부다: 켜고 끄는 스위치는 없다.
 * 데스크탑을 깔 때 함께 깔고, 이미 데스크탑이 있는 폰(Wine 이 없던 폰, 0.5.5 의 확장이 깐 폰, 앞 판에서 스위치로 켠 폰)은 앱이 뜰 때 맞춘다.
 * 판정은 표시 파일 하나가 아니라 실제 상태로: Hangover 가 지금 깔렸나(dpkg 상태), 감싸개 {@code /usr/local/bin/wine} 이 있나, 어느 FEX 인지 적혔나.
 * 앱이 깐 표시는 있는데 Hangover 가 없으면 사람이 지운 것이다({@code apt remove hangover-wine}): 저절로 다시 깔지도 권하지도 않는다.
 * 사람이 '다시 시도'(명령 {@code wine finish})를 하면 깐다 (리뷰 12-20).
 * 또 공식 FEX 를 받지 못하면 Hangover 에 든 FEX 로 둔다 ({@code var/lib/pocketop/wine-fex} 가 "hangover …"): 다음 앱 판에서 다시 받아 본다.
 * 그럴 때 앱이 뜨면 {@code pocketop-wine-install --finish} 를 {@link GuestInstall.Job#WINE_FINISH} 로 돌린다 (화면 이름 'Windows 프로그램 준비').
 * 도는 동안 데스크탑을 내린 채 두고({@link WineFinishHold}), 데스크탑이 이미 떠 있으면 닫지 않고 미룬다.
 * 옛 자료를 옮기는 것이 아니라 새 판의 설치를 마저 하는 것이다. Hangover 를 다시 받아야 하면 스크립트가 하지 않는다 (3 으로 끝남).
 * 실패하면 다음 실행에 다시 하되 앱의 판마다 {@link #MOST} 번까지. 실제로 돌리는 일은 {@link GuestInstall#wineFinishCheck}.
 */
public final class WineFinish {
    /** 앱의 판 하나에서 해 보는 수의 상한 */
    static final int MOST = 3;
    /**
     * 데스크탑을 붙잡아 두는 한도 (밀리초). 지나면 데스크탑을 열고 일은 이어진다.
     * 서버(망 약 3.7 MB/s)에서 잰 --finish 는 15~22초 (글꼴 12.6 MB·FEX 1.8 MB, apt 목록이 없으면 받는 것까지). 폰의 느린 망·dpkg 를 넉넉히 셈해 5분
     */
    static final long LIMIT_MS = 5 * 60_000L;
    /** 스크립트가 "할 수 없는 상태라 하지 않았다" 로 끝난 코드 (Wine 꺼짐, Hangover 판이 다름): 이 판에서는 다시 하지 않는다 */
    static final int CANNOT = 3;

    /** 할 일 */
    public enum Plan {
        /** 할 것이 없다: 데스크탑이 없거나, 이미 다 깔았거나, 사람이 지웠다 */
        NONE,
        /** 지금은 건너뛴다 (세지 않는다): 다른 우분투 일이 돌거나 망이 없다 */
        LATER,
        /** 이 판에서 이미 {@link #MOST} 번 해 보았다 */
        GAVE_UP,
        /**
         * Hangover(약 310 MB)를 받아야 하는데({@link #full}: 없거나 판이 다름) 모바일 데이터다: 저절로 받지 않고 Wi-Fi 의 다음 실행이나
         * '다시 시도' 를 기다린다 (세지 않는다). 데스크탑 설치의 모바일 데이터 확인과 같은 규칙
         */
        METERED,
        /** 데스크탑이 이미 떠 있다: 닫지 않고 다음 데스크탑 시작 전으로 미룬다 (세지 않는다) */
        DESKTOP_RUNNING,
        /** 돌린다 */
        RUN
    }

    private WineFinish() {}

    /**
     * @param desktop 데스크탑이 깔려 있다
     * @param hangover Hangover 가 지금 깔려 있다 (dpkg 상태). 없으면 처음부터 깐다 ({@link #full})
     * @param removed 사람이 지웠다 ({@link #removed}, 사람이 시켰으면 false)
     * @param cannotBefore 앞서 마저 깔기가 "할 수 없음" 으로 끝났다 (깔린 Hangover 의 판이 다름: 처음부터 깐다)
     * @param wrapper 감싸개 링크가 있다
     * @param fex 적힌 x86 번역기 ("fex-emu-wine 판" | "hangover 판"), 없으면 null
     * @param fexTriedNow 그 표시가 이 판의 앱이 깔린 뒤에 적혔다 (이 판에서 이미 받아 보았다)
     * @param busy 다른 우분투 일이 돌고 있다
     * @param online 인터넷에 닿는 망이 있다
     * @param metered 모바일 데이터처럼 받는 양을 세는 망이다
     * @param tries 이 판에서 해 본 수
     * @param desktopRunning 데스크탑이 떠 있다
     * @return 할 일
     */
    public static Plan plan(boolean desktop, boolean hangover, boolean removed, boolean cannotBefore, boolean wrapper, String fex, boolean fexTriedNow,
                            boolean busy, boolean online, boolean metered, int tries, boolean desktopRunning) {
        if (!desktop || removed) return Plan.NONE;
        boolean oldFex = fex != null && fex.startsWith("hangover") && !fexTriedNow;
        if (hangover && wrapper && fex != null && !oldFex) return Plan.NONE;
        if (tries >= MOST) return Plan.GAVE_UP;
        if (busy || !online) return Plan.LATER;
        if (full(hangover, cannotBefore) && metered) return Plan.METERED;
        if (desktopRunning) return Plan.DESKTOP_RUNNING;
        return Plan.RUN;
    }

    /**
     * @param hangover Hangover 가 깔려 있다
     * @param cannotBefore 앞서 마저 깔기가 "할 수 없음" 으로 끝났다 (깔린 Hangover 의 판이 다름)
     * @return 처음부터 깐다 (Hangover 를 받는다). 아니면 {@code --finish} (없는 것만, Hangover 는 받지 않음)
     */
    public static boolean full(boolean hangover, boolean cannotBefore) { return !hangover || cannotBefore; }

    /**
     * @param marked 앱이 Wine 을 다 깔고 적은 표시가 있다 ({@code var/lib/pocketop/wine-installed})
     * @param hangover Hangover 가 지금 깔려 있다 (dpkg 상태)
     * @return 사람이 지웠다 ({@code apt remove hangover-wine}): 앱이 깐 뒤 패키지만 없어졌다
     */
    public static boolean removed(boolean marked, boolean hangover) { return marked && !hangover; }

    /**
     * 한 번 돌린 뒤의 해 본 수
     * @param tries 돌리기 전에 센 수 (이번 것을 넣은 수)
     * @param code 스크립트의 끝 코드
     * @return 저장할 수. 할 수 없는 상태였으면 다시 하지 않게 상한으로
     */
    public static int after(int tries, int code) {
        return code == CANNOT ? MOST : tries;
    }
}
