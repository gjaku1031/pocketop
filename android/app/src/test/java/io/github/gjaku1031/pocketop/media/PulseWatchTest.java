package io.github.gjaku1031.pocketop.media;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** 게스트 pulse 감시: 감시 프로세스가 죽어도 이어지는지. 게스트 자리는 가짜 프로세스다 */
class PulseWatchTest {
    /** 출력을 다 내고 끝나는 프로세스. hold 면 죽일 때까지 산다 */
    private static final class FakeProcess extends Process {
        private final CountDownLatch dead = new CountDownLatch(1);
        private final InputStream out;

        FakeProcess(String text, boolean hold) {
            InputStream said = new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
            out = new InputStream() {
                @Override public int read() throws IOException {
                    int b = said.read();
                    if (b < 0 && hold) awaitDeath();
                    return b;
                }
                @Override public int read(byte[] to, int at, int n) throws IOException {
                    int got = said.read(to, at, n);
                    if (got < 0 && hold) awaitDeath();
                    return got;
                }
            };
        }
        private void awaitDeath() throws IOException {
            try { dead.await(); } catch (InterruptedException e) { throw new IOException(e); }
        }
        @Override public OutputStream getOutputStream() { return new ByteArrayOutputStream(); }
        @Override public InputStream getInputStream() { return out; }
        @Override public InputStream getErrorStream() { return InputStream.nullInputStream(); }
        @Override public int waitFor() { return 0; }
        @Override public int exitValue() { return 0; }
        @Override public void destroy() { dead.countDown(); }
    }

    private final BlockingQueue<String> started = new LinkedBlockingQueue<>();
    private final BlockingQueue<Boolean> sinks = new LinkedBlockingQueue<>();

    private static <T> T next(BlockingQueue<T> q) throws InterruptedException { return q.poll(10, TimeUnit.SECONDS); }

    @Test void 감시_프로세스가_죽거나_못_떠도_다시_띄워_이어_본다() throws Exception {
        int[] n = {0};
        PulseWatch w = new PulseWatch(bash -> {
            if (!bash.equals(PulseWatch.SUBSCRIBE)) return new FakeProcess("", false);   // 다시 세기
            started.add("감시 " + ++n[0]);
            if (n[0] == 2) throw new IOException("띄우지 못함");
            return new FakeProcess(PulseWatch.SYNC + "\n", n[0] == 3);   // 첫 것은 바로 죽고, 셋째는 산다
        }, u -> { }, sinks::add, 1);
        w.start();
        try {
            assertEquals("감시 1", next(started));
            assertNotNull(next(sinks), "첫 감시의 붙음");
            assertEquals("감시 2", next(started));
            assertEquals("감시 3", next(started));
            assertEquals(true, next(sinks), "다시 붙으면 음량도 다시 읽는다");
        } finally {
            w.stop();
        }
        assertNull(started.poll(200, TimeUnit.MILLISECONDS), "멈춘 뒤에는 다시 띄우지 않는다");
    }
}
