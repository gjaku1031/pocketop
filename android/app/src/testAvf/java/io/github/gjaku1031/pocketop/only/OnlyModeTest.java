package io.github.gjaku1031.pocketop.only;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.only.OnlyMode.Phase;
import io.github.gjaku1031.pocketop.only.OnlyMode.Problem;
import io.github.gjaku1031.pocketop.only.OnlyMode.Said;
import io.github.gjaku1031.pocketop.shellworker.WorkerVerb;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.TreeSet;

/** 언제 끄고 언제 되돌리나. 앱이 죽는 것은 같은 {@link Disk} 로 새 모드를 만드는 것이다 */
class OnlyModeTest {
    /** 앱이 죽어도 남는 것 */
    private static final class Disk implements OnlyMode.Store {
        boolean on = true, owed;
        Set<String> squeezed = new TreeSet<>();

        @Override public boolean on() { return on; }
        @Override public boolean owed() { return owed; }
        @Override public void owed(boolean o) { owed = o; }
        @Override public Set<String> squeezed() { return new TreeSet<>(squeezed); }
        @Override public void squeezed(Set<String> apps) { squeezed = new TreeSet<>(apps); }
    }

    private record Later(long at, long order, Runnable r) implements Comparable<Later> {
        @Override public int compareTo(Later o) { return at != o.at ? Long.compare(at, o.at) : Long.compare(order, o.order); }
    }

    /** 폰과 셸 쪽 상주 */
    private final class Phone implements OnlyMode.Port {
        final PriorityQueue<Later> queue = new PriorityQueue<>();
        final List<WorkerVerb> asked = new ArrayList<>();
        final OnlyMode mode = new OnlyMode(this, disk);
        long order;
        boolean held, cleared;
        Set<String> warned = Set.of();

        @Override public long now() { return now; }
        @Override public void later(long ms, Runnable r) { queue.add(new Later(now + ms, order++, r)); }

        @Override public Said ask(WorkerVerb verb, Collection<String> names) {
            asked.add(verb);
            if (verb == WorkerVerb.APPS_STOP && limited) return new Said(true, false, "");   // err limit, busy, 답이 끊김
            if (verb == WorkerVerb.APPS_STOP) told = Set.copyOf(names);
            if (!shell) return new Said(false, false, "");
            switch (verb) {
                case APPS_STOP:
                    if (refusal != null) return new Said(true, false, refusal);
                    assertTrue(disk.owed, "시키기 전에 적는다");
                    stopping = true;
                    return new Said(true, true, "on");
                case APPS_RESTORE:
                    stopping = false;
                    if (!stuck.isEmpty()) return new Said(true, false, "squeezed " + String.join("\nsqueezed ", stuck));
                    squeezed.clear();
                    return new Said(true, true, "");
                default:
                    return new Said(true, true, (stopping ? "on\nstops 3\nmemory 4000 7000\n" + (swept ? "swept\n" : "") : "off\n") + (squeezed.isEmpty() ? "" : "squeezed " + String.join("\nsqueezed ", squeezed)));
            }
        }

        @Override public Set<String> keep() { return keeps; }
        @Override public void hold(boolean on) { held = on; }
        @Override public void cleared(boolean yes) { cleared = mark = yes; }
        @Override public void warn(Set<String> stuck) { warned = stuck; }
        @Override public void changed() { }
        @Override public void log(String line) { }

        void run(long ms) {
            long end = now + ms;
            while (!queue.isEmpty() && queue.peek().at <= end) {
                Later l = queue.poll();
                now = Math.max(now, l.at);
                l.r.run();
            }
            now = end;
        }

        /** 모니터를 꽂고, 붙잡은 것이 풀리면 우분투가 켜진다 */
        void desktop() {
            mode.settings();
            mode.monitor(true);
            assertTrue(held);
            run(OnlyMode.POLL_MS);
            assertFalse(held);
            mode.vm(true);
        }

        Phase phase() { return mode.view().phase(); }
    }

    private final Disk disk = new Disk();
    private long now = 1_000_000;
    private boolean shell = true, stopping, swept = true;
    private String refusal;
    private boolean limited;
    private Set<String> keeps = Set.of("com.example.otp"), told = Set.of();
    /** 표시 파일: 앱이 죽어도 남는다 */
    private boolean mark;
    private Set<String> squeezed = new TreeSet<>(), stuck = Set.of();
    private Phone phone = new Phone();

    @Test void 켜지_않았으면_아무_일도_하지_않는다() {
        disk.on = false;
        phone.mode.settings();
        phone.mode.monitor(true);
        phone.mode.vm(true);
        phone.run(3_600_000);
        assertEquals(List.of(), phone.asked);
        assertFalse(phone.held);
    }

