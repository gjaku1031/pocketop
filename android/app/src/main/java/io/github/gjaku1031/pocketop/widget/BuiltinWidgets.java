package io.github.gjaku1031.pocketop.widget;

import java.util.List;

/** 앱의 기본 위젯 (결정 23). 값은 앱에 든 원천이 낸다 */
public final class BuiltinWidgets {
    /** 앱에 든 원천의 이름. 확장도 manifest 의 {@code builtin} 에 쓰므로 바꾸지 않는다 */
    public static final String CLOCK = "clock", BATTERY = "battery", PHONE_USAGE = "phone-usage";

    /** 앱의 위젯 id 앞머리. 확장의 id 가 될 수 없는 이름이다 (규격 3.1) */
    public static final String OWNER = "pocketop/";

    public static final List<Widget> ALL = List.of(
            side("clock", Widget.Shape.TEXT, CLOCK),
            side("battery", Widget.Shape.BATTERY, BATTERY),
            side("usage", Widget.Shape.BARS, PHONE_USAGE),
            side("usage-detail", Widget.Shape.LIST, PHONE_USAGE));

    private BuiltinWidgets() { }

    private static Widget side(String name, Widget.Shape shape, String source) {
        return new Widget(OWNER + name, Widget.Slot.DECK_SIDE, shape, null, new Widget.Builtin(source));
    }
}
