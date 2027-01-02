package io.github.gjaku1031.pocketop.vm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.vm.VmClient.State;
import io.github.gjaku1031.pocketop.vm.VmStatus.Disk;

import org.junit.jupiter.api.Test;

import java.util.List;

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
        assertEquals(new VmStage.Now(null, 0, false, null), stage.now(5000));
    }

    @Test void 켜지는_차례와_그_차례가_된_때를_안다() {
        ubuntu = VmClient.Ubuntu.ABSENT;
        say(State.STARTING, null, Disk.FINE);
        clock = 1000;
        say(State.UP, null, Disk.CHECKING);   // initrd 가 답한다
        assertEquals(VmStage.Step.DISK, stage.now(1000).step());
        clock = 200_000;
        say(State.UP, null, Disk.REPAIRED);
        assertEquals(new VmStage.Now(VmStage.Step.UBUNTU, 0, false, null), stage.now(200_000), "살핀 시간은 켜지는 시간에 넣지 않는다");
        clock = 210_000;
        ubuntu = VmClient.Ubuntu.RUNNING;
        say(State.UP, null, Disk.REPAIRED);
        clock = 215_000;
        say(State.UP, null, Disk.REPAIRED);   // 담은 스왑의 양만 바뀌었다
        assertEquals(new VmStage.Now(VmStage.Step.DESKTOP, 10_000, false, null), stage.now(220_000));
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

    private VmStage.Why why(State now, VmWhy.Kind kind, Object... args) {
        say(now, VmWhy.of(kind, args), Disk.FINE);
        return stage.now(0).why();
    }

    @Test void 까닭_아래에_할_일을_적는다() {
        String text = VmWhy.of(VmWhy.Kind.STORAGE, 100, 500).text();
        assertEquals(new VmStage.Why(null, text + "\n폰의 저장 공간을 비운 뒤 우분투 데스크톱 타일로 다시 시작", text, R.string.home_desktop_no_storage), why(State.OFF, VmWhy.Kind.STORAGE, 100, 500));
        assertNull(why(State.OFF, VmWhy.Kind.GUEST_OFF), "스스로 끈 사람에게 까닭은 뻔하다");
    }

    @Test void 폰의_메모리가_모자라면_얼마가_모자라고_무엇을_할지_말한다() {
        VmStage.Why w = why(State.OFF, VmWhy.Kind.MEMORY, 3000, 596);
        assertEquals("폰 메모리가 부족하여 우분투를 켜지 못함", w.title());
        assertTrue(w.message().startsWith("596MB가 더 필요함\n"), w.message());
        assertTrue(w.phone().contains("596MB"), w.phone());
        assertEquals(R.string.home_desktop_no_room, w.tile());
    }

    @Test void 돌다가_메모리가_모자라_끄면_끄는_동안에도_까닭을_말한다() {
        for (State now : List.of(State.STOPPING, State.OFF)) {   // 이음이 먼저 끊기면 끄는 중에 안내가 뜬다
            VmStage.Why w = why(now, VmWhy.Kind.LOW_MEMORY, 1500);
            assertEquals("폰 메모리가 부족하여 우분투를 껐습니다", w.title());
            assertEquals(w.title(), w.phone());
            assertEquals("열려 있던 프로그램은 닫힘. 저장한 파일은 그대로\n폰의 우분투 데스크톱 타일로 다시 시작", w.message());
            assertEquals(R.string.home_desktop_no_room, w.tile());
        }
    }

    @Test void 다른_Pocketop_이_켜져_있으면_그렇다고_말한다() {
        VmStage.Why w = why(State.OFF, VmWhy.Kind.OTHER_APP);
        assertEquals("다른 Pocketop이 켜져 있어 데스크톱을 켜지 않음", w.title());
        assertEquals(w.title(), w.phone());
        assertTrue(w.message().contains("‘종료’"), w.message());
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
