package io.github.gjaku1031.pocketop.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** 영상 해독 데몬 지키기 (ADR-0085): 드라이버가 기다리는 동안 되살리고, 거듭 죽으면 쉬고, 데스크톱이 끝나면 남기지 않는다 */
class VideoDecoderTest {
    private final BlockingQueue<Process> started = new LinkedBlockingQueue<>();
    private final VideoDecoder d = new VideoDecoder(new VideoDecoder.Port() {
        @Override public Process start() throws IOException {
            Process p = new ProcessBuilder("sleep", "60").start();
            started.add(p);
            return p;
        }
        @Override public long now() { return 0; }
    });

    @Test void 죽으면_곧_다시_띄우고_끝내면_남기지_않는다() throws Exception {
        Thread t = new Thread(d);
        t.start();
        Process first = started.poll(5, TimeUnit.SECONDS);
        first.destroyForcibly();
        Process second = started.poll(5, TimeUnit.SECONDS);
        assertTrue(second.isAlive());
        d.stop();
        t.join(5000);
        assertFalse(t.isAlive());
        assertTrue(second.waitFor(5, TimeUnit.SECONDS));
        assertEquals(0, started.size());
    }

    @Test void 띄우기_전에_끝내면_띄우지_않는다() {
        d.stop();
        d.run();
        assertEquals(0, started.size());
    }

    @Test void 거듭_죽으면_쉬고_드문드문_죽으면_쉬지_않는다() {
        for (int i = 1; i < VideoDecoder.MANY; i++) assertEquals(VideoDecoder.AGAIN_MS, d.rest(i * 1000));
        assertEquals(VideoDecoder.REST_MS, d.rest(6000));
        assertTrue(VideoDecoder.REST_MS < 30_000 / 2, "드라이버는 새 데몬을 30초까지만 기다린다");
        assertEquals(VideoDecoder.AGAIN_MS, d.rest(70_000), "쉰 뒤에는 처음부터 센다");
        for (int i = 1; i < 20; i++) assertEquals(VideoDecoder.AGAIN_MS, d.rest(70_000 + i * VideoDecoder.WINDOW_MS));
    }
}
