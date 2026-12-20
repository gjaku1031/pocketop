package io.github.gjaku1031.pocketop.guest;

/**
 * 이미 Wine 을 켠 폰에서 새 판의 설치를 마저 할지 정한다 (메인 결정 12-20, ADR-0071).
 * 0.6.0 부터 Wine 은 감싸개 {@code /usr/local/bin/wine}·공식 FEX·나눔 글꼴을 쓰는데, 앞 판에서 켠 Wine 에는 이것이 없다.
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
        /** 할 것이 없다: Wine 이 꺼져 있거나 이미 마저 깔았다 */
        NONE,
        /** 지금은 건너뛴다 (세지 않는다): 다른 우분투 일이 돌거나 망이 없다 */
        LATER,
        /** 이 판에서 이미 {@link #MOST} 번 해 보았다 */
        GAVE_UP,
        /** 데스크탑이 이미 떠 있다: 닫지 않고 다음 데스크탑 시작 전으로 미룬다 (세지 않는다) */
        DESKTOP_RUNNING,
        /** 돌린다 */
        RUN
    }

    private WineFinish() {}

    /**
     * @param wineOn 켜짐 표시가 있다
     * @param wrapper 감싸개 링크가 있다
     * @param fex 적힌 x86 번역기 ("fex-emu-wine 판" | "hangover 판"), 없으면 null
     * @param fexTriedNow 그 표시가 이 판의 앱이 깔린 뒤에 적혔다 (이 판에서 이미 받아 보았다)
     * @param busy 다른 우분투 일이 돌고 있다
     * @param online 인터넷에 닿는 망이 있다
     * @param tries 이 판에서 해 본 수
     * @param desktopRunning 데스크탑이 떠 있다
     * @return 할 일
     */
    public static Plan plan(boolean wineOn, boolean wrapper, String fex, boolean fexTriedNow, boolean busy, boolean online, int tries, boolean desktopRunning) {
        if (!wineOn) return Plan.NONE;
        boolean oldFex = fex != null && fex.startsWith("hangover") && !fexTriedNow;
        if (wrapper && fex != null && !oldFex) return Plan.NONE;
        if (tries >= MOST) return Plan.GAVE_UP;
        if (busy || !online) return Plan.LATER;
        if (desktopRunning) return Plan.DESKTOP_RUNNING;
        return Plan.RUN;
    }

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
