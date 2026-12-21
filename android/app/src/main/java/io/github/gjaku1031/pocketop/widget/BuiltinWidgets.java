package io.github.gjaku1031.pocketop.widget;

import java.util.List;

/**
 * 폰 화면의 위젯 (시계·배터리·사용량처럼 예전에 폰 화면에 박혀 있던 것을 위젯으로 걷은 것). 오른쪽 칸은 정해진 구성이고, 설정에서 칸을 열고 닫기만 한다 ({@code PocketopSettings.SIDE_COLUMN}, ADR-0069).
 * 값은 앱에 든 원천이 낸다
 */
public final class BuiltinWidgets {
    /** 앱에 든 원천의 이름 */
    public static final String CLOCK = "clock", BATTERY = "battery", PHONE_USAGE = "phone-usage";
    /** 오른쪽 칸의 알림 목록. 값은 엔진에 바뀐 때만 알리고, 줄은 {@code PhoneWidgets} 가 목록에서 읽는다 */
    public static final String ALERTS = "alerts";

    /** 앱의 위젯 id 앞머리 */
    public static final String OWNER = "pocketop/";

    /** 오른쪽 칸: 날짜와 시각 줄 끝의 배터리, 폰 사용량, 사용량 자세히, 알림 목록 */
    public static final List<Widget> SIDE = List.of(
            side("clock", Widget.Shape.TEXT, CLOCK),
            side("battery", Widget.Shape.BATTERY, BATTERY),
            side("usage", Widget.Shape.BARS, PHONE_USAGE),
            side("usage-detail", Widget.Shape.LIST, PHONE_USAGE),
            side("alerts", Widget.Shape.LIST, ALERTS));

    /** 오른쪽 칸을 닫았을 때 머리줄의 시계와 배터리. 전체 화면이라 안드로이드의 상태 줄이 안 보인다 */
    public static final List<Widget> WITHOUT_SIDE = List.of(
            new Widget(OWNER + "top-clock", Widget.Slot.PHONE_TOP, Widget.Shape.TEXT, null, CLOCK),
            new Widget(OWNER + "top-battery", Widget.Slot.PHONE_TOP, Widget.Shape.BATTERY, null, BATTERY));

    private BuiltinWidgets() { }

    /**
     * 지금 놓을 위젯 모두.
     *
     * @param side 오른쪽 칸을 보인다. 아니면 그 칸의 위젯은 그리지도 값을 재지도 않고, 머리줄의 시계와 배터리가 나온다
     * @return 오른쪽 칸의 것이나 머리줄의 것
     */
    public static List<Widget> shown(boolean side) { return side ? SIDE : WITHOUT_SIDE; }

    private static Widget side(String name, Widget.Shape shape, String source) {
        return new Widget(OWNER + name, Widget.Slot.PHONE_SIDE, shape, null, source);
    }
}
