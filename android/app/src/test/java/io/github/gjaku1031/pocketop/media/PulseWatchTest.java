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

    /** 시험이 한 줄씩 말하게 하는 감시 */
    private static final class Live extends Process {
        private final java.io.PipedOutputStream to = new java.io.PipedOutputStream();
        private final InputStream out;

        Live() throws IOException { out = new java.io.PipedInputStream(to); }

        void say(String line) throws IOException {
            to.write((line + "\n").getBytes(StandardCharsets.UTF_8));
            to.flush();
        }

        @Override public OutputStream getOutputStream() { return new ByteArrayOutputStream(); }
        @Override public InputStream getInputStream() { return out; }
        @Override public InputStream getErrorStream() { return InputStream.nullInputStream(); }
        @Override public int waitFor() { return 0; }
        @Override public int exitValue() { return 0; }
        @Override public void destroy() {
            try { to.close(); } catch (IOException ignored) { }
        }
    }

    private static final String NOBODY = "1\tpocketop_mic\tx\n--\n", USED = NOBODY + "Source Output #5\n\tSource: 1\n",
            UNLINKED = NOBODY + "Source Output #5\n\tSource: 4294967295\n";
    private final BlockingQueue<Integer> counts = new LinkedBlockingQueue<>();
    /** 우분투가 지금 답할 녹음 목록 */
    private volatile String now = NOBODY;

    private PulseWatch watch(Live live) throws IOException {
        PulseWatch w = new PulseWatch(bash -> bash.equals(PulseWatch.SUBSCRIBE) ? live : new FakeProcess(now, false), u -> counts.add(u.count), s -> { }, 10_000);
        w.start();
        live.say(PulseWatch.SYNC);
        return w;
    }

    /** 이 수를 셀 때까지. 그 앞에 다른 수가 나와도 된다 */
    private void until(int n) throws InterruptedException {
        for (Integer c; (c = next(counts)) == null || c != n; ) assertNotNull(c, n + " 을 세지 않았다");
    }

    @Test void 소리_서버가_죽으면_쓰는_이가_없는_것으로_알린다() throws Exception {
        now = USED;
        Live live = new Live();
        PulseWatch w = watch(live);
        try {
            until(1);
            now = "Connection failure: Connection refused\n--\n";
            live.say(PulseWatch.GONE);
            until(0);
            now = USED;
            live.say(PulseWatch.SYNC);
            until(1);
        } finally {
            w.stop();
        }
        until(0);
    }

    @Test void 끊기기_전에_세던_답은_버린다() throws Exception {
        Live live = new Live();
        CountDownLatch counting = new CountDownLatch(1), release = new CountDownLatch(1);
        PulseWatch w = new PulseWatch(bash -> {
            if (bash.equals(PulseWatch.SUBSCRIBE)) return live;
            counting.countDown();
            try { release.await(); } catch (InterruptedException e) { throw new IOException(e); }
            return new FakeProcess(USED, false);
        }, u -> counts.add(u.count), s -> { }, 10_000);
        w.start();
        try {
            live.say(PulseWatch.SYNC);
            counting.await();
            live.say(PulseWatch.GONE);
            assertEquals(0, next(counts));
            release.countDown();
            assertNull(counts.poll(300, TimeUnit.MILLISECONDS));
        } finally {
            release.countDown();
            w.stop();
        }
    }

    @Test void 아직_소스에_이어지지_않은_녹음은_이어질_때까지_다시_센다() throws Exception {
        now = UNLINKED;
        Live live = new Live();
        PulseWatch w = watch(live);
        try {
            until(0);
            now = USED;   // 더 오는 사건은 없다
            until(1);
        } finally {
            w.stop();
        }
    }

    @Test void 붙는_사이에_생긴_녹음과_뒤늦게_옮겨_온_녹음을_센다() throws Exception {
        Live live = new Live();
        PulseWatch w = watch(live);
        try {
            assertEquals(0, next(counts));
            now = USED;   // 붙었다고 찍은 뒤, 듣기 시작하기 전에 생겨 사건이 오지 않았다
            assertEquals(1, next(counts));
            now = NOBODY;
            live.say("Event 'change' on source-output #5");
            assertNull(counts.poll(1500, TimeUnit.MILLISECONDS), "녹음 중에는 바뀔 때마다 세지 않는다");
            live.say("Event 'remove' on source-output #5");
            assertEquals(0, next(counts));
            now = USED;
            live.say("Event 'change' on source-output #6");
            assertEquals(1, next(counts), "다른 소스에서 옮겨 왔다");
        } finally {
            w.stop();
        }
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
