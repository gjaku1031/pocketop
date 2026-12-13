package io.github.gjaku1031.pocketop;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.gjaku1031.pocketop.extension.ExtensionPress;
import io.github.gjaku1031.pocketop.extension.ExtensionRun;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** 확장의 타일과 위젯을 누른 뒤 (#40, 규격 3.5·3.6) */
class ExtensionPressesTest {
    private final List<String> log = new ArrayList<>();
    private final List<Runnable> fails = new ArrayList<>(), later = new ArrayList<>();
    private boolean desktop;
    private final ExtensionPresses presses = new ExtensionPresses(new ExtensionPresses.Port() {
        @Override public void background(ExtensionRun run, Runnable failed) { log.add("뒤 " + run.mark()); fails.add(failed); }
        @Override public void terminal(ExtensionRun run, Runnable failed) { log.add("터미널 " + run.mark()); fails.add(failed); }
        @Override public void monitor(ExtensionRun run, String label) { log.add("모니터 " + run.mark() + " " + label); }
        @Override public boolean desktopShown() { return desktop; }
        @Override public void tell(String text) { log.add("알림 " + text); }
        @Override public void later(long ms, Runnable r) { later.add(r); }
        @Override public void changed() { }
    });

    private static ExtensionPress press(ExtensionRun.Kind kind, ExtensionPress.How how, boolean inDesktop) {
        return new ExtensionPress("a.b", kind, "x", "이름", how, null, inDesktop);
    }

    @Test void 적힌_곳에_띄운다() {
        presses.press(press(ExtensionRun.Kind.TILE, ExtensionPress.How.GUEST, false));
        presses.press(press(ExtensionRun.Kind.TILE, ExtensionPress.How.TERMINAL, false));
        presses.press(press(ExtensionRun.Kind.WIDGET, ExtensionPress.How.MONITOR, false));
        assertEquals(List.of("뒤 tile-guest:a.b/x", "터미널 tile-terminal:a.b/x", "모니터 widget-monitor:a.b/x 이름"), log);
    }

    @Test void 데스크탑을_보고_있고_대신할_명령이_있을_때만_데스크탑에_연다() {
        presses.press(press(ExtensionRun.Kind.TILE, ExtensionPress.How.MONITOR, true));
        desktop = true;
        presses.press(press(ExtensionRun.Kind.TILE, ExtensionPress.How.MONITOR, false));
        presses.press(press(ExtensionRun.Kind.TILE, ExtensionPress.How.MONITOR, true));
        assertEquals(List.of("모니터 tile-monitor:a.b/x 이름", "모니터 tile-monitor:a.b/x 이름", "뒤 tile-desktop:a.b/x"), log);
    }

    @Test void 실패한_타일은_잠깐_보이고_앞_실패의_시간이_새_실패를_지우지_않는다() {
        ExtensionPress p = press(ExtensionRun.Kind.TILE, ExtensionPress.How.GUEST, false);
        presses.press(p);
        fails.get(0).run();
        assertEquals(Set.of("a.b/x"), presses.failed());
        presses.press(p);
        assertEquals(Set.of(), presses.failed(), "다시 누르면 바로 걷힌다");
        fails.get(1).run();
        later.get(0).run();
        assertEquals(Set.of("a.b/x"), presses.failed());
        later.get(1).run();
        assertEquals(Set.of(), presses.failed());
    }

    @Test void 위젯의_실패는_같은_이름의_타일에_붙지_않고_알림으로_보인다() {
        presses.press(press(ExtensionRun.Kind.WIDGET, ExtensionPress.How.GUEST, false));
        fails.get(0).run();
        assertEquals(Set.of(), presses.failed());
        assertEquals("알림 이름: 실행하지 못했어요", log.get(1));
    }
}