    @Test void 다_끈_뒤에_데스크탑을_켠다() {
        swept = false;
        phone.mode.settings();
        phone.mode.monitor(true);
        phone.run(5_000);
        assertTrue(phone.held);
        assertFalse(phone.cleared);
        swept = true;
        phone.run(OnlyMode.POLL_MS);
        assertFalse(phone.held);
        assertTrue(phone.cleared, "우분투를 켜기 전에 비운 것을 알린다");
        assertEquals(Phase.ON, phone.phase());
    }

    @Test void 오래_걸리면_다_끄지_못했어도_켠다() {
        swept = false;
        phone.mode.settings();
        phone.mode.monitor(true);
        phone.run(OnlyMode.HOLD_MS + OnlyMode.POLL_MS);
        assertFalse(phone.held);
        assertFalse(phone.cleared);
    }

    @Test void 셸에_닿지_못하면_바로_풀고_까닭을_보인다() {
        shell = false;
        phone.mode.settings();
        phone.mode.monitor(true);
        assertFalse(phone.held);
        assertFalse(disk.owed);
        assertEquals(Problem.SHELL, phone.mode.view().problem());
        phone.mode.vm(true);
        shell = true;
        phone.mode.shell();
        assertTrue(stopping, "상주가 뜨면 이어서 한다");
        assertFalse(phone.held, "켜진 데스크탑은 내리지 않는다");
        assertNull(phone.mode.view().problem());
    }

    @Test void 옛_안드로이드면_조르지_않는다() {
        refusal = "unsupported";
        phone.mode.settings();
        phone.mode.monitor(true);
        phone.mode.vm(true);
        phone.run(600_000);
        assertEquals(1, phone.asked.size());
        assertEquals(Problem.UNSUPPORTED, phone.mode.view().problem());
        assertFalse(disk.owed);
    }

    @Test void 모니터를_뽑거나_우분투가_꺼지고_조금_뒤에_되돌린다() {
        phone.desktop();
        phone.mode.monitor(false);
        phone.run(OnlyMode.GRACE_MS - 1);
        assertTrue(stopping);
        phone.run(1);
        assertFalse(stopping);
        assertFalse(disk.owed);
        assertFalse(phone.cleared);

        phone.mode.vm(false);
        phone.desktop();
        phone.run(OnlyMode.OPEN_MS + 1);
        phone.mode.vm(false);
        phone.run(OnlyMode.GRACE_MS);
        assertFalse(stopping);
    }

    @Test void 케이블을_다시_꽂으면_이어서_끈다() {
        phone.desktop();
        phone.mode.monitor(false);
        phone.run(OnlyMode.GRACE_MS / 2);
        phone.mode.monitor(true);
        phone.run(OnlyMode.GRACE_MS * 3);
        assertTrue(stopping);
        assertFalse(phone.asked.contains(WorkerVerb.APPS_RESTORE));
    }

    @Test void 모드를_끄면_바로_되돌린다() {
        phone.desktop();
        disk.on = false;
        phone.mode.settings();
        assertFalse(stopping);
        assertFalse(disk.owed);
    }

    @Test void 앱이_죽었다_뜨면_이어서_되돌린다() {
        phone.desktop();
        squeezed.add("com.example.chat");
        phone.run(OnlyMode.TICK_MS);
        assertEquals(Set.of("com.example.chat"), disk.squeezed, "앱 쪽 사본");
        phone = new Phone();
        phone.mode.settings();
        assertFalse(stopping);
        assertFalse(disk.owed);
        assertEquals(Set.of(), disk.squeezed);
    }

    @Test void 재부팅_뒤_셸에_닿지_못하면_알리고_닿으면_되돌린다() {
        disk.owed = true;
        disk.squeezed.add("com.example.chat");
        shell = false;
        phone.mode.settings();
        phone.run(OnlyMode.WARN_MS - 1);
        assertEquals(Set.of(), phone.warned);
        phone.run(OnlyMode.RETRY_MS);
        assertEquals(Set.of("com.example.chat"), phone.warned);
        assertEquals(Set.of("com.example.chat"), phone.mode.view().stuck());
        shell = true;
        phone.mode.shell();
        assertEquals(Set.of(), phone.warned);
        assertFalse(disk.owed);
    }

    @Test void 풀지_못한_앱은_적어_두고_다시_한다() {
        phone.desktop();
        stuck = Set.of("com.example.chat");
        disk.on = false;
        phone.mode.settings();
        assertTrue(disk.owed);
        assertEquals(stuck, disk.squeezed);
        stuck = Set.of();
        phone.run(OnlyMode.RETRY_MS);
        assertFalse(disk.owed);
    }

