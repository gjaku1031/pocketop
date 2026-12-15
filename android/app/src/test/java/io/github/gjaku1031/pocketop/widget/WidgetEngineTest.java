package io.github.gjaku1031.pocketop.widget;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;

/** 위젯의 시간 규칙 (결정 38, 확장 규격 3.6) */
class WidgetEngineTest {
    /** 손으로 흐르는 시간 */
    private static final class Time implements WidgetEngine.Timer {
        private record Job(long at, int order, Runnable r) { }
        private final List<Job> jobs = new ArrayList<>();
        private int order;
        long now = 100_000;

        @Override public Runnable after(long ms, Runnable r) {
            assertTrue(ms >= 0);
            Job j = new Job(now + ms, order++, r);
            jobs.add(j);
            return () -> jobs.remove(j);
        }

        void pass(long ms) {
            long end = now + ms;
            while (true) {
                Job next = jobs.stream().filter(j -> j.at <= end).min(Comparator.comparingLong(Job::at).thenComparingInt(Job::order)).orElse(null);
                if (next == null) break;
                jobs.remove(next);
                now = Math.max(now, next.at);
                next.r.run();
            }
            now = end;
        }
    }

    private static final WidgetEngine.Outcome BAD = WidgetEngine.Outcome.failed(WidgetEngine.Failure.EXIT);

    /** 띄운 명령 하나 */
    private static final class Run {
        final String name;
        final long at;
        final Consumer<WidgetEngine.Outcome> done;
        boolean killed;
        Run(String name, long at, Consumer<WidgetEngine.Outcome> done) { this.name = name; this.at = at; this.done = done; }
    }

    private final Time time = new Time();
    private final List<Run> runs = new ArrayList<>();
    private boolean up = true;
    /** 띄우자마자 이 값으로 끝난다. null 이면 끝나지 않는다 */
    private WidgetValue at_once;
    private final Map<String, WidgetEngine.Shown> screen = new TreeMap<>();
    private int opened, closed;
    private Consumer<WidgetValue> clock;

    private final WidgetEngine engine = new WidgetEngine(Map.of("clock", out -> {
        opened++;
        clock = out;
        out.accept(WidgetValue.text("12:00"));
        return () -> closed++;
    }), new WidgetEngine.Guest() {
        @Override public boolean up() { return up; }
        @Override public Runnable run(Widget.Command c, Consumer<WidgetEngine.Outcome> done) {
            assertTrue(up, "꺼진 우분투에 명령을 띄웠다");
            Run r = new Run(c.argv().get(0), time.now, done);
            runs.add(r);
            if (at_once != null) done.accept(WidgetEngine.Outcome.of(at_once));
            return () -> r.killed = true;
        }
    }, time, () -> time.now, s -> screen.put(s.widget().id(), s));

    private static Widget cmd(String name, int every) { return cmd(name, every, Widget.Shape.TEXT); }

    private static Widget cmd(String name, int every, Widget.Shape shape) {
        return new Widget("ext/" + name, Widget.Slot.PHONE_SIDE, shape, null, new Widget.Command(List.of(name), every, Map.of()));
    }

    private static Widget builtin(String id, String source) {
        return new Widget("pocketop/" + id, Widget.Slot.PHONE_SIDE, Widget.Shape.TEXT, null, new Widget.Builtin(source));
    }

    private String text(String id) { return screen.get(id).value().text(); }
    private void show(Widget... ws) { engine.set(List.of(ws)); engine.start(); time.pass(0); }
    private Run last() { return runs.get(runs.size() - 1); }
    private List<Long> starts() { return runs.stream().map(r -> r.at - 100_000).toList(); }

    @Test void 보일_때_바로_읽고_간격마다_다시_읽는다() {
        at_once = WidgetValue.text("하나");
        show(cmd("a", 30));
        assertEquals("하나", text("ext/a"));
        time.pass(60_000);
        assertEquals(List.of(0L, 30_000L, 60_000L), starts());
    }

    @Test void 다섯_초보다_짧은_간격은_다섯_초다() {
        at_once = WidgetValue.text("x");
        show(cmd("a", 1));
        time.pass(10_000);
        assertEquals(List.of(0L, 5_000L, 10_000L), starts());
    }

    @Test void 안_보이면_돌지_않고_돌던_것은_죽인다() {
        engine.set(List.of(cmd("a", 5)));
        time.pass(60_000);
        assertEquals(0, runs.size(), "보이기 전");
        engine.start();
        time.pass(0);
        engine.stop();
        assertTrue(last().killed);
        time.pass(60_000);
        assertEquals(1, runs.size());
        last().done.accept(WidgetEngine.Outcome.of(WidgetValue.text("늦은 값")));
        assertEquals("—", text("ext/a"), "죽인 명령의 답은 버린다");
    }

