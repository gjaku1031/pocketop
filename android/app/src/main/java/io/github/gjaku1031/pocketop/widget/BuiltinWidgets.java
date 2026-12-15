package io.github.gjaku1031.pocketop.widget;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/** 앱의 기본 위젯 (결정 23). 값은 앱에 든 원천이 낸다 */
public final class BuiltinWidgets {
    /**
     * 앱에 든 원천의 이름. 확장도 manifest 의 {@code builtin} 에 쓰므로 바꾸지 않는다. {@code panes} 는 오른쪽 칸의 패널 목록을 뺀 뒤에도(0.5.4)
     * 바탕의 패널 목록, 막대의 마스코트, 확장의 위젯이 쓴다
     */
    public static final String CLOCK = "clock", BATTERY = "battery", PHONE_USAGE = "phone-usage", PANES = "panes";
    /** 오른쪽 칸의 알림 목록 (#195). 앱만 그린다: 확장의 manifest 가 쓸 수 있는 원천이 아니다 (값은 엔진에 바뀐 때만 알리고, 줄은 {@code PhoneWidgets} 가 목록에서 읽는다) */
    public static final String ALERTS = "alerts";

    /** 앱의 위젯 id 앞머리. 확장의 id 가 될 수 없는 이름이다 (규격 3.1) */
    public static final String OWNER = "pocketop/";

    public static final List<Widget> ALL = List.of(
            side("clock", Widget.Shape.TEXT, CLOCK),
            side("battery", Widget.Shape.BATTERY, BATTERY),
            side("usage", Widget.Shape.BARS, PHONE_USAGE),
            side("usage-detail", Widget.Shape.LIST, PHONE_USAGE),
            side("alerts", Widget.Shape.LIST, ALERTS));
    /** 오른쪽 칸의 알림 목록 (#195): 새로 깐 사람과 업데이트한 사람 모두 처음부터 켜져 있다 */
    static final Widget SIDE_ALERTS = ALL.get(ALL.size() - 1);

    /**
     * 오른쪽 칸을 껐을 때만 있는 머리줄의 시계와 배터리 (#140). 전체 화면이라 안드로이드의 상태 줄이 안 보인다. 오른쪽 칸의 것과 다른 위젯이다:
     * 여기서 꺼도 칸을 다시 켜면 앞의 모습 그대로다
     */
    public static final List<Widget> WITHOUT_SIDE = List.of(
            new Widget(OWNER + "top-clock", Widget.Slot.DECK_TOP, Widget.Shape.TEXT, null, new Widget.Builtin(CLOCK)),
            new Widget(OWNER + "top-battery", Widget.Slot.DECK_TOP, Widget.Shape.BATTERY, null, new Widget.Builtin(BATTERY)));

    /**
     * 데스크탑 막대에 앱이 그리는 칩 (기획서 8.1, #159). 값과 모양은 {@code ui.DesktopBar} 가 내고 여기서는 켬·끔과 차례만 맡는다: 엔진에 넘기지 않는다.
     * 원천의 이름은 확장이 쓸 수 있는 것이 아니다. 배치에 없으면 켜진 것이다: 업데이트 전의 막대가 그대로 보인다
     */
    public static final List<Widget> BAR = List.of(bar("connect", Widget.Slot.BAR_START), bar("machine", Widget.Slot.BAR_END), bar("usage", Widget.Slot.BAR_END),
            bar("camera", Widget.Slot.BAR_END), bar("mic", Widget.Slot.BAR_END), bar("clock", Widget.Slot.BAR_END));

    /** 데스크탑 바탕의 앱 위젯 (#160). 막대의 칩처럼 배치에 없으면 켜진 것이다: 사람이 바탕에 위젯을 놓아야 보이는 자리라, 놓자마자 볼 것이 있게 */
    public static final List<Widget> DESK = List.of(
            new Widget(OWNER + "desk-usage", Widget.Slot.DESKTOP, Widget.Shape.BARS, null, new Widget.Builtin(PHONE_USAGE)),
            new Widget(OWNER + "desk-panes", Widget.Slot.DESKTOP, Widget.Shape.LIST, null, new Widget.Builtin(PANES)));

    private BuiltinWidgets() { }

    /** 배치에 없으면 켜진 것으로 치는 앱의 위젯 */
    static boolean onAtFirst(Widget w) { return w.equals(SIDE_ALERTS) || WITHOUT_SIDE.contains(w) || BAR.contains(w) || DESK.contains(w); }

    /** 오른쪽 칸을 켰을 때 놓을 수 있는 앱의 위젯 모두 */
    public static List<Widget> own() {
        List<Widget> all = new ArrayList<>(ALL);
        all.addAll(BAR);
        all.addAll(DESK);
        return all;
    }

    /**
     * 지금 놓을 수 있는 위젯 모두. 오른쪽 칸을 껐으면 그 칸의 위젯은 없다: 그리지도 값을 재지도 않는다 (#140)
     *
     * @param side 오른쪽 칸을 보인다
     * @param more 앱의 것이 아닌 위젯
     */
    public static List<Widget> offered(boolean side, Collection<Widget> more) {
        List<Widget> all = own();
        all.addAll(more);
        if (side) return all;
        all.removeIf(w -> w.slot() == Widget.Slot.DECK_SIDE);
        all.addAll(WITHOUT_SIDE);
        return all;
    }

    /** 막대 칩의 위젯 id. name = deck-bar.json 의 칩 id ({@code connect}, {@code machine}, …) */
    public static String barId(String name) { return OWNER + "bar-" + name; }

    /** 위젯의 id 를 차례대로 */
    public static List<String> ids(Collection<Widget> widgets) {
        List<String> out = new ArrayList<>();
        for (Widget w : widgets) out.add(w.id());
        return out;
    }

    private static Widget bar(String name, Widget.Slot slot) {
        return new Widget(barId(name), slot, Widget.Shape.CHIP, null, new Widget.Builtin("bar-" + name));
    }

    private static Widget side(String name, Widget.Shape shape, String source) {
        return new Widget(OWNER + name, Widget.Slot.DECK_SIDE, shape, null, new Widget.Builtin(source));
    }
}
