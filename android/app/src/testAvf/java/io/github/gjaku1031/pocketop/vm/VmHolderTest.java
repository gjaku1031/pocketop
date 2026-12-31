package io.github.gjaku1031.pocketop.vm;

import static org.junit.jupiter.api.Assertions.assertEquals;

import android.os.IBinder;
import android.os.RemoteException;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

/** 붙잡아 달라고 한 프로세스가 죽었을 때 */
class VmHolderTest {
    private final List<Boolean> door = new ArrayList<>();
    private final VmHolder holder = new VmHolder(door::add);
    private final List<IBinder.DeathRecipient> watching = new ArrayList<>();

    private IBinder process(boolean dead) {
        return (IBinder) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {IBinder.class}, (p, m, args) -> {
            if (m.getName().equals("linkToDeath")) {
                if (dead) throw new RemoteException();
                watching.add((IBinder.DeathRecipient) args[0]);
                return null;
            }
            if (m.getName().equals("unlinkToDeath")) return watching.remove(args[0]);
            throw new AssertionError(m);
        });
    }

    @Test void 풀지_못하고_죽으면_대신_푼다() {
        holder.hold(true, process(false));
        assertEquals(List.of(true), door);
        watching.get(0).binderDied();
        assertEquals(List.of(true, false), door);
        assertEquals(List.of(), watching);
    }

    @Test void 풀었거나_다시_붙잡았으면_앞의_죽음을_보지_않는다() {
        holder.hold(true, process(false));
        holder.hold(true, process(false));
        assertEquals(1, watching.size());
        holder.hold(false, null);
        assertEquals(List.of(), watching);
        assertEquals(List.of(true, true, false), door);
    }

    @Test void 붙잡자마자_죽었으면_거절하지_않는다() {
        holder.hold(true, process(true));
        assertEquals(List.of(false), door);
    }
}
