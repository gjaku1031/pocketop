package io.github.gjaku1031.pocketop.vm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.vm.VmClient.State;
import io.github.gjaku1031.pocketop.vm.VmStatus.Disk;

import org.junit.jupiter.api.Test;

/** 모니터 안내에 줄 단계와 까닭 */
class VmStageTest {
    private VmClient.StatusListener to;
    private long clock;
    private int calls, runs = 1;
    private VmClient.Ubuntu ubuntu = VmClient.Ubuntu.INSTALLED;

    private final VmStage stage = new VmStage(new VmDesk.Remote() {
        @Override public void watch(VmClient.StatusListener l) { to = l; }
        @Override public void start(int memMb) { throw new AssertionError(); }
        @Override public void install(VmDisks.Permit p) { throw new AssertionError(); }
        @Override public void stop(boolean force) { throw new AssertionError(); }
        @Override public void swap(SwapPlan.Choice choice) { throw new AssertionError(); }
        @Override public void hold() { throw new AssertionError(); }
        @Override public void close() { throw new AssertionError(); }
        @Override public void roomMade(int gainedMb) { throw new AssertionError(); }
    }, Runnable::run, () -> clock);

    private void say(State s, VmWhy why, Disk disk) {
        to.status(new VmStatus(s, why, 2048, 4, true, true, 2048, runs, ubuntu, null, 0, disk, VmStatus.Swap.NONE, VmStatus.Ended.NONE));
    }

    @Test void 아직_듣지_못했으면_아무_말도_하지_않는다() {
        assertEquals(new VmStage.Now(null, 0, false, null, 0, 0), stage.now(5000));
    }

    @Test void 켜지는_차례와_그_차례가_된_때를_안다() {
        ubuntu = VmClient.Ubuntu.ABSENT;
        say(State.STARTING, null, Disk.FINE);
        clock = 1000;
        say(State.UP, null, Disk.CHECKING);   // initrd 가 답한다
        assertEquals(VmStage.Step.DISK, stage.now(1000).step());
        clock = 200_000;
        say(State.UP, null, Disk.REPAIRED);
        assertEquals(new VmStage.Now(VmStage.Step.UBUNTU, 0, false, null, 0, 0), stage.now(200_000), "살핀 시간은 켜지는 시간에 넣지 않는다");
        clock = 210_000;
        ubuntu = VmClient.Ubuntu.RUNNING;
        say(State.UP, null, Disk.REPAIRED);
        clock = 215_000;
        say(State.UP, null, Disk.REPAIRED);   // 담은 스왑의 양만 바뀌었다
        assertEquals(new VmStage.Now(VmStage.Step.DESKTOP, 10_000, false, null, 0, 0), stage.now(220_000));
        runs++;
        say(State.UP, null, Disk.REPAIRED);
        assertEquals(5000, stage.now(220_000).stepMs(), "그사이 다시 켜졌다");
        say(State.STOPPING, null, Disk.FINE);
        assertNull(stage.now(220_000).step());
    }

    @Test void 상관없는_것이_바뀌면_안내를_다시_그리지_않는다() {
        Runnable r = () -> calls++;
        stage.add(r);
        say(State.UP, null, Disk.FINE);
        say(State.UP, null, Disk.FINE);
        assertEquals(1, calls);
        say(State.DIED, VmWhy.of(VmWhy.Kind.DIED, 3), Disk.FINE);
        assertEquals(2, calls);
        stage.remove(r);
        say(State.OFF, null, Disk.FINE);
        assertEquals(2, calls);
    }

    @Test void 꺼져_있을_때만_까닭을_말한다() {
        VmWhy full = VmWhy.of(VmWhy.Kind.STORAGE, 100, 500);
        say(State.STOPPING, full, Disk.FINE);
        assertNull(stage.now(0).why());
        say(State.OFF, full, Disk.FINE);
        VmStage.Now now = stage.now(0);
        assertEquals(full.text(), now.why());
        assertEquals(R.string.vm_todo_storage, now.todo());
        assertEquals(R.string.home_desktop_no_storage, now.tile());
        say(State.OFF, VmWhy.of(VmWhy.Kind.GUEST_OFF), Disk.FINE);
        assertNull(stage.now(0).why(), "스스로 끈 사람에게 까닭은 뻔하다");
        say(State.STOPPING, VmWhy.of(VmWhy.Kind.STUCK), Disk.FINE);
        assertNotEquals(null, stage.now(0).why(), "거기서 끝이다");
    }

    @Test void 디스크가_상하면_켜진_채로_남으므로_그동안_말한다() {
        ubuntu = VmClient.Ubuntu.ABSENT;
        say(State.UP, null, Disk.BROKEN);
        assertTrue(stage.now(0).diskBroken());
        say(State.OFF, null, Disk.FINE);
        assertFalse(stage.now(0).diskBroken());
    }

    @Test void 우분투의_메모리는_준_것과_담은_스왑이고_꺼지면_없다() {
        assertEquals(-1, stage.ubuntuKb());
        to.status(new VmStatus(State.UP, null, 2048, 4, true, true, 2048, 1, ubuntu, null, 0, Disk.FINE, new VmStatus.Swap(VmStatus.Swap.Now.ON, 4096, 1000), VmStatus.Ended.NONE));
        assertEquals(3048 * 1024, stage.ubuntuKb());
        say(State.OFF, null, Disk.FINE);
        assertEquals(0, stage.ubuntuKb());
    }

    @Test void 디스크의_우분투가_답하면_안내를_다시_그린다() {
        stage.add(() -> calls++);
        ubuntu = VmClient.Ubuntu.ABSENT;
        say(State.UP, null, Disk.FINE);
        ubuntu = VmClient.Ubuntu.RUNNING;
        say(State.UP, null, Disk.FINE);
        assertEquals(2, calls);
    }
}