    @Test void 숨었다_나타나도_간격을_지킨다() {
        at_once = WidgetValue.text("x");
        show(cmd("a", 30));
        for (int i = 0; i < 5; i++) { engine.stop(); time.pass(1_000); engine.start(); time.pass(0); }
        assertEquals(1, runs.size());
        assertEquals("x", text("ext/a"), "읽어 둔 값은 그대로 보인다");
        time.pass(25_000);
        assertEquals(List.of(0L, 30_000L), starts());
    }

    @Test void 읽기_전에_숨었으면_긴_간격을_기다리지_않는다() {
        show(cmd("a", 3600));
        engine.stop();
        engine.start();
        time.pass(5_000);
        assertEquals(List.of(0L, 5_000L), starts());
    }

    @Test void 우분투가_꺼져_있으면_띄우지_않고_줄표() {
        up = false;
        show(cmd("a", 5));
        time.pass(600_000);
        assertEquals(0, runs.size());
        assertEquals("—", text("ext/a"));
        assertFalse(screen.get("ext/a").stopped(), "꺼진 것은 실패가 아니다");
    }

    @Test void 우분투가_켜지면_읽고_꺼지면_옛_값을_지운다() {
        up = false;
        at_once = WidgetValue.text("켜짐");
        show(cmd("a", 3600));
        up = true;
        time.pass(WidgetEngine.GUEST_WATCH_MS);
        assertEquals("켜짐", text("ext/a"));
        up = false;
        time.pass(WidgetEngine.GUEST_WATCH_MS);
        assertEquals("—", text("ext/a"));
        up = true;
        time.pass(WidgetEngine.GUEST_WATCH_MS);
        assertEquals("켜짐", text("ext/a"), "긴 간격을 기다리지 않고 다시 읽는다");
        assertEquals(2, runs.size());
    }

    @Test void 숨은_사이에_꺼졌으면_다시_보일_때_줄표() {
        at_once = WidgetValue.text("x");
        show(cmd("a", 3600));
        engine.stop();
        up = false;
        engine.start();
        assertEquals("—", text("ext/a"));
    }

    @Test void 잠깐_꺼졌다_켜져도_멈춰_있지_않는다() {
        at_once = WidgetValue.text("x");
        show(cmd("a", 7));
        time.pass(6_900);
        up = false;
        time.pass(200);   // 7초의 차례가 꺼진 것을 본다. 5초마다 보는 쪽은 아직 모른다
        up = true;
        time.pass(60_000);
        assertEquals("x", text("ext/a"));
        assertTrue(runs.size() > 5, "" + starts());
    }

    @Test void 이_초_안에_끝나지_않으면_죽이고_겹쳐_띄우지_않는다() {
        show(cmd("a", 5));
        time.pass(1_999);
        assertFalse(last().killed);
        time.pass(1);
        assertTrue(last().killed);
        last().done.accept(WidgetEngine.Outcome.of(WidgetValue.text("늦음")));
        assertEquals("—", text("ext/a"));
        time.pass(3_000);
        assertEquals(List.of(0L, 5_000L), starts());
    }

    @Test void 거듭_실패하면_멈추고_누르면_한_번_더() {
        show(cmd("a", 5));
        time.pass(0);
        last().done.accept(WidgetEngine.Outcome.of(WidgetValue.text("좋음")));
        for (int i = 0; i < WidgetEngine.GIVE_UP; i++) {
            assertFalse(screen.get("ext/a").stopped());
            assertFalse(engine.retry("ext/a"), "멈추지 않은 위젯은 누름을 먹지 않는다");
            time.pass(5_000);
            last().done.accept(BAD);
        }
        assertTrue(screen.get("ext/a").stopped());
        assertEquals("좋음", text("ext/a"), "마지막 값은 남는다");
        int before = runs.size();
        time.pass(600_000);
        assertEquals(before, runs.size(), "멈춘 뒤에는 돌지 않는다");
        assertTrue(engine.retry("ext/a"));
        assertEquals(before + 1, runs.size());
        last().done.accept(BAD);
        time.pass(600_000);
        assertEquals(before + 1, runs.size(), "다시 실패하면 그대로 멈춰 있다");
        engine.retry("ext/a");
        last().done.accept(WidgetEngine.Outcome.of(WidgetValue.text("나음")));
        assertFalse(screen.get("ext/a").stopped());
        time.pass(5_000);
        assertEquals(before + 3, runs.size(), "나으면 다시 간격대로");
    }

