package io.github.gjaku1031.pocketop.childlimit;

import io.github.gjaku1031.pocketop.pacesetter.PacesetterStatus;
import io.github.gjaku1031.pocketop.text.NotShown;

/**
 * 안드로이드의 자식 프로세스 한도를 읽고 푸는 표 (#21). 안드로이드 API 를 쓰지 않는다 (JVM 시험).
 * <p>
 * 안드로이드 12 부터 시스템은 앱 프로세스의 자식(phantom process)을 기기 전체에서 32개까지만 두고, 넘으면 오래된 것부터 SIGKILL 한다.
 * KDE 데스크탑은 쉴 때도 30개쯤이라 한도에 걸려 D-Bus·KWin 같은 오래된 것부터 죽고 데스크탑이 꺼진다 (노트20 에서 40분에 3번).
 * 감시를 끄는 설정은 {@code WRITE_SECURE_SETTINGS} 가 있어야 쓸 수 있다: 앱이 받아 두었으면 직접 쓰고, 아니면 셸로 쓴다 ({@link #lift}).
 * 읽기는 앱도 한다. 안드로이드 14 부터는 개발자 옵션의 "자식 프로세스 제한 사용 중지" 도 같은 것을 시스템 속성({@link #OVERRIDE_PROPERTY})으로 끈다.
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

    // ================= 데스크탑 설치 문턱 =================
    /** 데스크탑을 깔게 둘지: 열림, 한도가 켜져 있음(안 풀림), 풀렸는지 확인하지 못함 */
    public enum Gate {
        /** 한도가 없거나 풀렸다, 또는 셸 길이 있어 모니터를 꽂을 때 풀 수 있다 */
        OPEN,
        /** 한도가 켜져 있다고 읽었다 ({@link Status#ON}) */
        LIMITED,
        /**
         * 값이 없다 ({@link Status#UNSET}). 아무도 풀지 않은 폰이 이렇게 보이고, 개발자 옵션의 스위치를 켰어도 시스템 속성 읽기가
         * 막힌 폰이면 이렇게 보인다. 둘을 가를 길이 없어 막는 쪽으로 둔다
         */
        UNCONFIRMED
    }

    /**
     * 데스크탑 설치 문턱. 예전에는 "페어링했나" 만 봤다: 페어링한 사람은 모니터를 꽂을 때 셸로 풀리므로 그대로 연다.
     * 페어링하지 않았으면 이미 풀렸다고 읽힐 때만 연다 (받아 둔 권한으로 앱이 쓴 값, 다른 길로 푼 값, 개발자 옵션의 스위치).
     *
     * @param limit  지금 폰의 값 ({@link #status})
     * @param shell  셸 길이 있다 (가이드: 무선 디버깅을 쓰고 페어링함, 홈 타일: 무선 디버깅이 켜져 있음)
     * @return 열지, 막는다면 왜인지
     */
    public static Gate gate(Status limit, boolean shell) {
        if (!limit.limited() || shell) return Gate.OPEN;
        return limit == Status.ON ? Gate.LIMITED : Gate.UNCONFIRMED;
    }

    // ================= 푸는 길 =================
    /** 푸는 데 쓰는 폰 쪽 (앱은 {@code ChildProcessLimitKeeper}, 시험은 가짜) */
    public interface Phone {
        /** @return 지금 값 (못 읽으면 {@link Status#UNSET} 쪽으로 읽힌다) */
        Status read();

        /** @return {@code WRITE_SECURE_SETTINGS} 를 받아 두었다 (무선 디버깅에 처음 붙을 때 앱이 셸로 준다) */
        boolean granted();

        /**
         * 받아 둔 권한으로 {@link #SETTING} 에 "false" 를 쓴다 ({@code Settings.Global.putString}, 셸의 {@code settings put global} 과 같은 쓰기).
         *
         * @return 썼으면 null, 아니면 까닭 (로그용)
         */
        String writeDirect();

        /**
         * 셸에서 명령을 돌린다 ({@code PhoneCommand}: 게스트 adb → 이 폰의 무선 디버깅).
         *
         * @param command {@link #offCommand} 의 글
         * @return 돌았는지와 출력
         */
        Shell shell(String command);
    }

    /**
     * 셸 한 번의 결과.
     *
     * @param ran 셸에 붙어 명령이 돌았다
     * @param out 출력 (돌지 않았으면 빈 글)
     * @param why 돌지 않은 까닭 (돌았으면 빈 글)
     */
    public record Shell(boolean ran, String out, String why) { }

    /** 어느 길로 끝났는지 */
    public enum Way {
        /** 이미 풀려 있었거나 한도가 없는 안드로이드: 아무것도 하지 않았다 */
        ALREADY,
        /** 받아 둔 권한으로 앱이 직접 써서 풀었다 */
        DIRECT,
        /** 셸로 풀었다 */
        SHELL,
        /** 풀지 못했다 */
        FAILED
    }

    /**
     * 한 번 풀어 본 결과.
     *
     * @param way 어느 길로 끝났는지
     * @param log 로그 한 줄 (계기는 부른 쪽이 붙인다)
     */
    public record Lift(Way way, String log) { }

    /**
     * 한도를 푼다. 이미 풀려 있으면 아무것도 하지 않는다. 받아 둔 권한이 있으면 앱이 직접 쓰고 읽어 확인한다: 그러면 셸(무선 디버깅)에
     * 붙지 않는다. 권한이 없거나, 쓰기가 실패하거나, 쓴 뒤 풀렸다고 읽히지 않으면 예전처럼 셸로 푼다.
     * 안드로이드 12 는 한도 값이 {@code device_config} 에 있고 그 쓰기는 서명 권한이라 셸만 쓴다.
     *
     * @param sdk   안드로이드 API 수준
     * @param phone 폰 쪽
     * @return 끝난 길과 로그 한 줄
     */
    @NotShown("로그 한 줄")
    public static Lift lift(int sdk, Phone phone) {
        Status before = phone.read();
        if (!before.limited())
            return new Lift(Way.ALREADY, before == Status.OFF ? "자식 프로세스 감시가 꺼져 있음" : "이 안드로이드에는 자식 프로세스 한도가 없음");
        String direct = "";
        if (sdk != ANDROID_12 && phone.granted()) {
            String failed = phone.writeDirect();
            Status after = failed == null ? phone.read() : null;
            if (after == Status.OFF) return new Lift(Way.DIRECT, "자식 프로세스 한도를 풀었음 (받아 둔 권한으로 앱이 씀, 셸 없이)");
            direct = failed != null ? " · 앱이 직접 쓰지 못함: " + failed : " · 앱이 썼으나 읽은 값 " + after;
        }
        Shell r = phone.shell(offCommand(sdk));
        if (!r.ran()) return new Lift(Way.FAILED, "자식 프로세스 감시가 켜져 있음 (값 " + before + ") — 풀지 못함" + direct + " · 셸: " + r.why());
        if (verified(sdk, r.out())) return new Lift(Way.SHELL, "자식 프로세스 한도를 풀었음 (셸)" + direct);
        return new Lift(Way.FAILED, "자식 프로세스 한도를 풀지 못함" + direct + " · 셸의 답 — " + r.out().trim());
    }

    /**
     * 기준 화면 일꾼의 상태가 '셸 길이 방금 됐다' 로 바뀌었는가: 페어링이 막 끝났거나(PAIRED) 걸기가 됐다(APPLIED).
     * 한도 풀기는 같은 셸 길(게스트 adb → 무선 디버깅)을 쓰므로 이때가 풀 수 있는 때다
     */
    public static boolean shellOpened(PacesetterStatus before, PacesetterStatus now) {
        return now != before && (now == PacesetterStatus.PAIRED || now == PacesetterStatus.APPLIED);
    }
}
