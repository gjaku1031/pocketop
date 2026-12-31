package io.github.gjaku1031.pocketop.vm;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.gjaku1031.pocketop.vm.VmClient.State;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** 우분투가 도는 동안만 폰을 깨워 둔다 */
class VmAwakeTest {
    private final List<String> lock = new ArrayList<>();
    private final VmAwake awake = new VmAwake(new VmAwake.Lock() {
        @Override public void on() { lock.add("on"); }
        @Override public void offSoon() { lock.add("off"); }
    });

    private void did(String... what) {
        assertEquals(List.of(what), lock);
        lock.clear();
    }

    @Test void 가상_머신이_도는_동안만_깨워_둔다() {
        awake.monitor(true);
        did();
        awake.state(State.STARTING);
        did("on");
        awake.state(State.UP);
        awake.state(State.STOPPING);
        did();
        awake.state(State.OFF);
        did("off");
        awake.state(State.STARTING);
        awake.state(State.DIED);
        did("on", "off");
    }

    @Test void 설정을_끄면_모니터가_꽂힌_동안만이다() {
        awake.state(State.UP);
        did("on");
        awake.setting(false);
        did("off");
        awake.monitor(true);
        did("on");
        awake.monitor(false);
        did("off");
        awake.state(State.STOPPING);   // 다 꺼질 때까지는 재우지 않는다
        did("on");
        awake.state(State.OFF);
        did("off");
    }
}
