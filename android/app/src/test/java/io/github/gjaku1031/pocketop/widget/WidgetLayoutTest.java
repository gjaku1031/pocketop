package io.github.gjaku1031.pocketop.widget;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** 위젯 배치: 켜고 끄기와 차례 */
class WidgetLayoutTest {
    private static Widget ext(String id, Widget.Slot slot) { return new Widget(id, slot, Widget.Shape.TEXT, null, new Widget.Builtin("clock")); }

    private static List<Widget> with(Widget... more) {
        List<Widget> all = new ArrayList<>(BuiltinWidgets.ALL);
        all.addAll(List.of(more));
        return all;
    }

    private static List<String> side(WidgetLayout l, List<Widget> all) { return l.shown(Widget.Slot.DECK_SIDE, all).stream().map(Widget::id).toList(); }

    @Test void 처음_설치는_시계와_배터리만() {
        assertEquals(List.of("pocketop/clock", "pocketop/battery"), side(WidgetLayout.FIRST, BuiltinWidgets.ALL));
        assertEquals(List.of(), WidgetLayout.FIRST.shown(Widget.Slot.DECK_TOP, BuiltinWidgets.ALL));
    }

    @Test void 쓰던_사람은_앱의_위젯_넷을_그때_차례로() {
        assertEquals(List.of("pocketop/clock", "pocketop/battery", "pocketop/usage", "pocketop/usage-detail"), side(WidgetLayout.BEFORE_WIDGETS, BuiltinWidgets.ALL));
    }

    @Test void 새로_깐_확장의_위젯은_제_자리_끝에_켜진_채_붙는다() {
        Widget a = ext("example.a/one", Widget.Slot.DECK_SIDE), top = ext("example.a/two", Widget.Slot.DECK_TOP);
        assertEquals(List.of("pocketop/clock", "pocketop/battery", "example.a/one"), side(WidgetLayout.FIRST, with(a, top)));
        assertEquals(List.of(top), WidgetLayout.FIRST.shown(Widget.Slot.DECK_TOP, with(a, top)));
    }

    @Test void 끈_것은_꺼진_채로_남고_지운_확장은_돌아오면_그_차례로() {
        Widget a = ext("example.a/one", Widget.Slot.DECK_SIDE);
        WidgetLayout off = WidgetLayout.of(WidgetLayout.FIRST.turn(a.id(), false).save());
        assertEquals(List.of("pocketop/clock", "pocketop/battery"), side(off, with(a)));
        WidgetLayout first = WidgetLayout.of("example.a/one,pocketop/clock");
        assertEquals(List.of("pocketop/clock"), side(first, BuiltinWidgets.ALL));
        assertEquals(List.of("example.a/one", "pocketop/clock"), side(first, with(a)));
    }

    @Test void 모두_끄면_비고_처음으로_돌아가지_않는다() {
        WidgetLayout none = WidgetLayout.of(WidgetLayout.FIRST.turn("pocketop/clock", false).turn("pocketop/battery", false).save());
        assertEquals(List.of(), side(none, BuiltinWidgets.ALL));
        assertEquals(List.of(), side(WidgetLayout.of(""), BuiltinWidgets.ALL));
    }

    @Test void 꼴이_틀린_글은_처음_설치의_배치() {
        for (String s : new String[]{null, "a", "pocketop/clock,", "pocketop/clock,-pocketop/clock", "A/b", "--a/b", "a/b/c", "a/b c"}) {
            assertFalse(WidgetLayout.valid(s), s);
            assertEquals(WidgetLayout.FIRST.save(), WidgetLayout.of(s).save());
        }
        assertTrue(WidgetLayout.valid("-example.hello-widgets/up-time,pocketop/clock"));
    }
}
