package com.limelight.binding.video;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 디코더의 입력 스레드가 통계 창의 수를 옮겨 담는 것 (글은 만들지 않는다). 패키지가 상류의 것인 까닭: {@link VideoStats} 가 패키지 안에서만 보인다 */
class PocketopPerfTest {
    @Test void 창의_수를_그대로_옮긴다() {
        VideoStats s = new VideoStats();
        s.totalFrames = 400;
        s.framesLost = 1;
        s.totalFramesReceived = 200;
        s.decoderTimeMs = 420;
        s.minHostProcessingLatency = 21;
        s.maxHostProcessingLatency = 50;
        s.totalHostProcessingLatency = 5600;
        s.framesWithHostProcessingLatency = 200;
        VideoStatsFps fps = new VideoStatsFps();
        fps.totalFps = 60;
        fps.receivedFps = 59.8f;
        fps.renderedFps = 59.7f;

        PocketopPerf p = PocketopPerf.of(2560, 1440, "c2.hevc", s, fps, 4L << 32 | 1);

        assertEquals("2560x1440 c2.hevc", p.width + "x" + p.height + " " + p.decoder);
        assertEquals(60f, p.totalFps);
        assertEquals(59.8f, p.receivedFps);
        assertEquals(59.7f, p.renderedFps);
        assertEquals(0.25f, p.lossPct, 0.0001);
        assertEquals(4, p.rttMs);
        assertEquals(1, p.rttVarianceMs);
        assertEquals(2.1f, p.hostMinMs, 0.0001);
        assertEquals(5f, p.hostMaxMs, 0.0001);
        assertEquals(2.8f, p.hostAvgMs, 0.0001);
        assertEquals(2.1f, p.decodeMs, 0.0001);
    }

    @Test void 프레임이_없으면_손실은_0_이고_PC_가_알리지_않은_처리_시간은_모른다() {
        PocketopPerf p = PocketopPerf.of(1920, 1080, "x", new VideoStats(), new VideoStatsFps(), 0);
        assertEquals(0f, p.lossPct);
        assertTrue(Float.isNaN(p.hostMinMs) && Float.isNaN(p.hostMaxMs) && Float.isNaN(p.hostAvgMs));
    }
}
