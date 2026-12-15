package io.github.gjaku1031.pocketop.widget;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.widget.Widget.Shape;
import io.github.gjaku1031.pocketop.widget.WidgetValue.Bar;
import io.github.gjaku1031.pocketop.widget.WidgetValue.Line;
import io.github.gjaku1031.pocketop.widget.WidgetValue.Tone;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

/** 위젯을 줄과 막대로 옮기는 규칙 */
class WidgetRowsTest {
    private static Widget w(String name, Shape shape) {
        return new Widget("ext/" + name, Widget.Slot.PHONE_SIDE, shape, "이름", new Widget.Command(List.of("x"), 5, Map.of()));
    }

    private static List<String> rows(Widget... ws) {
        return WidgetRows.of(List.of(ws)).stream().map(r -> String.join("+", r.stream().map(x -> x.id().substring(x.id().indexOf('/') + 1)).toList())).toList();
    }

    private static WidgetEngine.Shown shown(Shape shape, WidgetValue v, boolean stopped) { return new WidgetEngine.Shown(w("a", shape), v, List.of(), stopped ? WidgetEngine.Failure.EXIT : null); }

    @Test void 쓰던_사람의_칸은_시계_줄_끝에_배터리_그_아래_막대와_줄() {
        assertEquals(List.of("clock+battery", "usage", "usage-detail", "alerts"), rows(WidgetLayout.BEFORE_WIDGETS.shown(Widget.Slot.PHONE_SIDE, BuiltinWidgets.ALL).toArray(new Widget[0])));
    }

    @Test void 작은_것은_바로_앞_글_줄에_붙고_글이_없으면_저희끼리_모인다() {
        assertEquals(List.of("a+i+c", "b", "g", "d+e"), rows(w("a", Shape.TEXT), w("i", Shape.ICON), w("c", Shape.CHIP), w("b", Shape.TEXT), w("g", Shape.GRAPH),
                w("d", Shape.CHIP), w("e", Shape.BATTERY)));
    }

    @Test void 머리줄에는_한_줄짜리만() {
        for (Shape s : Shape.values()) {
            assertTrue(WidgetRows.fits(w("a", s)));
            Widget top = new Widget("ext/a", Widget.Slot.PHONE_TOP, s, null, new Widget.Builtin("clock"));
            assertEquals(!List.of(Shape.BAR, Shape.BARS, Shape.LIST, Shape.GRAPH).contains(s), WidgetRows.fits(top));
            for (Widget.Slot bar : List.of(Widget.Slot.BAR_START, Widget.Slot.BAR_END))
                assertEquals(s != Shape.LIST && s != Shape.GRAPH, WidgetRows.fits(new Widget("ext/a", bar, s, null, new Widget.Builtin("clock"))), "데스크탑 막대에는 짧은 막대까지");
        }
    }

    @Test void 막대를_내지_않은_명령은_값_하나가_막대_하나() {
        WidgetValue v = WidgetValue.of("40%", 0.4f, null, Tone.WARN);
        Bar one = new Bar("이름", 0.4f, Float.NaN, "40%", Tone.WARN);
        assertEquals(List.of(one), WidgetRows.bars(shown(Shape.BAR, v, false)));
        assertEquals(List.of(one), WidgetRows.bars(shown(Shape.BARS, v, false)));
        Bar cpu = new Bar("CPU", 0.1f, Float.NaN, "10%", Tone.NORMAL);
        assertEquals(List.of(cpu), WidgetRows.bars(shown(Shape.BARS, WidgetValue.panel(List.of(cpu), List.of()), false)));
        assertEquals(List.of(), WidgetRows.lines(shown(Shape.BARS, v, false), "멈춤"));
    }

    @Test void 값이_없으면_막대도_목록도_줄표() {
        assertEquals("—", WidgetRows.bars(shown(Shape.BARS, WidgetValue.NONE, false)).get(0).text());
        assertEquals(List.of(new Line("이름", "—", Tone.MUTED, "", Tone.MUTED)), WidgetRows.lines(shown(Shape.LIST, WidgetValue.NONE, false), "멈춤"));
        assertTrue(WidgetRows.bars(shown(Shape.LIST, WidgetValue.NONE, false)).isEmpty());
    }

    @Test void 멈춘_위젯은_옛_값_대신_경고() {
        for (Shape s : List.of(Shape.BAR, Shape.BARS, Shape.LIST)) {
            WidgetEngine.Shown x = shown(s, WidgetValue.of("40%", 0.4f, null, Tone.OK), true);
            assertEquals(List.of(), WidgetRows.bars(x));
            assertEquals(List.of(new Line("이름", "멈춤", Tone.WARN, "", Tone.MUTED)), WidgetRows.lines(x, "멈춤"));
        }
    }
}
