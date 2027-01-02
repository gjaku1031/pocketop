package io.github.gjaku1031.pocketop.vm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.ServiceConnection;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;

/** 상태가 듣는 쪽에 닿는 차례. {@code :vm} 에 묶는 것은 흉내만 낸다 */
@Timeout(30)
class VmClientTest {
    private static VmClient client() {
        return new VmClient(new ContextWrapper(null) {
            @Override public Context getApplicationContext() { return this; }
            @Override public boolean bindService(Intent i, int flags, Executor e, ServiceConnection c) { return true; }
        });
    }

    private static VmStatus status(VmClient.State now, VmClient.Ubuntu ubuntu) {
        return new VmStatus(now, null, 2048, 4, true, true, 2048, 1, ubuntu, null, 0, VmStatus.Disk.FINE, VmStatus.Swap.NONE, VmStatus.Ended.NONE);
    }

    /** 듣기 시작하며 지금 것을 받는 사이에 새것이 왔다. 옛것이 나중에 닿으면 다음 변화까지 그대로 남는다 */
    @Test void 듣기_시작하는_사이에_온_새_상태를_옛_상태가_덮지_않는다() throws Exception {
        VmClient c = client();
        VmStatus old = status(VmClient.State.UP, VmClient.Ubuntu.ABSENT), fresh = status(VmClient.State.UP, VmClient.Ubuntu.RUNNING);
        c.heard(old);
        List<VmStatus> seen = new ArrayList<>();
        CountDownLatch told = new CountDownLatch(1);
        Thread binder = new Thread(() -> c.heard(fresh));
        c.watch(s -> {
            if (s == old) {
                // 옛것을 받아 적기 바로 전에 새것이 온다. 차례를 지키면 이것이 끝나야 닿는다
                binder.start();
                try {
                    told.await(300, TimeUnit.MILLISECONDS);
                } catch (InterruptedException e) {
                    throw new AssertionError(e);
                }
            }
            synchronized (seen) {
                seen.add(s);
            }
            if (s == fresh) told.countDown();
        });
        assertTrue(told.await(10, TimeUnit.SECONDS));
        binder.join();
        assertEquals(List.of(old, fresh), seen);
    }
}
