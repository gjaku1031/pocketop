package io.github.gjaku1031.pocketop.cpumode;

import static io.github.gjaku1031.pocketop.shellworker.WorkerVerb.CPU_LIMIT;
import static io.github.gjaku1031.pocketop.shellworker.WorkerVerb.CPU_RELEASE;
import static io.github.gjaku1031.pocketop.shellworker.WorkerVerb.CPU_STATE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.cpulimit.CpuDesk;
import io.github.gjaku1031.pocketop.cpumode.CpuMode.Now;
import io.github.gjaku1031.pocketop.cpumode.CpuMode.Said;
import io.github.gjaku1031.pocketop.shellworker.WorkerVerb;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.PriorityQueue;

/** 언제 낮추고 언제 되돌리나. 앱이 죽는 것은 같은 {@link Disk} 로 새 것을 만드는 것이다 */
class CpuModeTest {
    /** 앱이 죽어도 남는 것 */
    private static final class Disk implements CpuMode.Store {
        boolean cool = true, owed;

        @Override public boolean cool() { return cool; }
        @Override public boolean owed() { return owed; }
        @Override public void owed(boolean o) { owed = o; }
    }

    private record Later(long at, long order, Runnable r) implements Comparable<Later> {
        @Override public int compareTo(Later o) { return at != o.at ? Long.compare(at, o.at) : Long.compare(order, o.order); }
    }

    /** 폰과 셸 쪽 상주 */
    private final class Phone implements CpuMode.Port {
        final PriorityQueue<Later> queue = new PriorityQueue<>();
        final CpuMode mode = new CpuMode(this, disk);
        long order;
        boolean warned;

        @Override public long now() { return now; }
        @Override public void later(long ms, Runnable r) { queue.add(new Later(now + ms, order++, r)); }

        @Override public Said ask(WorkerVerb verb) {
            asked.add(verb);
            if (!shell) return new Said(false, false, "");
            if (busy) return new Said(true, false, "");
            return switch (verb) {
                case CPU_LIMIT -> {
                    assertTrue(disk.owed, "시키기 전에 적는다");
                    if (limit.equals(CpuDesk.HELD)) saver = true;
                    yield new Said(true, !limit.equals(CpuDesk.FAILED), limit);
                }
                case CPU_RELEASE -> {
                    if (!stuck) saver = false;
                    yield new Said(true, !stuck, stuck ? CpuDesk.FAILED : CpuDesk.NONE);
                }
                default -> new Said(true, true, state + "\nsaver " + (saver ? 1 : 0));
            };
        }

        @Override public void warn(boolean stuck) { warned = stuck; }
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
    }

    private final Disk disk = new Disk();
    private final List<WorkerVerb> asked = new ArrayList<>();
    private long now = 1_000;
    private boolean shell = true, busy, stuck, saver;
    private String limit = CpuDesk.HELD, state = CpuDesk.HELD;
    private Phone phone = new Phone();

    private Now at() { return phone.mode.now(); }

    /** 그동안 상주에 시킨 것 */
    private List<WorkerVerb> took() {
        List<WorkerVerb> l = List.copyOf(asked);
        asked.clear();
        return l;
    }

    private void open() {
        phone.mode.settings();
        phone.mode.desktop(true);
    }

    @Test void 데스크탑을_쓰는_동안만_낮춘다() {
        phone.mode.settings();
        assertEquals(List.of(), took());
        phone.mode.desktop(true);
        assertEquals(List.of(CPU_LIMIT), took());
        assertEquals(Now.LIMITED, at());
        phone.mode.desktop(false);
        phone.run(CpuMode.GRACE_MS - 1);
        assertEquals(List.of(), took(), "케이블이 잠깐 빠진 것일 수 있다");
        phone.run(1);
        assertEquals(List.of(CPU_RELEASE), took());
        assertEquals(Now.OFF, at());
        assertFalse(disk.owed);
    }

    @Test void 잠깐_사라졌다_온_데스크탑은_그대로_낮춘_채다() {
        open();
        took();
        phone.mode.desktop(false);
        phone.run(CpuMode.GRACE_MS / 2);
        phone.mode.desktop(true);
        phone.run(CpuMode.GRACE_MS * 3);
        assertEquals(List.of(), took());
        assertEquals(Now.LIMITED, at());
    }

    @Test void 보통이면_아무것도_하지_않고_보통으로_바꾸면_바로_되돌린다() {
        disk.cool = false;
        open();
        assertEquals(List.of(), took());
        disk.cool = true;
        phone.mode.settings();
        assertEquals(List.of(CPU_LIMIT), took());
        disk.cool = false;
        phone.mode.settings();
        assertEquals(List.of(CPU_RELEASE), took());
    }

    @Test void 사용자가_켜_둔_절전_모드에는_손대지_않는다() {
        limit = CpuDesk.YOURS;
        open();
        assertEquals(Now.YOURS, at());
        assertFalse(disk.owed, "되돌릴 것이 없다");
        phone.mode.saver(false);   // 사용자가 제 것을 껐다
        phone.run(CpuMode.RETRY_MS * 3);
        assertEquals(List.of(CPU_LIMIT), took());
        phone.mode.desktop(false);
        phone.run(CpuMode.GRACE_MS);
        assertEquals(List.of(), took());
        assertEquals(Now.OFF, at());
    }

