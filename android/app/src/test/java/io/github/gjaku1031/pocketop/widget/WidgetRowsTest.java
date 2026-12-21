package io.github.gjaku1031.pocketop.widget;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.widget.Widget.Shape;
import io.github.gjaku1031.pocketop.widget.WidgetValue.Bar;
import io.github.gjaku1031.pocketop.widget.WidgetValue.Line;
import io.github.gjaku1031.pocketop.widget.WidgetValue.Tone;

import org.junit.jupiter.api.Test;

import java.util.List;

/** 위젯을 줄과 막대로 옮기는 규칙 */
class WidgetRowsTest {
    private static Widget w(String name, Shape shape) {
        return new Widget(BuiltinWidgets.OWNER + name, Widget.Slot.PHONE_SIDE, shape, "이름", "x");
    }

    private static List<String> rows(List<Widget> ws) {
        return WidgetRows.of(ws).stream().map(r -> String.join("+", r.stream().map(x -> x.id().substring(BuiltinWidgets.OWNER.length())).toList())).toList();
    }

    private static WidgetEngine.Shown shown(Shape shape, WidgetValue v) { return new WidgetEngine.Shown(w("a", shape), v); }

    @Test void 칸은_시계_줄_끝에_배터리_그_아래_막대와_줄() {
        assertEquals(List.of("clock+battery", "usage", "usage-detail", "alerts"), rows(BuiltinWidgets.SIDE));
    }

    @Test void 배터리는_바로_앞_글_줄에_붙고_글이_없으면_새_줄() {
        assertEquals(List.of("a+e", "b", "d"), rows(List.of(w("a", Shape.TEXT), w("e", Shape.BATTERY), w("b", Shape.BARS), w("d", Shape.BATTERY))));
    }

    @Test void 막대를_내지_않은_값은_값_하나가_막대_하나() {
        WidgetValue v = WidgetValue.of("40%", 0.4f, Tone.WARN);
        Bar one = new Bar("이름", 0.4f, Float.NaN, "40%", Tone.WARN);
        assertEquals(List.of(one), WidgetRows.bars(shown(Shape.BARS, v)));
        Bar cpu = new Bar("CPU", 0.1f, Float.NaN, "10%", Tone.NORMAL);
        assertEquals(List.of(cpu), WidgetRows.bars(shown(Shape.BARS, WidgetValue.panel(List.of(cpu), List.of()))));
        assertEquals(List.of(), WidgetRows.lines(shown(Shape.BARS, v)));
    }

    @Test void 값이_없으면_막대도_목록도_줄표() {
        assertEquals("—", WidgetRows.bars(shown(Shape.BARS, WidgetValue.NONE)).get(0).text());
        assertEquals(List.of(new Line("이름", "—", Tone.MUTED, "", Tone.MUTED)), WidgetRows.lines(shown(Shape.LIST, WidgetValue.NONE)));
        assertTrue(WidgetRows.bars(shown(Shape.LIST, WidgetValue.NONE)).isEmpty());
    }
}