    @Test void 상주가_새로_뜨면_다시_시킨다() {
        phone.desktop();
        stopping = false;
        phone.run(OnlyMode.TICK_MS);
        assertTrue(stopping);
    }

    @Test void 상주를_내리기_전에_되돌린다() {
        phone.desktop();
        phone.mode.shellEnds();
        assertFalse(stopping);
        assertFalse(disk.owed);
    }

    @Test void 먼저_붙잡았는데_끌_일이_없으면_푼다() {
        disk.on = false;
        phone.held = true;
        phone.mode.grabbed();
        phone.mode.monitor(true);
        assertFalse(phone.held);
    }

    @Test void 남길_앱이_상주에_닿지_못했으면_다시_보낸다() {
        phone.desktop();
        limited = true;
        keeps = Set.of("com.example.otp", "com.example.chat");
        phone.mode.settings();
        limited = false;
        phone.run(3_600_000);
        assertTrue(stopping);
        assertEquals(keeps, told, "한 시간 뒤에도 남기라고 한 앱을 상주가 모른다");
    }

    @Test void 앱이_죽었다_떠서_되돌리면_비웠다는_표시도_거둔다() {
        phone.desktop();
        assertTrue(mark);
        phone = new Phone();
        disk.on = false;
        phone.mode.settings();
        phone.run(600_000);
        assertFalse(disk.owed);
        assertFalse(mark);
    }

    /** 이 뒤로 프로세스가 내려가고 꺼둠 표시가 남아 다시 해 볼 쪽이 없다: 지금 알려야 한다 */
    @Test void 상주_없이_Pocketop_을_끝내면_막힌_앱을_바로_알린다() {
        phone.desktop();
        squeezed.add("com.example.chat");
        phone.run(OnlyMode.TICK_MS);
        shell = false;
        phone.mode.shellEnds();
        assertTrue(disk.owed);
        assertEquals(Set.of("com.example.chat"), phone.warned);
    }

    @Test void 창에서_남길_앱을_고를_때마다_상주에_바로_전한다() {
        phone.desktop();
        int before = (int) phone.asked.stream().filter(v -> v == WorkerVerb.APPS_STOP).count();
        for (int i = 0; i < 11; i++) phone.mode.settings();
        assertEquals(11, phone.asked.stream().filter(v -> v == WorkerVerb.APPS_STOP).count() - before);
    }

    @Test void 끝낼_때_못_되돌린_것은_적힌_채_남아_다음에_뜰_때_풀고_알림을_거둔다() {
        phone.desktop();
        squeezed.add("com.example.chat");
        phone.run(OnlyMode.TICK_MS);
        shell = false;
        phone.mode.shellEnds();
        assertEquals(Set.of("com.example.chat"), disk.squeezed);
        phone = new Phone();
        phone.warned = Set.of("com.example.chat");
        shell = true;
        phone.mode.settings();
        assertFalse(disk.owed);
        assertEquals(Set.of(), disk.squeezed);
        assertEquals(Set.of(), phone.warned);
    }

    @Test void 상주가_스스로_그만두면_꺼졌다고_하지_않고_다시_시킨다() {
        phone.desktop();
        phone.run(OnlyMode.TICK_MS);
        assertNull(phone.mode.view().problem());
        stopping = false;
        limited = true;
        phone.run(OnlyMode.TICK_MS);
        assertEquals(Problem.PHONE, phone.mode.view().problem());
        limited = false;
        phone.run(2 * OnlyMode.TICK_MS);
        assertTrue(stopping);
        assertNull(phone.mode.view().problem());
    }

    @Test void 켜진_뒤_상주가_죽으면_끄고_있다고_하지_않는다() {
        assertFalse(phone.mode.view().clearing());
        phone.desktop();
        assertTrue(phone.mode.view().clearing());
        shell = false;
        phone.run(OnlyMode.TICK_MS);
        assertEquals(Problem.SHELL, phone.mode.view().problem());
        assertFalse(phone.mode.view().clearing());
        shell = true;
        phone.run(OnlyMode.TICK_MS);
        assertNull(phone.mode.view().problem());
        assertTrue(phone.mode.view().clearing());
    }

    @Test void 상주에_다시_닿을_때마다_묻기가_겹쳐_늘지_않는다() {
        phone.desktop();
        phone.run(OnlyMode.TICK_MS);
        for (int i = 0; i < 10; i++) phone.mode.shell();
        int before = (int) phone.asked.stream().filter(v -> v == WorkerVerb.APPS_STATE).count();
        phone.run(600_000);
        long asked = phone.asked.stream().filter(v -> v == WorkerVerb.APPS_STATE).count() - before;
        assertEquals(600_000 / OnlyMode.TICK_MS, asked, "10분에 묻는 횟수");
    }
}
