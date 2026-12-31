package io.github.gjaku1031.pocketop.shellworker;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.util.List;

/**
 * 꽂는 순간의 셸 일을 일꾼 상주가 할 때 쓰는 고정 인자와 출력의 꼴 (door-narrow 2, ADR-0073 결정 2 개정). 출력은 앱의 셸 길이 받던 것과 같다:
 * 앱은 같은 코드로 읽는다 ({@code capability.ShellAnswer}, {@code childlimit.ChildProcessLimit.verified}, {@code capability.DexSigns.on}).
 * 시험이 셸 길의 꼴과 견준다. 안드로이드 클래스를 쓰지 않는다.
 */
@NotShown("상주가 앱에 넘기는 출력")
public final class WorkerOutputs {
    static final String AM = "/system/bin/am", PM = "/system/bin/pm", SERVICE = "/system/bin/service", SETTINGS = "/system/bin/settings",
            DEVICE_CONFIG = "/system/bin/device_config";
    /** {@code pacesetter.SecureSettingsGrant.PERMISSION} 와 같다 */
    public static final String SECURE_PERMISSION = "android.permission.WRITE_SECURE_SETTINGS";
    /** {@code capability.ShellAnswer.HAL} 와 같다 */
    public static final String HAL = "vendor.qti.hardware.display.config.IDisplayConfig/default";
    /** {@code capability.DexSigns.SETTING} 과 같다 */
    public static final String DEX_SETTING = "dex_on_external_display";
    /** {@code childlimit.ChildProcessLimit} 의 것과 같다 */
    public static final String CHILD_SETTING = "settings_enable_monitor_phantom_procs", CHILD_MAX = "2147483647";
    public static final int ANDROID_12 = 31;
    private static final String CAP_HEAD = "pocketop-capability ";
    /** 디버깅 설정 셋의 {@code Settings.Global} 열쇠 ({@code pacesetter.DebugFlag} 가 쓴다, ADR-0076) */
    public static final String USB_SETTING = "adb_enabled", WIRELESS_SETTING = "adb_wifi_enabled", DEVELOPER_SETTING = "development_settings_enabled";
    /** {@link #debugFlagsBlock} 의 줄 머리 */
    public static final String DEBUG_HEAD = "pocketop-debug ";
    static final List<String> DEBUG_SETTINGS = List.of(USB_SETTING, WIRELESS_SETTING, DEVELOPER_SETTING);

    private WorkerOutputs() { }

    /**
     * @param pkg 앱의 패키지 이름 (상주가 띄워질 때 받은 것)
     * @return {@code pm grant <pkg> WRITE_SECURE_SETTINGS}
     */
    static List<String> grantSecure(String pkg) { return List.of(PM, "grant", pkg, SECURE_PERMISSION); }

    /**
     * 가상 머신을 켤 권한 둘 ({@code vm.VmFacts.PERMISSIONS} 와 같다).
     *
     * @param pkg 앱의 패키지 이름 (상주가 띄워질 때 받은 것)
     * @return 차례대로 돌릴 {@code pm grant}
     */
    public static List<List<String>> grantVm(String pkg) {
        return List.of(List.of(PM, "grant", pkg, "android.permission.MANAGE_VIRTUAL_MACHINE"), List.of(PM, "grant", pkg, "android.permission.USE_CUSTOM_VIRTUAL_MACHINE"));
    }

    /** @return 앱의 메모리 한도가 켜져 있는지 읽는 인자. 안드로이드 17 부터 있는 명령이다 */
    public static List<String> memoryLimiter() { return List.of(AM, "memory-limiter", "status"); }

    /** @return HAL 서비스가 있는지 묻는 인자 */
    static List<String> halCheck() { return List.of(SERVICE, "check", HAL); }

    /**
     * 셸 길({@code capability.ShellAnswer.COMMAND})과 같은 출력.
     *
     * @param sfdo         {@code /system/bin/sfdo} 가 있다
     * @param serviceCheck {@code service check} 의 출력
     * @return {@code pocketop-capability sfdo=…} 줄과 (알면) {@code hal=…} 줄
     */
    public static String capabilityBlock(boolean sfdo, String serviceCheck) {
        StringBuilder b = new StringBuilder(CAP_HEAD).append("sfdo=").append(sfdo ? "yes" : "no").append('\n');
        String s = serviceCheck == null ? "" : serviceCheck;
        if (s.contains(": not found")) b.append(CAP_HEAD).append("hal=no\n");
        else if (s.contains(": found")) b.append(CAP_HEAD).append("hal=yes\n");
        return b.toString();
    }

    /**
     * 셸 길({@code childlimit.ChildProcessLimit.offCommand})과 같은 차례의 인자 배열들. 출력을 이어 붙이면 마지막 줄이 읽은 값이다.
     *
     * @param sdk 안드로이드 API 수준
     * @return 차례대로 돌릴 것
     */
    public static List<List<String>> childLimitOff(int sdk) {
        List<String> put = List.of(SETTINGS, "put", "global", CHILD_SETTING, "false");
        if (sdk == ANDROID_12) return List.of(
                List.of(DEVICE_CONFIG, "set_sync_disabled_for_tests", "persistent"),
                List.of(DEVICE_CONFIG, "put", "activity_manager", "max_phantom_processes", CHILD_MAX),
                put,
                List.of(DEVICE_CONFIG, "get", "activity_manager", "max_phantom_processes"));
        return List.of(put, List.of(SETTINGS, "get", "global", CHILD_SETTING));
    }

    /**
     * @param setting {@link #DEBUG_SETTINGS} 의 하나 (문으로 받은 글이 아니다)
     * @return 그 전역 설정을 읽는 인자
     */
    static List<String> debugFlag(String setting) { return List.of(SETTINGS, "get", "global", setting); }

    /**
     * 디버깅 설정 셋을 읽은 글 ({@code pacesetter.FlagReading#parse} 가 읽는다).
     *
     * @param values {@link #DEBUG_SETTINGS} 차례대로 {@code settings get} 의 출력
     * @return {@code pocketop-debug <열쇠>=<값>} 줄 셋
     */
    public static String debugFlagsBlock(List<String> values) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < DEBUG_SETTINGS.size(); i++) b.append(DEBUG_HEAD).append(DEBUG_SETTINGS.get(i)).append('=').append(values.get(i).trim()).append('\n');
        return b.toString();
    }

    /** @return DeX 설정을 읽는 인자 */
    static List<String> dex() { return List.of(SETTINGS, "get", "system", DEX_SETTING); }
}