    @Test void 안_보이는_동안_누르면_다시_보일_때_돈다() {
        show(cmd("a", 5));
        time.pass(0);
        for (int i = 0; i < WidgetEngine.GIVE_UP; i++) {
            last().done.accept(BAD);
            time.pass(5_000);
        }
        engine.stop();
        int before = runs.size();
        assertTrue(engine.retry("ext/a"));
        time.pass(60_000);
        assertEquals(before, runs.size());
        assertFalse(screen.get("ext/a").stopped());
        engine.start();
        time.pass(0);
        assertEquals(before + 1, runs.size());
    }

    @Test void 멈춘_까닭은_마지막_실패의_것() {
        show(cmd("a", 5));
        last().done.accept(BAD);
        assertEquals(null, screen.get("ext/a") == null ? null : screen.get("ext/a").why(), "멈추기 전에는 까닭이 없다");
        time.pass(20_000);   // 나머지는 끝나지 않는다
        assertEquals(WidgetEngine.Failure.TIMEOUT, screen.get("ext/a").why());
        engine.retry("ext/a");
        last().done.accept(BAD);
        assertEquals(WidgetEngine.Failure.EXIT, screen.get("ext/a").why(), "다시 해 본 까닭으로 바뀐다");
        engine.retry("ext/a");
        last().done.accept(WidgetEngine.Outcome.of(WidgetValue.text("나음")));
        assertEquals(null, screen.get("ext/a").why());
    }

    @Test void 사이에_성공하면_실패를_다시_센다() {
        show(cmd("a", 5));
        for (int i = 0; i < 10; i++) {
            last().done.accept(i % 3 == 2 ? WidgetEngine.Outcome.of(WidgetValue.text("좋음")) : BAD);
            time.pass(5_000);
        }
        assertFalse(screen.get("ext/a").stopped());
    }

    @Test void 우분투가_꺼지며_같이_죽은_것은_실패로_세지_않는다() {
        show(cmd("a", 5));
        for (int i = 0; i < 5; i++) {
            up = false;
            last().done.accept(BAD);
            up = true;
            time.pass(10_000);
        }
        assertFalse(screen.get("ext/a").stopped());
    }

    @Test void 한_번에_둘까지만_돈다() {
        show(cmd("a", 60), cmd("b", 60), cmd("c", 60), cmd("d", 60));
        assertEquals(2, runs.size());
        runs.get(0).done.accept(WidgetEngine.Outcome.of(WidgetValue.text("x")));
        assertEquals(3, runs.size());
        time.pass(2_000);   // b·c 시간 초과 → d
        assertEquals(List.of("a", "b", "c", "d"), runs.stream().map(r -> r.name).toList());
        engine.stop();
        engine.start();
        time.pass(60_000);
        assertTrue(runs.size() >= 6, "숨기며 죽인 것도 자리를 돌려준다");
    }

    @Test void 앱에_든_원천은_여럿이_써도_한_번_열고_숨으면_닫는다() {
        show(builtin("a", "clock"), builtin("b", "clock"), builtin("c", "모르는 것"));
        assertEquals(1, opened);
        assertEquals("12:00", text("pocketop/a"));
        clock.accept(WidgetValue.text("12:01"));
        assertEquals("12:01", text("pocketop/b"));
        assertEquals("—", text("pocketop/c"));
        engine.stop();
        assertEquals(1, closed);
        clock.accept(WidgetValue.text("12:02"));
        assertEquals("12:01", text("pocketop/a"));
    }

    @Test void 배치를_바꿔도_그대로인_위젯은_이어_간다() {
        at_once = WidgetValue.text("x");
        show(cmd("a", 60));
        screen.clear();
        engine.set(List.of(cmd("b", 60), cmd("a", 60)));
        time.pass(0);
        assertEquals("x", text("ext/a"));
        assertEquals(List.of("a", "b"), runs.stream().map(r -> r.name).toList(), "a 를 다시 읽지 않는다");
        engine.set(List.of(cmd("b", 60)));
        time.pass(120_000);
        assertEquals(1, runs.stream().filter(r -> r.name.equals("a")).count(), "뺀 위젯은 돌지 않는다");
    }

    @Test void 그래프는_지난_값을_이어_간다() {
        show(cmd("g", 5, Widget.Shape.GRAPH));
        for (int i = 0; i < WidgetEngine.HISTORY + 5; i++) {
            last().done.accept(WidgetEngine.Outcome.of(WidgetValue.of("", i / 100f, null, WidgetValue.Tone.NORMAL)));
            time.pass(5_000);
        }
        List<Float> h = screen.get("ext/g").history();
        assertEquals(WidgetEngine.HISTORY, h.size());
        assertEquals(0.05f, h.get(0));
    }
}
