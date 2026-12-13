package io.github.gjaku1031.pocketop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.extension.ExtensionRun;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntConsumer;

/** 모니터 앱으로 뜬 확장의 프로그램들 (#40) */
class MonitorProgramsTest {
    private static final ExtensionRun TERM = run("org.example.a", "term"), GAME = run("org.example.a", "game"), OTHER = run("org.example.ab", "term");

    private static ExtensionRun run(String ext, String id) { return new ExtensionRun(ext, ExtensionRun.Kind.TILE, id, ExtensionRun.How.MONITOR); }

    private long now;
    private final List<String> log = new ArrayList<>();
    private final Map<ExtensionRun, IntConsumer> ends = new HashMap<>();
    private final MonitorPrograms programs = new MonitorPrograms(new MonitorPrograms.Port() {
        @Override public void start(ExtensionRun run, IntConsumer ended) { log.add("start " + run.mark()); ends.put(run, ended); }
        @Override public void stop(ExtensionRun run) { log.add("stop " + run.mark()); }
    }, () -> now);

    MonitorProgramsTest() { programs.listen((run, failed) -> log.add("ended " + run.mark() + (failed ? " 실패" : ""))); }

    @Test void 떠_있는_것은_앞으로만_내고_다시_띄우지_않는다() {
        programs.open(TERM, "터미널");
        programs.open(GAME, "게임");
        programs.open(TERM, "터미널");
        assertEquals(List.of("start " + TERM.mark(), "start " + GAME.mark()), log);
        assertEquals(TERM.mark(), programs.mark());
        assertEquals("터미널", programs.label());
    }

    @Test void 창이_떴다는_소식은_그_프로그램의_것이다() {
        programs.open(TERM, "터미널");
        programs.open(GAME, "게임");
        assertTrue(programs.shown(TERM.mark()), "앞이 바뀐 뒤에 온 늦은 소식");
        assertFalse(programs.shown());
        assertTrue(programs.shown(GAME.mark()));
        assertTrue(programs.shown());
        assertFalse(programs.shown(GAME.mark()), "달라진 것이 없다");
        assertFalse(programs.shown("tile-monitor:org.example.gone/x"));
    }

    @Test void 끝나면_빠지고_늦은_끝은_새로_뜬_것을_건드리지_않는다() {
        programs.open(TERM, "터미널");
        IntConsumer first = ends.get(TERM);
        programs.shown(TERM.mark());
        now = 60_000;
        first.accept(1);   // 오래 쓰다 끝낸 것은 실패가 아니다
        assertNull(programs.front());
        assertTrue(programs.isEmpty());
        programs.open(TERM, "터미널");
        first.accept(1);
        assertTrue(programs.running(TERM));
        ends.get(TERM).accept(127);
        assertEquals(List.of("start " + TERM.mark(), "ended " + TERM.mark(), "start " + TERM.mark(), "ended " + TERM.mark() + " 실패"), log);
    }

    @Test void 창을_띄우지_못하고_실패한_것은_늦게_끝나도_실패다() {
        programs.open(TERM, "터미널");
        now = 10_000;   // 컴포지터를 기다리다 그만뒀다
        ends.get(TERM).accept(-1);
        assertEquals("ended " + TERM.mark() + " 실패", log.get(1));
    }

    @Test void 이름이_같은_타일과_위젯은_따로다() {
        ExtensionRun widget = new ExtensionRun("org.example.a", ExtensionRun.Kind.WIDGET, "term", ExtensionRun.How.MONITOR);
        programs.open(TERM, "터미널");
        programs.open(widget, "위젯");
        assertEquals(List.of("start tile-monitor:org.example.a/term", "start widget-monitor:org.example.a/term"), log);
        assertTrue(programs.shown(widget.mark()));
        ends.get(widget).accept(0);
        assertTrue(programs.running(TERM));
    }

    @Test void 전환은_띄운_차례로_돌고_마지막이면_밖으로_나간다() {
        programs.open(TERM, "터미널");
        programs.open(GAME, "게임");
        programs.rest();
        assertEquals("", programs.mark());
        assertTrue(programs.next());
        assertEquals(TERM, programs.front());
        assertTrue(programs.next());
        assertEquals(GAME, programs.front());
        assertFalse(programs.next());
        assertEquals(GAME, programs.front(), "나가기 전까지 앞은 그대로다");
    }

    @Test void 확장을_지우거나_올릴_때_그_확장의_것만_내린다() {
        programs.open(TERM, "터미널");
        programs.open(OTHER, "터미널");
        log.clear();
        programs.stop("org.example.a");
        ends.get(TERM).accept(143);
        assertEquals(List.of("stop " + TERM.mark(), "ended " + TERM.mark()), log, "내린 것의 끝은 한 번만 알린다");
        assertEquals(OTHER, programs.front());
        programs.stop(null);
        assertTrue(programs.isEmpty());
        assertNull(programs.front());
    }
}
