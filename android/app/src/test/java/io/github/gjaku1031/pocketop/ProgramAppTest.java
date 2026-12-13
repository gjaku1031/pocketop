package io.github.gjaku1031.pocketop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.extension.ExtensionRun;
import io.github.gjaku1031.pocketop.input.HangulInput;
import io.github.gjaku1031.pocketop.moonlight.FakeStreamEngine;
import io.github.gjaku1031.pocketop.moonlight.MoonlightStream;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntConsumer;

/** 확장의 프로그램이 모니터 앱으로 뜨고, 전환되고, 빠진다 (#40, 규격 3.5 의 monitor) */
class ProgramAppTest {
    private static final ExtensionRun TERM = run("term"), GAME = run("game");

    private static ExtensionRun run(String id) { return new ExtensionRun("org.example.a", ExtensionRun.Kind.TILE, id, ExtensionRun.How.MONITOR); }

    private final List<String> log = new ArrayList<>();
    private final Map<ExtensionRun, IntConsumer> ends = new HashMap<>();
    /** 컴포지터가 보이는 것과 데스크탑을 바라나 */
    private String front = "";
    private boolean wanted = true;

    private final MonitorApps.Screen screen = new MonitorApps.Screen() {
        @Override public void beforeSwitch() { }
        @Override public void applyFront() { log.add("apply " + apps.front()); }
        @Override public void afterSwitch() { }
    };
    private final DesktopApp.Compositor compositor = new DesktopApp.Compositor() {
        @Override public void key(int scan, boolean down) { log.add("key " + scan + (down ? " ↓" : " ↑") + " → " + front); }
        @Override public void quit() { log.add("quit"); }
        @Override public void restart() { log.add("restart"); }
        @Override public void front(String run) { front = run; }
        @Override public void desktopWanted(boolean on) { if (on != wanted) log.add("데스크탑 " + (on ? "바람" : "내림")); wanted = on; }
        @Override public io.github.gjaku1031.pocketop.gui.GuiClient client() { return null; }
        @Override public void readNotice(MonitorNotice.State st) { st.desktopInstalled = st.desktopUp = !failed; st.gaveUp = failed; if (failed) st.desktopInstalled = true; }
    };
    private boolean failed;
    private final FakeStreamEngine engine = new FakeStreamEngine();
    private final MoonlightStream stream = new MoonlightStream(engine, engine, engine.refresh.rate);
    private final MonitorApps apps = new MonitorApps(new MoonlightApp(() -> true, () -> stream, () -> stream), new MonitorPrograms(new MonitorPrograms.Port() {
        @Override public void start(ExtensionRun run, IntConsumer ended) { ends.put(run, ended); }
        @Override public void stop(ExtensionRun run) { log.add("stop " + run.mark()); }
    }, () -> 60_000));
    private final DesktopApp desktop = new DesktopApp(compositor, new HangulInput(on -> { }).open(new HangulInput.Output() {
        @Override public void commit(String t) { }
        @Override public void preedit(String composing) { }
    }));

    ProgramAppTest() { apps.attach(screen, desktop); }

    private void key(int scan, boolean down) {
        apps.key(KeyRoute.Kind.GUI, new MonitorApps.Key(0, scan, 1, down, !down, 0, 0, 0, 0, HangulInput.Key.OTHER));
    }

    @Test void 띄우면_창이_뜰_때까지_안내가_덮고_뜨면_걷힌다() {
        apps.openProgram(TERM, "터미널");
        assertEquals(MonitorApp.PROGRAM, apps.app());
        assertEquals(TERM.mark(), front);
        assertTrue(apps.guiSurface());
        assertEquals(MonitorApps.Front.NOTICE, apps.front());
        assertEquals("터미널 띄우는 중", apps.shownNotice().title);
        log.clear();
        apps.programShown(TERM.mark());
        assertEquals(List.of("apply PROGRAM"), log);
        assertEquals(MonitorNotice.Kind.NONE, apps.shownNotice().kind);
        assertEquals(TERM, apps.program());
    }

    @Test void 키는_컴포지터로_가고_바꾸기_전에_눌린_것을_앞의_것에서_뗀다() {
        KeyRoute.Input in = new KeyRoute.Input();
        apps.openProgram(TERM, "터미널");
        apps.fillRoute(in);
        assertTrue(in.guiApp);
        key(29, true);
        log.clear();
        apps.openProgram(GAME, "게임");
        assertEquals("key 29 ↑ → " + TERM.mark(), log.get(0));
        key(30, true);
        log.clear();
        apps.open(MonitorApp.DESKTOP);
        assertEquals("key 30 ↑ → " + GAME.mark(), log.get(0));
        assertEquals("", front);
    }