    @Test void 쓰는_중에_사용자가_끄면_그_데스크탑에는_다시_켜지_않는다() {
        open();
        took();
        state = CpuDesk.LET_GO;
        phone.mode.saver(false);
        assertEquals(List.of(CPU_STATE), took());
        assertEquals(Now.LET_GO, at());
        assertFalse(disk.owed);
        phone.mode.shell();
        phone.mode.desktop(false);
        phone.mode.desktop(true);
        phone.run(CpuMode.RETRY_MS * 3);
        assertEquals(List.of(), took());
        phone.mode.desktop(false);
        phone.run(CpuMode.GRACE_MS);
        phone.mode.desktop(true);
        assertEquals(List.of(CPU_LIMIT), took(), "새로 연 데스크탑에는 고른 대로");
    }

    @Test void 끈_뒤에_설정에서_다시_고르면_켠다() {
        open();
        state = CpuDesk.LET_GO;
        phone.mode.saver(false);
        took();
        phone.mode.settings();
        assertEquals(List.of(CPU_LIMIT), took());
    }

    @Test void 새로_뜬_상주가_되돌린_것은_사용자가_끈_것이_아니다() {
        open();
        took();
        state = CpuDesk.NONE;
        phone.mode.saver(false);
        assertEquals(List.of(CPU_STATE, CPU_LIMIT), took());
        assertEquals(Now.LIMITED, at());
    }

    @Test void 끈_까닭을_상주에_묻지_못하면_나중에_다시_묻고_그동안_켜지_않는다() {
        open();
        took();
        shell = false;
        phone.mode.saver(false);
        assertEquals(Now.LET_GO, at());
        assertTrue(disk.owed);
        shell = true;
        state = CpuDesk.LET_GO;
        phone.run(CpuMode.RETRY_MS);
        assertEquals(List.of(CPU_STATE, CPU_STATE), took());
        assertFalse(disk.owed);
        assertEquals(Now.LET_GO, at());
    }

    @Test void 우리가_끈_것에_놀라지_않는다() {
        open();
        phone.mode.desktop(false);
        phone.run(CpuMode.GRACE_MS);
        took();
        phone.mode.saver(false);
        assertEquals(List.of(), took());
        assertEquals(Now.OFF, at());
    }

    @Test void 셸에_닿지_못하면_걸지_않고_그렇게_말하고_상주가_뜨면_건다() {
        shell = false;
        open();
        assertEquals(Now.NO_SHELL, at());
        assertFalse(disk.owed, "시작하지 않았다");
        shell = true;
        phone.mode.shell();
        assertEquals(Now.LIMITED, at());
    }

    @Test void 상주가_바쁘면_다시_하고_걸렸을지_모르니_적어_둔다() {
        busy = true;
        open();
        assertTrue(disk.owed);
        busy = false;
        phone.run(CpuMode.RETRY_MS);
        assertEquals(Now.LIMITED, at());
    }

    @Test void 폰이_절전_모드를_켜지_않으면_그_데스크탑에는_되풀이하지_않는다() {
        limit = CpuDesk.FAILED;
        open();
        phone.run(CpuMode.RETRY_MS * 5);
        assertEquals(Now.REFUSED, at());
        assertEquals(List.of(CPU_LIMIT), took());
        phone.mode.desktop(false);
        phone.run(CpuMode.GRACE_MS);
        assertEquals(List.of(CPU_RELEASE), took(), "남은 것이 있을 수 있다");
        assertFalse(disk.owed);
    }

    @Test void 앱이_죽었다_뜨면_이어서_되돌린다() {
        open();
        took();
        phone = new Phone();
        phone.mode.settings();
        assertEquals(List.of(CPU_RELEASE), took());
        assertFalse(disk.owed);
    }

    @Test void 되돌리지_못하면_되풀이하고_오래_가면_알린다() {
        open();
        stuck = true;
        disk.cool = false;
        phone.mode.settings();
        assertEquals(Now.STUCK, at());
        phone.run(CpuMode.WARN_MS - 1);
        assertFalse(phone.warned);
        phone.run(CpuMode.RETRY_MS);
        assertTrue(phone.warned);
        assertTrue(disk.owed);
        stuck = false;
        phone.run(CpuMode.RETRY_MS);
        assertFalse(phone.warned);
        assertFalse(disk.owed);
        assertEquals(Now.OFF, at());
    }

    @Test void 상주를_내리기_전에_되돌리고_못_하면_바로_알린다() {
        open();
        took();
        phone.mode.shellEnds();
        assertEquals(List.of(CPU_RELEASE), took());
        phone.mode.shell();
        stuck = true;
        phone.mode.shellEnds();
        assertTrue(phone.warned);
        assertTrue(disk.owed);
    }
}
