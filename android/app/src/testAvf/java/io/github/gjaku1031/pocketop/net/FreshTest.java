package io.github.gjaku1031.pocketop.net;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

class FreshTest {
    @Test void 부른_뒤에_시작한_답만_주고_기다리는_것은_하나로_묶는다() throws Exception {
        AtomicInteger asked = new AtomicInteger();
        Semaphore started = new Semaphore(0), go = new Semaphore(0);
        Fresh<Integer> f = new Fresh<>(() -> {
            int n = asked.incrementAndGet();
            started.release();
            go.acquireUninterruptibly();
            return n;
        });
        CompletableFuture<Integer> first = CompletableFuture.supplyAsync(f::get, r -> new Thread(r).start());
        assertTrue(started.tryAcquire(10, TimeUnit.SECONDS));
        List<CompletableFuture<Integer>> later = new ArrayList<>();
        for (int i = 0; i < 20; i++) later.add(CompletableFuture.supplyAsync(f::get, r -> new Thread(r).start()));
        Thread.sleep(200);   // 모두 기다리게
        assertEquals(1, asked.get());
        go.release();
        assertEquals(1, first.get(10, TimeUnit.SECONDS));
        assertTrue(started.tryAcquire(10, TimeUnit.SECONDS));
        go.release();
        for (CompletableFuture<Integer> l : later) assertEquals(2, l.get(10, TimeUnit.SECONDS), "도는 중이던 1 의 답이 아니다");
        go.release();
        assertEquals(3, f.get());
    }

    @Test void 던져도_다음_물음은_된다() {
        boolean[] bad = {true};
        Fresh<String> f = new Fresh<>(() -> {
            if (bad[0]) throw new IllegalStateException();
            return "답";
        });
        assertThrows(IllegalStateException.class, f::get);
        bad[0] = false;
        assertEquals("답", f.get());
        assertNull(new Fresh<String>(() -> null).get());
    }
}
