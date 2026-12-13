package io.github.gjaku1031.pocketop.extension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntConsumer;
import java.util.function.Predicate;

/** 누르거나 값을 바꾸면 도는 확장의 프로그램 (#40, 규격 3.5·3.6·3.8) */
class ActionsTest {
    private static final class Phone implements Actions.Port {
        private record Job(long at, int n, Runnable r) { }

        final List<Job> jobs = new ArrayList<>();
        final List<String> log = new ArrayList<>();
        /** 떠 있는 것: 실행 표시 → 끝난 소식을 받을 곳 */
        final Map<String, IntConsumer> up = new HashMap<>();
        long turn = 1;
        boolean desktop, monitor, broken;
        /** 띄우는 순간에 할 일 */
        Runnable onStart = () -> { };
        long now;
        int count;

        @Override public long turn(String ext) { return turn; }
        @Override public boolean desktopUp() { return desktop; }
        @Override public boolean monitorUp() { return monitor; }
        @Override public void start(ExtensionRun run, Actions.Screen screen, Map<String, String> more, IntConsumer ended) throws IOException {
            if (broken) throw new IOException("시험");
            log.add("start " + run.mark() + " " + screen + (more.isEmpty() ? "" : " " + more));
            up.put(run.mark(), ended);
            onStart.run();
        }
        @Override public ProcessBuilder terminal(ExtensionRun run) { return new ProcessBuilder(run.mark()); }
        @Override public List<Integer> marked(Predicate<String> mark) { return up.keySet().stream().filter(mark).map(String::hashCode).toList(); }
        @Override public void signal(int pid, boolean kill) {
            for (String m : List.copyOf(up.keySet())) if (m.hashCode() == pid) {
                log.add((kill ? "KILL " : "TERM ") + m);
                up.remove(m).accept(143);
            }
        }
        @Override public long now() { return now; }
        @Override public void pause(long ms) { now += ms; }
        @Override public void post(long delay, Runnable r) { jobs.add(new Job(now + delay, count++, r)); }

        /** 그 시간 안의 일을 차례로 한다 */
        void pass(long ms) {
            long until = now + ms;
            for (;;) {
                Job next = jobs.stream().filter(j -> j.at <= until).min(java.util.Comparator.comparingLong(Job::at).thenComparingInt(Job::n)).orElse(null);
                if (next == null) break;
                jobs.remove(next);
                now = Math.max(now, next.at);
                next.r.run();
            }
            now = Math.max(now, until);
        }

        void end(ExtensionRun run, int code) {
            up.remove(run.mark()).accept(code);
            pass(0);
        }
    }

    private static ExtensionRun run(ExtensionRun.Kind kind, ExtensionRun.How how) { return new ExtensionRun("a.b", kind, "x", how); }

    private static final ExtensionRun GUEST = run(ExtensionRun.Kind.TILE, ExtensionRun.How.GUEST), MONITOR = run(ExtensionRun.Kind.TILE, ExtensionRun.How.MONITOR),
            APPLY = run(ExtensionRun.Kind.SETTING, ExtensionRun.How.APPLY);

    private final Phone phone = new Phone();
    private final Actions actions = new Actions(phone);
    private final List<Object> told = new ArrayList<>();

    // ================= 화면 없이 =================
    @Test void 데스크탑이_떠_있으면_거기에_창을_열_수_있다() {
        actions.press(GUEST, () -> told.add("실패"));
        phone.pass(0);
        phone.end(GUEST, 0);
        phone.desktop = true;
        actions.press(GUEST, () -> told.add("실패"));
        phone.pass(0);
        assertEquals(List.of("start tile-guest:a.b/x NONE", "start tile-guest:a.b/x DESKTOP"), phone.log);
        assertEquals(List.of(), told);
    }

    @Test void 뜨자마자_실패한_것만_실패다() {
        actions.press(GUEST, () -> told.add("실패"));
        phone.pass(Actions.START_MS);
        phone.end(GUEST, 1);
        assertEquals(List.of(), told, "오래 돌다 끝난 것은 실패가 아니다");
        actions.press(GUEST, () -> told.add("실패"));
        phone.pass(100);
        phone.end(GUEST, 1);
        assertEquals(1, told.size());
        phone.broken = true;
        actions.press(GUEST, () -> told.add("실패"));
        phone.pass(0);
        assertEquals(2, told.size());
    }

