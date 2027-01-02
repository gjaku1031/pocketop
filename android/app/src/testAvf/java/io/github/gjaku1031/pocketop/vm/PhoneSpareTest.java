package io.github.gjaku1031.pocketop.vm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.vm.VmClient.State;

import org.junit.jupiter.api.Test;

/** 뒤 앱 정리는 가상 머신이 도는 동안만 그쪽이 맡는다 */
class PhoneSpareTest {
    private VmClient.StatusListener to;
    private int made;

    private final PhoneSpare spare = new PhoneSpare(new VmDesk.Remote() {
        @Override public void watch(VmClient.StatusListener l) { to = l; }
        @Override public void start(int memMb) { throw new AssertionError(); }
        @Override public void install(VmDisks.Permit p) { throw new AssertionError(); }
        @Override public void stop(boolean force) { throw new AssertionError(); }
        @Override public void swap(SwapPlan.Choice choice) { throw new AssertionError(); }
        @Override public void hold() { throw new AssertionError(); }
        @Override public void close() { throw new AssertionError(); }
        @Override public void roomMade(int gainedMb) { made = gainedMb; }
    }, done -> done.accept(700));

    private void say(State s) {
        to.status(new VmStatus(s, null, 2048, 4, true, true, 2048, 1, VmClient.Ubuntu.ABSENT, null, 0, VmStatus.Disk.FINE, VmStatus.Swap.NONE, VmStatus.Ended.NONE));
    }

    @Test void 켜는_중부터_다_꺼질_때까지만_맡는다() {
        assertFalse(spare.live(), "아직 듣지 못했다");
        for (State s : new State[]{State.STARTING, State.UP, State.STOPPING}) {
            say(s);
            assertTrue(spare.live(), s.name());
        }
        say(State.OFF);
        assertFalse(spare.live());
        say(State.UP);
        say(State.DIED);
        assertFalse(spare.live());
    }

    @Test void 자리를_비워_달라고_하면_정리하고_는_만큼을_답한다() {
        to.room();
        assertEquals(700, made);
    }
}
