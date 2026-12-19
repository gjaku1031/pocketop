package io.github.gjaku1031.pocketop.widget;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** 위젯의 값을 언제 읽는가 (결정 38): 보이는 동안만 앱에 든 원천을 연다 */
class WidgetEngineTest {
    private final Map<String, String> screen = new HashMap<>();
    private final List<String> drawn = new ArrayList<>();
    private Consumer<WidgetValue> clock;
    private int opened, closed;

    private final WidgetEngine engine = new WidgetEngine(Map.of("clock", out -> {
        opened++;
        clock = out;
        out.accept(WidgetValue.text("12:00"));
        return () -> closed++;
    }), s -> { screen.put(s.widget().id(), s.value().text()); drawn.add(s.widget().id()); });

    private static Widget widget(String id, String source) {
        return new Widget(id, Widget.Slot.PHONE_SIDE, Widget.Shape.TEXT, id, source);
    }

    private void show(Widget... ws) { engine.set(List.of(ws)); engine.start(); }

    @Test void 앱에_든_원천은_여럿이_써도_한_번_열고_숨으면_닫는다() {
        show(widget("a", "clock"), widget("b", "clock"), widget("c", "모르는 것"));
        assertEquals(1, opened);
        assertEquals("12:00", screen.get("a"));
        clock.accept(WidgetValue.text("12:01"));
        assertEquals("12:01", screen.get("b"));
        assertEquals(WidgetValue.DASH, screen.get("c"), "앱이 모르는 원천은 줄표");
        engine.stop();
        assertEquals(1, closed);
        clock.accept(WidgetValue.text("12:02"));
        assertEquals("12:01", screen.get("a"), "숨은 뒤 온 값은 그리지 않는다");
    }

    @Test void 보이기_전에는_원천을_열지_않는다() {
        engine.set(List.of(widget("a", "clock")));
        assertEquals(0, opened);
        assertEquals(WidgetValue.DASH, screen.get("a"), "놓자마자 자리는 그린다");
        engine.start();
        engine.start();
        assertEquals(1, opened, "두 번 시작해도 한 번");
    }

    @Test void 배치를_바꿔도_그대로인_위젯은_값을_이어_간다() {
        show(widget("a", "clock"));
        clock.accept(WidgetValue.text("12:05"));
        engine.stop();
        drawn.clear();
        engine.set(List.of(widget("b", "모르는 것"), widget("a", "clock")));
        assertEquals("12:05", screen.get("a"), "숨은 동안 바꾸면 다시 열 때까지 받은 값");
        assertTrue(drawn.contains("b"));
        assertEquals(List.of("b", "a"), engine.shown().stream().map(s -> s.widget().id()).toList(), "놓은 차례대로");
    }

    @Test void 칸의_위젯은_정해진_구성이다() {
        assertEquals(List.of("clock", "battery", "usage", "usage-detail", "alerts"), BuiltinWidgets.SIDE.stream().map(w -> w.id().substring(BuiltinWidgets.OWNER.length())).toList());
        assertEquals(BuiltinWidgets.SIDE, BuiltinWidgets.shown(true));
        assertTrue(BuiltinWidgets.shown(false).stream().allMatch(w -> w.slot() == Widget.Slot.PHONE_TOP), "칸을 닫으면 머리줄에만");
    }
}