    @Test void 확장을_쓸_수_없는_동안에는_띄우지_않는다() {
        phone.turn = 0;
        actions.press(GUEST, () -> told.add("실패"));
        actions.monitor(MONITOR, told::add);
        actions.terminal(GUEST, pb -> assertNull(pb));
        phone.pass(0);
        assertEquals(List.of(), phone.log);
        assertEquals(List.of("실패", Actions.HELD), told);
    }

    @Test void 폰_터미널을_여는_사이에_확장을_내렸으면_연_쪽이_안다() {
        List<Actions.Terminal> got = new ArrayList<>();
        actions.terminal(GUEST, got::add);
        phone.pass(0);
        assertEquals(List.of(GUEST.mark()), got.get(0).command().command());
        assertFalse(got.get(0).held().getAsBoolean());
        phone.turn = 0;
        assertTrue(got.get(0).held().getAsBoolean());
        phone.turn = 2;
        assertTrue(got.get(0).held().getAsBoolean(), "내렸다가 벌써 놓았어도 명령은 옛 판의 것이다");
    }

    @Test void 띄우는_사이에_확장을_내리기_시작했으면_도로_내린다() {
        for (long then : new long[] {0, 5}) {   // 5: 내렸다가 벌써 놓았다
            phone.turn = 1;
            phone.onStart = () -> phone.turn = then;
            actions.press(GUEST, () -> { });
            phone.pass(0);
            assertEquals(List.of("start tile-guest:a.b/x NONE", "TERM tile-guest:a.b/x"), phone.log);
            phone.log.clear();
        }
    }

    // ================= 모니터 =================
    @Test void 모니터의_컴포지터가_뜨기를_기다린다() {
        actions.monitor(MONITOR, told::add);
        phone.pass(1_000);
        assertEquals(List.of(), phone.log);
        phone.monitor = true;
        phone.pass(Actions.LOOK_MS);
        assertEquals(List.of("start tile-monitor:a.b/x MONITOR"), phone.log);
        phone.end(MONITOR, 3);
        assertEquals(List.of(3), told);
    }

    @Test void 끝내_안_뜨면_그만두고_알린다() {
        actions.monitor(MONITOR, told::add);
        phone.pass(Actions.SCREEN_MS + Actions.LOOK_MS);
        assertEquals(List.of(), phone.log);
        assertEquals(List.of(Actions.NEVER), told);
    }

    @Test void 기다리는_사이에_내리면_띄우지_않고_다시_누르면_한_번만_뜬다() {
        actions.monitor(MONITOR, told::add);
        phone.pass(0);
        actions.stop(MONITOR);
        actions.monitor(MONITOR, code -> told.add("새것 " + code));
        phone.pass(0);
        phone.monitor = true;
        phone.pass(Actions.SCREEN_MS);
        assertEquals(List.of("start tile-monitor:a.b/x MONITOR"), phone.log);
        actions.stop(MONITOR);
        phone.pass(0);
        assertEquals(List.of("새것 143"), told);
    }

    // ================= 설정값 =================
    @Test void 끝나지_않는_apply_는_내린다() {
        actions.apply(APPLY, "1", told::add);
        phone.pass(Actions.APPLY_MS + 1_000);
        assertEquals(List.of("start setting-apply:a.b/x NONE {POCKETOP_VALUE=1}", "TERM setting-apply:a.b/x"), phone.log);
        assertEquals(List.of(143), told);
    }

    @Test void 우리가_내린_것은_소식이_늦게_와도_프로그램의_실패와_다르다() {
        for (int code : new int[] {143, 0}) {   // 0: TERM 을 받고 스스로 잘 끝내는 프로그램
            actions.apply(APPLY, "1", told::add);
            phone.pass(0);
            phone.turn++;   // 내렸고, 소식이 오기 전에 벌써 놓았다
            phone.end(APPLY, code);
        }
        assertEquals(List.of(Actions.HELD, Actions.HELD), told);
        phone.broken = true;
        actions.apply(APPLY, "1", told::add);
        phone.pass(0);
        assertEquals(Actions.NEVER, told.get(2), "띄우지 못한 것은 내린 것이 아니다: 곧바로 다시 해도 같다");
    }

    @Test void 앞_apply_의_제한_시간이_뒤_것을_내리지_않는다() {
        actions.apply(APPLY, "1", told::add);
        phone.pass(1_000);
        phone.end(APPLY, 0);
        phone.pass(Actions.APPLY_MS - 2_000);
        actions.apply(APPLY, "2", told::add);
        phone.pass(5_000);
        assertEquals(List.of(0), told);
        assertEquals(2, phone.log.size());
    }
}
