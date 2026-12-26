package io.github.gjaku1031.pocketop.screen.phone;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.gjaku1031.pocketop.widget.Widget;
import io.github.gjaku1031.pocketop.widget.WidgetEngine;
import io.github.gjaku1031.pocketop.widget.WidgetValue;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** 폰 화면의 갱신은 보이고 어둡지 않은 동안만 돈다. 위젯은 진짜 엔진으로 본다 */
class PhoneAwakeTest {
    private int opened, closed, seconds;
    private Consumer<WidgetValue> usage;
    private String shown;
    private final WidgetEngine engine = new WidgetEngine(Map.of("usage", out -> {
        opened++;
        usage = out;
        out.accept(WidgetValue.text(seconds + "초"));
        return () -> closed++;
    }), s -> shown = s.value().text());
    private final PhoneAwake awake = new PhoneAwake(new PhoneAwake.Port() {
        @Override public void wake() { engine.start(); }
        @Override public void rest() { engine.stop(); }
    });

    PhoneAwakeTest() { engine.set(List.of(new Widget("u", Widget.Slot.PHONE_SIDE, Widget.Shape.TEXT, "u", "usage"))); }

    @Test void 어두운_동안_원천을_닫고_켜지면_새_값부터_보인다() {
        awake.started(true);
        assertEquals("0초", shown);

        awake.dark(true);
        assertEquals(1, closed, "사용량 재기가 쉰다");
        seconds = 60;
        usage.accept(WidgetValue.text("늦게 온 값"));
        assertEquals("0초", shown, "덮개 밑은 그리지 않는다");

        awake.dark(false);
        assertEquals(2, opened);
        assertEquals("60초", shown);
    }

    @Test void 어두운_채_화면이_숨었다_보여도_열지_않고_켜질_때_한_번_연다() {
        awake.started(true);
        awake.dark(true);
        awake.started(false);
        awake.started(true);
        assertEquals(1, opened);
        assertEquals(1, closed);

        awake.dark(false);
        awake.dark(false);
        assertEquals(2, opened);
    }

    @Test void 숨은_동안_덮개가_걷혀도_열지_않는다() {
        awake.started(true);
        awake.dark(true);
        awake.started(false);
        awake.dark(false);
        assertEquals(1, opened);
    }
}
