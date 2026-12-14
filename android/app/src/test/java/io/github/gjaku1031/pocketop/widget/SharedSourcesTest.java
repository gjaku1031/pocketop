package io.github.gjaku1031.pocketop.widget;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** 원천 하나를 엔진 여럿이 함께 쓰기 (#160) */
class SharedSourcesTest {
    private final List<String> calls = new ArrayList<>();
    private Consumer<WidgetValue> emit;
    private final WidgetEngine.Source shared = SharedSources.of(Map.of("x", out -> {
        calls.add("open");
        emit = out;
        return () -> calls.add("close");
    })).get("x");

    @Test void 처음에_한_번_열고_마지막에_한_번_닫는다() {
        List<String> a = new ArrayList<>(), b = new ArrayList<>();
        Runnable offA = shared.open(v -> a.add(v.text()));
        emit.accept(WidgetValue.text("1"));
        Runnable offB = shared.open(v -> b.add(v.text()));
        assertEquals(List.of("1"), b, "나중에 온 쪽도 마지막 값을 바로 본다");
        emit.accept(WidgetValue.text("2"));
        offA.run();
        offA.run();
        emit.accept(WidgetValue.text("3"));
        assertEquals(List.of("1", "2"), a);
        assertEquals(List.of("1", "2", "3"), b);
        assertEquals(List.of("open"), calls);
        offB.run();
        assertEquals(List.of("open", "close"), calls);
    }

    @Test void 다시_열면_옛_값을_주지_않는다() {
        shared.open(v -> { }).run();
        List<String> a = new ArrayList<>();
        shared.open(v -> a.add(v.text()));
        assertEquals(List.of(), a);
        assertEquals(List.of("open", "close", "open"), calls);
    }
}
