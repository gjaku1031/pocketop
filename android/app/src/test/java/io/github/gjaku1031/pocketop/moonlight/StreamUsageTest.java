package io.github.gjaku1031.pocketop.moonlight;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 폰 사용량 패널(#283)의 문라이트 수: 디코더의 1초 성능 줄 읽기와 어림 지연 */
class StreamUsageTest {
    /** MediaCodecDecoderRenderer 의 Pocketop 줄 (PocketopMoonlight 로그의 stats 줄 앞부분과 같다) */
    private static final String LINE = "2560x1440 59.9fps 디코더=c2.qti.hevc.decoder.low_latency 받음=60.0 그림=59.9 손실=0.25%"
            + " 망=3.12M/s rtt=4ms(편차 1) PC처리=2.1/5.0/2.8ms 디코드=2.10ms";

    @Test
    void 성능_줄에서_그린_장_손실_왕복_PC_처리를_읽는다() {
        StreamUsage.Perf p = StreamUsage.perf(LINE);
        assertEquals(59.9f, p.fps(), 0.001);
        assertEquals(0.25f, p.lossPct(), 0.001);
        assertEquals(4f, p.rttMs(), 0.001);
        assertEquals(2.8f, p.hostMs(), 0.001, "PC처리=최소/최대/평균 의 평균");
    }

    @Test
    void PC_처리를_알리지_않는_PC_나_빈_줄은_모르는_값이다() {
        StreamUsage.Perf p = StreamUsage.perf("1920x1080 60.0fps 디코더=x 받음=60.0 그림=60.0 손실=0.00% rtt=3ms(편차 0) 디코드=1.50ms");
        assertTrue(Float.isNaN(p.hostMs()));
        assertEquals(0f, p.lossPct(), 0.001);
        StreamUsage.Perf none = StreamUsage.perf("");
        assertTrue(Float.isNaN(none.fps()) && Float.isNaN(none.rttMs()));
    }

    @Test
    void 어림_지연은_PC_처리_더하기_왕복의_절반_더하기_폰_안() {
        assertEquals(2.8f + 2 + 18, new StreamUsage(60, 0, 4, 2.8f, 18).latencyMs(), 0.001);
        assertEquals(2 + 18, new StreamUsage(60, 0, 4, Float.NaN, 18).latencyMs(), 0.001, "PC 처리를 모르면 0 으로");
        assertTrue(Float.isNaN(new StreamUsage(60, 0, Float.NaN, 2.8f, 18).latencyMs()), "망을 모르면 모른다");
        assertTrue(Float.isNaN(new StreamUsage(60, 0, 4, 2.8f, Float.NaN).latencyMs()));
    }
}
