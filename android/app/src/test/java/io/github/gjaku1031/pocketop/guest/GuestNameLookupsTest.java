package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** 안드로이드에 묻기를 밀리지 않게 나누는 것 ({@link GuestNameLookups}): 기한, 같은 이름 묶기, 일꾼 한도 */
class GuestNameLookupsTest {
    private final ExecutorService askers = Executors.newCachedThreadPool();
    private final CountDownLatch release = new CountDownLatch(1);

    @AfterEach
    void tearDown() {
        release.countDown();
        askers.shutdownNow();
    }

    private static long in(long ms) { return System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(ms); }

    private static List<byte[]> one() {
        List<byte[]> out = new ArrayList<>();
        out.add(new byte[]{(byte) 192, 0, 2, 1});
        return out;
    }

    /** 풀어 줄 때까지 막히는 안드로이드 */
    private List<byte[]> blocked() {
        try {
            release.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return one();
    }

    @Test
    void answersWhatAndroidSaid() {
        GuestNameLookups l = new GuestNameLookups(name -> one(), 4);
        List<byte[]> got = l.find("host.example.com", in(1000));
        assertNotNull(got);
        assertEquals(1, got.size());
        assertNull(new GuestNameLookups(name -> null, 4).find("host.example.com", in(1000)), "다시 물어볼 일");
        assertTrue(new GuestNameLookups(name -> new ArrayList<>(), 4).find("host.example.com", in(1000)).isEmpty(), "없는 이름");
        assertNull(new GuestNameLookups(name -> { throw new IllegalStateException("x"); }, 4).find("host.example.com", in(1000)),
                "안드로이드 쪽의 예외는 다시 물어볼 일로");
    }

    @Test
    void doesNotAskAfterTheDeadline() {
        AtomicInteger asked = new AtomicInteger();
        GuestNameLookups l = new GuestNameLookups(name -> { asked.incrementAndGet(); return one(); }, 4);
        assertNull(l.find("host.example.com", System.nanoTime() - 1));
        assertEquals(0, asked.get(), "훅이 이미 떠난 물음은 안드로이드에 묻지 않는다");
    }

    @Test
    void givesUpAtTheDeadlineAndTheLateAnswerIsNotKept() {
        AtomicInteger asked = new AtomicInteger();
        GuestNameLookups l = new GuestNameLookups(name -> { asked.incrementAndGet(); return blocked(); }, 4);
        long t0 = System.nanoTime();
        assertNull(l.find("slow.example.com", in(200)));
        long took = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0);
        assertTrue(took >= 150 && took < 2000, "기한까지만 기다린다: " + took + "ms");
        release.countDown();
        waitUntil(() -> l.running() == 0);
        // 캐시는 두지 않는다: 다음 물음은 다시 안드로이드에 (안드로이드가 TTL 대로 기억한다)
        assertNotNull(l.find("slow.example.com", in(1000)));
        assertEquals(2, asked.get());
    }

    @Test
    void sameNameAtOnceIsAskedOnce() throws Exception {
        AtomicInteger asked = new AtomicInteger();
        GuestNameLookups l = new GuestNameLookups(name -> { asked.incrementAndGet(); return blocked(); }, 4);
        List<Future<List<byte[]>>> got = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            String name = i % 2 == 0 ? "same.example.com" : "SAME.example.com";
            got.add(askers.submit(() -> l.find(name, in(5000))));
        }
        waitUntil(() -> asked.get() >= 1);
        Thread.sleep(100);
        release.countDown();
        for (Future<List<byte[]>> f : got) assertNotNull(f.get(5, TimeUnit.SECONDS));
        assertEquals(1, asked.get(), "느린 망에서 같은 이름을 거듭 물어도 안드로이드에는 한 번");
    }

    @Test
    void fullWorkersRefuseAtOnceAndRecover() throws Exception {
        GuestNameLookups l = new GuestNameLookups(name -> name.startsWith("slow") ? blocked() : one(), 2);
        askers.submit(() -> l.find("slow1.example.com", in(10_000)));
        askers.submit(() -> l.find("slow2.example.com", in(10_000)));
        waitUntil(() -> l.running() == 2);
        long t0 = System.nanoTime();
        assertNull(l.find("other.example.com", in(5000)), "일꾼이 다 차면 기다리지 않고 잠깐 실패");
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0) < 1000);
        // 묶이는 물음은 일꾼이 차 있어도 된다
        Future<List<byte[]>> joined = askers.submit(() -> l.find("slow1.example.com", in(5000)));
        release.countDown();
        assertNotNull(joined.get(5, TimeUnit.SECONDS));
        waitUntil(() -> l.running() == 0);
        assertNotNull(l.find("other.example.com", in(5000)), "막힘이 풀리면 곧바로 다시 받는다");
    }

    static void waitUntil(java.util.function.BooleanSupplier ok) {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!ok.getAsBoolean()) {
            if (System.nanoTime() > end) throw new AssertionError("5초 안에 되지 않음");
            try { Thread.sleep(10); } catch (InterruptedException e) { throw new AssertionError(e); }
        }
    }
}
