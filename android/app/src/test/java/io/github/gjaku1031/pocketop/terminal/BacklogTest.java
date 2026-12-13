package io.github.gjaku1031.pocketop.terminal;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.ByteArrayOutputStream;
import java.util.Random;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** 끝없이 쓰는 프로그램이 메인 스레드를 덮지 않게 (#40 리뷰) */
@Timeout(20)
class BacklogTest {
    private static final int READ = 4096;

    private final LinkedBlockingQueue<Runnable> main = new LinkedBlockingQueue<>();
    private final Backlog backlog = new Backlog(main::add);
    private final ByteArrayOutputStream fed = new ByteArrayOutputStream();

    /** 읽는 스레드: 쉬지 않고 넘긴다 */
    private Thread reader(byte[] all, java.util.function.Consumer<byte[]> feed) {
        Thread t = new Thread(() -> {
            try {
                for (int at = 0; at < all.length; at += READ) backlog.pass(java.util.Arrays.copyOfRange(all, at, Math.min(all.length, at + READ)), feed);
            } catch (InterruptedException e) { throw new AssertionError(e); }
        });
        t.setDaemon(true);
        t.start();
        return t;
    }

    private static void waiting(Thread t) throws InterruptedException { while (t.getState() != Thread.State.WAITING) Thread.sleep(1); }

    @Test void 메인_스레드가_못_받는_동안에는_읽는_쪽이_멈춘다() throws Exception {
        byte[] all = new byte[10 * Backlog.MAX + 7];
        new Random(40).nextBytes(all);
        Thread t = reader(all, fed::writeBytes);
        waiting(t);
        assertEquals(Backlog.MAX / READ, main.size());
        main.remove().run();
        while (main.size() < Backlog.MAX / READ) Thread.sleep(1);
        waiting(t);
        assertEquals(Backlog.MAX / READ, main.size(), "먹인 만큼만 더 들어온다");
        while (fed.size() < all.length) main.poll(10, TimeUnit.SECONDS).run();
        assertArrayEquals(all, fed.toByteArray(), "차례도 내용도 그대로다");
        t.join();
    }

    @Test void 닫힌_터미널의_것을_버려도_기다리던_읽기가_풀린다() throws Exception {
        Thread t = reader(new byte[3 * Backlog.MAX], chunk -> { });
        waiting(t);
        while (t.isAlive()) {
            Runnable r = main.poll(5, TimeUnit.MILLISECONDS);
            if (r != null) r.run();
        }
        assertTrue(main.size() <= Backlog.MAX / READ);
    }
}