    @Test void 전환은_데스크탑에서_떠_있는_프로그램을_차례로_돌아_데스크탑으로() {
        KeyRoute.Input in = new KeyRoute.Input();
        apps.fillRoute(in);
        assertFalse(in.canSwitch, "떠 있는 것이 없으면 갈 곳이 없다");
        apps.openProgram(TERM, "터미널");
        apps.openProgram(GAME, "게임");
        apps.open(MonitorApp.DESKTOP);
        List<String> seen = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            apps.switchNext();
            seen.add(apps.app() + " " + front);
        }
        assertEquals(List.of("PROGRAM " + TERM.mark(), "PROGRAM " + GAME.mark(), "DESKTOP ", "PROGRAM " + TERM.mark()), seen);
    }

    @Test void 끝나면_데스크탑으로_가고_뒤에서_끝난_것은_앞을_바꾸지_않는다() {
        apps.openProgram(TERM, "터미널");
        apps.openProgram(GAME, "게임");
        ends.get(TERM).accept(0);
        assertEquals(GAME, apps.program());
        ends.get(GAME).accept(0);
        assertEquals(MonitorApp.DESKTOP, apps.app());
        assertEquals("", front);
        assertNull(apps.program());
    }

    @Test void 프로그램이_떠_있을_때_데스크탑을_끄면_컴포지터는_남고_끝나도_꺼진_채다() {
        apps.openProgram(TERM, "터미널");
        log.clear();
        apps.quitDesktop();
        assertFalse(log.contains("quit"), log.toString());
        assertTrue(log.contains("데스크탑 내림"));
        assertEquals(MonitorApp.PROGRAM, apps.app());
        ends.get(TERM).accept(0);
        assertEquals(MonitorApp.DESKTOP, apps.app());
        assertEquals(MonitorNotice.QUIT, apps.hold(), "프로그램이 끝난 것은 데스크탑을 고른 것이 아니다");
        assertFalse(apps.guiSurface());
        apps.open(MonitorApp.DESKTOP);
        assertNull(apps.hold());
        assertTrue(wanted);
    }

    @Test void 데스크탑을_끈_뒤에_띄운_프로그램은_데스크탑을_깨우지_않는다() {
        apps.quitDesktop();
        assertTrue(log.contains("quit"));
        apps.openProgram(TERM, "터미널");
        assertTrue(apps.guiSurface());
        assertFalse(wanted);
    }

    @Test void 백업하는_동안에는_내리고_열지_않는다() {
        int why = io.github.gjaku1031.pocketop.R.string.notice_starting;   // 데스크탑 끄기가 아닌 까닭이면 된다
        apps.openProgram(TERM, "터미널");
        log.clear();
        apps.hold(why, null);
        assertTrue(log.contains("stop " + TERM.mark()), log.toString());
        assertTrue(log.indexOf("stop " + TERM.mark()) < log.indexOf("quit"), "컴포지터보다 먼저: 화면을 잃고 끝나는 것이 아니라 내려 달라는 말을 듣는다");
        assertEquals(MonitorApp.DESKTOP, apps.app());
        apps.openProgram(GAME, "게임");
        assertFalse(ends.containsKey(GAME));
        apps.release(why);
        assertTrue(wanted);
        assertTrue(apps.guiSurface());
    }

    @Test void 멈춘_데스크탑을_다시_띄울_때_떠_있는_프로그램을_죽이지_않는다() {
        apps.openProgram(TERM, "터미널");
        failed = true;
        log.clear();
        apps.open(MonitorApp.DESKTOP);
        assertEquals(List.of("데스크탑 내림", "데스크탑 바람"), log.subList(0, 2));
        assertFalse(log.contains("restart"));
        ends.get(TERM).accept(0);
        apps.open(MonitorApp.DESKTOP);
        assertTrue(log.contains("restart"), "떠 있는 것이 없으면 컴포지터째");
    }

    @Test void 화면이_다시_붙으면_앞과_데스크탑을_다시_알린다() {
        apps.openProgram(TERM, "터미널");
        apps.quitDesktop();
        apps.detach(screen);
        front = "";
        wanted = true;
        apps.attach(screen, desktop);
        assertEquals(TERM.mark(), front);
        assertFalse(wanted);
    }

    @Test void 뜨지_못한_것만_화면에_알리고_떠난_화면에는_알리지_않는다() {
        List<ExtensionRun> told = new ArrayList<>();
        apps.onProgramFailed(told::add);
        apps.openProgram(TERM, "터미널");
        ends.get(TERM).accept(127);
        assertEquals(List.of(TERM), told);
        assertEquals(MonitorApp.DESKTOP, apps.app());
        apps.openProgram(GAME, "게임");
        ends.get(GAME).accept(0);
        apps.openProgram(TERM, "터미널");
        apps.detach(screen);
        ends.get(TERM).accept(127);
        assertEquals(List.of(TERM), told);
    }

    @Test void 이름만으로는_열_수_없다() { assertNull(MonitorApp.of("program")); }
}
