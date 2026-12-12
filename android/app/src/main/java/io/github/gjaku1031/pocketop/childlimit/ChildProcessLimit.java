package io.github.gjaku1031.pocketop.childlimit;

import io.github.gjaku1031.pocketop.pacesetter.PacesetterStatus;

/**
 * 안드로이드의 자식 프로세스 한도를 읽고 푸는 표 (#21). 안드로이드 API 를 쓰지 않는다 (JVM 시험).
 * <p>
 * 안드로이드 12 부터 시스템은 앱 프로세스의 자식(phantom process)을 기기 전체에서 32개까지만 두고, 넘으면 오래된 것부터 SIGKILL 한다.
 * KDE 데스크탑은 쉴 때도 30개쯤이라 한도에 걸려 D-Bus·KWin 같은 오래된 것부터 죽고 데스크탑이 꺼진다 (노트20 에서 40분에 3번).
 * 감시를 끄는 설정은 셸 권한으로만 쓸 수 있다. 읽기는 앱도 한다.
 * <p>
 * 명령과 판정은 DroidDeck 의 {@code core/PhantomProcessLimit.kt} (main {@code 31c9fed1c}, GPL-3.0)를 Java 로 옮긴 것이다. 다른 점:
 * 한도를 되살리는 쪽은 옮기지 않았고, 푼 뒤 확인을 같은 셸에서 한다. 상류는 0.8.0 부터 프로그램을 세지 않는 프로세스로 넘기는
 * 길이 먼저이고 이 길은 그것이 안 도는 세션의 것이다. 우리는 그 길이 아직 없다 (#73).
 */
public final class ChildProcessLimit {
    private ChildProcessLimit() { }

    /** 감시를 켜고 끄는 설정 (Settings.Global). 12L 부터 있다. "false" 면 개수 한도와 '뒤에서 CPU 를 많이 쓰는 자식 죽이기' 가 함께 꺼진다 */
    public static final String SETTING = "settings_enable_monitor_phantom_procs";
    /** 설정이 비어 있을 때 시스템이 대신 읽는 속성 (개발자 옵션의 기능 플래그가 같이 쓴다) */
    public static final String OVERRIDE_PROPERTY = "persist.sys.fflag.override." + SETTING;
    /** 안드로이드 12 (API 31) 에는 위 설정이 없어 한도 값 자체를 올린다 */
    static final int ANDROID_12 = 31;
    static final String MAX = "2147483647";

    public enum Status {
        /** 안드로이드 11 까지: 한도가 없다 */
        NOT_APPLICABLE,
        /** 감시가 꺼져 있다: 자식을 죽이지 않는다 */
        OFF,
        /** 감시가 켜져 있다 */
        ON,
        /** 값이 없다: 시스템 기본(켜짐)을 따른다. 안드로이드 12 에서 우리가 푼 적이 없을 때도 이것이다 */
        UNSET;

        /** 풀어야 하는가 */
        public boolean limited() { return this == ON || this == UNSET; }
    }

    /**
     * @param global   {@link #SETTING} 의 값 (없거나 못 읽었으면 null)
     * @param override {@link #OVERRIDE_PROPERTY} 의 값 (없으면 null 이나 빈 글)
     */
    public static Status status(int sdk, String global, String override) {
        if (sdk < ANDROID_12) return Status.NOT_APPLICABLE;
        String value = filled(global);
        if (value == null) value = filled(override);
        if (value == null) return Status.UNSET;
        return value.equals("false") || value.equals("0") ? Status.OFF : Status.ON;
    }

    private static String filled(String s) {
        if (s == null) return null;
        String t = s.trim().toLowerCase(java.util.Locale.ROOT);
        return t.isEmpty() || t.equals("null") ? null : t;
    }

    /**
     * 셸 하나로: 풀고, 풀렸는지 읽는다. 따옴표·치환 없이 {@code ;} 로만 잇는다 (adb shell 에 글 하나로 넘어간다).
     * 안드로이드 12 는 한도 값을 올리고 서버가 값을 되돌리지 않게 동기화를 끈다. 설정도 같이 써서 앱이 '푼 적 있음' 을 읽을 수 있게 한다
     * (12 는 이 설정을 보지 않는다).
     */
    public static String offCommand(int sdk) {
        String put = "settings put global " + SETTING + " false";
        if (sdk == ANDROID_12)
            return "device_config set_sync_disabled_for_tests persistent; device_config put activity_manager max_phantom_processes " + MAX
                    + "; " + put + "; device_config get activity_manager max_phantom_processes";
        return put + "; settings get global " + SETTING;
    }

    /** {@link #offCommand} 의 출력에서 풀렸는지: 마지막 줄이 읽은 값이다 (쓰기가 거절되면 그 앞에 오류 글이 붙는다) */
    public static boolean verified(int sdk, String out) {
        String last = "";
        for (String line : (out == null ? "" : out).split("\n")) if (!line.trim().isEmpty()) last = line.trim();
        return last.equals(sdk == ANDROID_12 ? MAX : "false");
    }

    /**
     * 기준 화면 일꾼의 상태가 '셸 길이 방금 됐다' 로 바뀌었는가: 페어링이 막 끝났거나(PAIRED) 걸기가 됐다(APPLIED).
     * 한도 풀기는 같은 셸 길(게스트 adb → 무선 디버깅)을 쓰므로 이때가 풀 수 있는 때다
     */
    public static boolean shellOpened(PacesetterStatus before, PacesetterStatus now) {
        return now != before && (now == PacesetterStatus.PAIRED || now == PacesetterStatus.APPLIED);
    }
}
