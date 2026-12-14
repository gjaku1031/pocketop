package io.github.gjaku1031.pocketop.capability;

import io.github.gjaku1031.pocketop.capability.Readings.Found;

import java.util.Arrays;

/**
 * 삼성 DeX 가 있는지와 켜졌는지를 읽은 값으로 정한다 (#20). 안드로이드 API 를 쓰지 않는다 (단위 시험).
 * <ul>
 * <li>옛 DeX (One UI 7 까지): 시스템 서비스 {@code desktopmode} 가 있고, 상태도 거기서 읽는다.</li>
 * <li>새 DeX (안드로이드의 데스크톱 창 위에서 도는 것): 그 서비스가 없다. 있는지는 삼성의 기능 목록으로, 켜졌는지는 설정값 {@link #SETTING} 으로 안다.</li>
 * </ul>
 */
final class DexSigns {
    private DexSigns() { }

    /** 폰이 할 줄 아는 DeX 를 쉼표로 이은 삼성의 기능 이름 (예: {@code standalone,dual,wireless,newdex}) */
    static final String FEATURE = "SEC_FLOATING_FEATURE_COMMON_CONFIG_DEX_MODE";
    /** 모니터에 띄우는 DeX. 삼성 설정 앱도 이것으로 DeX 메뉴를 정한다 */
    private static final String DUAL = "dual";
    /** {@code Settings.System}: 1 이면 새 DeX 가 모니터에서 돈다. 화면을 그대로 비추는 동안은 0 이다 */
    static final String SETTING = "dex_on_external_display";
    /** 앱이 {@link #SETTING} 을 읽지 못할 때 셸로 */
    static final String COMMAND = "settings get system " + SETTING;

    /** @param modes {@link #FEATURE} 의 값. 읽지 못했으면 null */
    static boolean present(boolean service, String modes) {
        return service || modes != null && Arrays.stream(modes.split(",")).map(String::trim).anyMatch(DUAL::equals);
    }

    /** {@link #SETTING} 의 값이나 {@link #COMMAND} 의 출력. 한 번도 적히지 않았으면(null) 꺼진 것이다 */
    static Found on(String value) {
        String v = value == null ? "null" : value.trim();
        if (v.equals("null") || v.equals("0")) return Found.NO;
        return v.matches("\\d+") ? Found.YES : Found.UNKNOWN;
    }
}
