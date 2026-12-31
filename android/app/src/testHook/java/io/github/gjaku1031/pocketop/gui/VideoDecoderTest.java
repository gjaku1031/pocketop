package io.github.gjaku1031.pocketop.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** 영상 해독 데몬 지키기 (ADR-0085): 살아 있던 것은 곧바로 되살리고, 뜨자마자 죽기를 거듭하면 벌리고 알리며, 데스크톱이 끝나면 남기지 않는다 */
class VideoDecoderTest {
    private final BlockingQueue<Process> started = new LinkedBlockingQueue<>();
    private final List<Process> all = new java.util.concurrent.CopyOnWriteArrayList<>();
    private final BlockingQueue<Optional<Integer>> told = new LinkedBlockingQueue<>();
    private final AtomicInteger kills = new AtomicInteger();
    /** 데몬 노릇을 하는 명령. null 이면 띄우지 못한다 */
    private volatile List<String> daemon = List.of("sleep", "60");

    private VideoDecoder decoder(long steadyMs) {
        return new VideoDecoder(new VideoDecoder.Port() {
            @Override public Process start() throws IOException {
                if (daemon == null) throw new IOException("막힘");
                Process p = new TermBlocked(new ProcessBuilder(daemon).start());
                all.add(p);
                started.add(p);
                return p;
            }
            @Override public void kill() {
                kills.incrementAndGet();
                for (Process p : all) ((TermBlocked) p).real.destroyForcibly();
            }
            @Override public void failing(Integer code) { told.add(Optional.ofNullable(code)); }
        }, steadyMs);
    }

    /** 앱이 띄운 프로세스는 SIGTERM 이 막혀 있고 안드로이드의 destroy·destroyForcibly 는 둘 다 SIGTERM 이다 (F-61): 불러도 죽지 않는다 */
    private static final class TermBlocked extends Process {
        final Process real;
        TermBlocked(Process real) { this.real = real; }
        @Override public void destroy() { }
        @Override public Process destroyForcibly() { return this; }
        @Override public java.io.OutputStream getOutputStream() { return real.getOutputStream(); }
        @Override public java.io.InputStream getInputStream() { return real.getInputStream(); }
        @Override public java.io.InputStream getErrorStream() { return real.getErrorStream(); }
        @Override public int waitFor() throws InterruptedException { return real.waitFor(); }
        @Override public int exitValue() { return real.exitValue(); }
        @Override public boolean isAlive() { return real.isAlive(); }
    }

    private static void end(VideoDecoder d, Thread t) throws InterruptedException {
        d.stop();
        t.join(5000);
        assertFalse(t.isAlive());
    }

    @Test void 살아_있던_데몬이_죽으면_곧_다시_띄우고_끝내면_남기지_않는다() throws Exception {
        VideoDecoder d = decoder(10);
        Thread t = new Thread(d);
        t.start();
        Process p = null;
        for (int i = 0; i < VideoDecoder.MANY + 2; i++) {
            p = started.poll(5, TimeUnit.SECONDS);
            Thread.sleep(100);   // 제대로 뜬 것으로 보일 만큼
            if (i < VideoDecoder.MANY + 1) ((TermBlocked) p).real.destroyForcibly();
        }
        assertTrue(p.isAlive(), "거듭 죽어도 살아 있던 것은 늘 곧바로 되살린다");
        end(d, t);
        assertTrue(p.waitFor(5, TimeUnit.SECONDS));
        assertEquals(0, started.size());
        assertEquals(1, kills.get());
        assertNull(told.poll());
    }

    @Test void 뜨자마자_죽기를_거듭하면_그만_되풀이하고_끝_코드를_알린다() throws Exception {
        daemon = List.of("sh", "-c", "exit 7");
        VideoDecoder d = decoder(VideoDecoder.STEADY_MS);
        Thread t = new Thread(d);
        t.start();
        assertEquals(Optional.of(7), told.poll(10, TimeUnit.SECONDS));
        Thread.sleep(3 * VideoDecoder.AGAIN_MS);
        assertEquals(VideoDecoder.MANY, started.size(), "쉬는 동안 띄우지 않는다");
        end(d, t);   // 쉬는 중에도 바로 끝난다
    }

    @Test void 띄우지도_못하면_뜨자마자_죽은_것으로_센다() throws Exception {
        daemon = null;
        VideoDecoder d = decoder(VideoDecoder.STEADY_MS);
        Thread t = new Thread(d);
        t.start();
        assertEquals(Optional.of(-1), told.poll(10, TimeUnit.SECONDS));
        end(d, t);
    }

    @Test void 띄우기_전에_끝내면_띄우지_않는다() {
        VideoDecoder d = decoder(10);
        d.stop();
        d.run();
        assertEquals(0, started.size());
    }

    @Test void 간격은_두_배씩_벌어지다_한도에서_멈추고_한동안_살면_처음으로_돌아간다() {
        VideoDecoder d = decoder(10);
        assertTrue(VideoDecoder.AGAIN_MS < 1500, "새 해독기를 만드는 드라이버는 1.5초만 기다린다");
        for (int i = 1; i < VideoDecoder.MANY; i++) assertEquals(VideoDecoder.AGAIN_MS, d.rest(false));
        for (long want : new long[]{60_000, 120_000, 240_000, 480_000, 960_000}) assertEquals(want, d.rest(false));
        for (int i = 0; i < 100; i++) assertEquals(VideoDecoder.REST_MAX_MS, d.rest(false));
        assertEquals(VideoDecoder.AGAIN_MS, d.rest(true));
        assertEquals(VideoDecoder.AGAIN_MS, d.rest(false));
    }
}
