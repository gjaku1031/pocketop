package io.github.gjaku1031.pocketop;

import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.widget.BuiltinWidgets;
import io.github.gjaku1031.pocketop.widget.Widget;
import io.github.gjaku1031.pocketop.widget.WidgetEngine;
import io.github.gjaku1031.pocketop.widget.WidgetLayout;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 위젯 배치 화면에 무엇을 보이는지 (#120). 그리는 쪽은 {@link WidgetPage}. 안드로이드 클래스를 쓰지 않는다 (단위 시험).
 * 머리줄의 경고 글은 위젯이 아니라 여기에 없다 (ADR-0045 결정 8)
 */
final class WidgetPlaces {
    private static final Map<String, Integer> NAMES = Map.ofEntries(Map.entry("pocketop/clock", R.string.widget_clock), Map.entry("pocketop/battery", R.string.widget_battery),
            Map.entry("pocketop/usage", R.string.widget_usage), Map.entry("pocketop/usage-detail", R.string.widget_usage_detail),
            Map.entry("pocketop/panes", R.string.widget_panes), Map.entry("pocketop/alerts", R.string.widget_alerts),
            Map.entry("pocketop/top-clock", R.string.widget_clock), Map.entry("pocketop/top-battery", R.string.widget_battery),
            Map.entry("pocketop/bar-connect", R.string.widget_bar_connect), Map.entry("pocketop/bar-machine", R.string.widget_bar_machine),
            Map.entry("pocketop/bar-usage", R.string.widget_bar_usage), Map.entry("pocketop/bar-camera", R.string.widget_bar_camera),
            Map.entry("pocketop/bar-mic", R.string.widget_bar_mic), Map.entry("pocketop/bar-clock", R.string.widget_clock),
            Map.entry("pocketop/desk-usage", R.string.widget_usage), Map.entry("pocketop/desk-panes", R.string.widget_panes));

    private WidgetPlaces() { }

    /** 자리 하나. empty 는 위젯이 없을 때의 글이고 있으면 null. toggle 은 자리째로 끌 수 없으면 null */
    record Place(String title, String note, String empty, Toggle toggle, List<Row> rows) { }

    /** 자리째로 보이거나 끄는 스위치 (#140) */
    record Toggle(String name, String sub, boolean on) { }

    /**
     * 위젯 하나.
     *
     * @param owner 낸 확장. 앱의 것이면 null
     * @param up    앞으로 옮길 수 있다
     * @param why   멈춘 까닭. 멈추지 않았으면 null
     */
    record Row(String id, String name, String owner, boolean on, boolean up, boolean down, String why) { }

    /**
     * @param column 오른쪽 칸을 보인다
     * @param all    놓을 수 있는 위젯 모두 ({@link BuiltinWidgets#offered})
     * @param shown  지금 도는 것
     * @param owners 확장의 id → 보일 이름
     */
    static List<Place> of(boolean column, WidgetLayout layout, List<Widget> all, List<WidgetEngine.Shown> shown, Map<String, String> owners) {
        List<Row> side = rows(layout.items(Widget.Slot.DECK_SIDE, all), shown, owners), top = rows(layout.items(Widget.Slot.DECK_TOP, all), shown, owners);
        Toggle toggle = new Toggle(Texts.get(R.string.widgets_side_show), Texts.get(column ? R.string.widgets_side_on : R.string.widgets_side_off), column);
        List<Place> out = new ArrayList<>(List.of(new Place(Texts.get(R.string.widgets_side), null, null, toggle, side),
                new Place(Texts.get(R.string.widgets_top), Texts.get(R.string.widgets_top_note), top.isEmpty() ? Texts.get(R.string.widgets_top_empty) : null, null, top)));
        out.add(new Place(Texts.get(R.string.widgets_bar_start), Texts.get(R.string.widgets_bar_note), null, null, rows(layout.items(Widget.Slot.BAR_START, all), shown, owners)));
        out.add(new Place(Texts.get(R.string.widgets_bar_end), Texts.get(R.string.widgets_bar_end_note), null, null, rows(layout.items(Widget.Slot.BAR_END, all), shown, owners)));
        out.add(new Place(Texts.get(R.string.widgets_desk), Texts.get(R.string.widgets_desk_note), null, null, rows(layout.items(Widget.Slot.DESKTOP, all), shown, owners)));
        return out;
    }

    private static List<Row> rows(List<WidgetLayout.Item> items, List<WidgetEngine.Shown> shown, Map<String, String> owners) {
        List<Row> out = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            Widget w = items.get(i).widget();
            WidgetEngine.Failure why = null;
            for (WidgetEngine.Shown s : shown) if (s.widget().id().equals(w.id())) why = s.why();
            out.add(new Row(w.id(), name(w), owner(w, owners), items.get(i).on(), i > 0, i < items.size() - 1, why == null ? null : why(why)));
        }
        return out;
    }

    private static String name(Widget w) {
        Integer own = NAMES.get(w.id());
        return own != null ? Texts.get(own) : w.label() != null ? w.label() : w.id().substring(w.id().indexOf('/') + 1);
    }

    private static String owner(Widget w, Map<String, String> owners) {
        if (w.id().startsWith(BuiltinWidgets.OWNER)) return null;
        String id = w.id().substring(0, w.id().indexOf('/'));
        return Texts.get(R.string.widgets_owner, owners.getOrDefault(id, id));
    }

    private static String why(WidgetEngine.Failure f) {
        return Texts.get(switch (f) {
            case TIMEOUT -> R.string.widgets_why_timeout;
            case MISSING -> R.string.widgets_why_missing;
            case EXIT -> R.string.widgets_why_exit;
            case OUTPUT -> R.string.widgets_why_output;
        });
    }
}
