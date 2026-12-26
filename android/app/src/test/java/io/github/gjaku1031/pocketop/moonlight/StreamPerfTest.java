package io.github.gjaku1031.pocketop.moonlight;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.limelight.binding.video.PocketopPerf;

import org.junit.jupiter.api.Test;

import java.util.Arrays;

/** 디코더의 1초 통계: 로그 줄의 꼴(디코더가 만들던 때와 같다)과 폰 사용량 패널의 수 */
class StreamPerfTest {
    private static PocketopPerf perf() {
        PocketopPerf p = new PocketopPerf();
        p.width = 2560;
        p.height = 1440;
        p.decoder = "c2.qti.hevc.decoder.low_latency";
        p.totalFps = 59.94f;
        p.receivedFps = 60f;
        p.renderedFps = 59.92f;
        p.lossPct = 0.2512f;
        p.rttMs = 4;
        p.rttVarianceMs = 1;
        p.hostMinMs = 2.1f;
        p.hostMaxMs = 5f;
        p.hostAvgMs = 2.84f;
        p.decodeMs = 2.1f;
        return p;
    }

    @Test void 로그_줄의_꼴은_디코더가_만들던_것과_같다() {
        assertEquals("2560x1440 59.9fps 디코더=c2.qti.hevc.decoder.low_latency 받음=60.0 그림=59.9 손실=0.25%"
                + " 망=3.12M/s rtt=4ms(편차 1) PC처리=2.1/5.0/2.8ms 디코드=2.10ms", new StreamPerf(perf(), 3_271_557).text());
    }

    @Test void 모르는_망_바이트와_PC_처리는_줄에서_뺀다() {
        PocketopPerf p = perf();
        p.hostMinMs = p.hostMaxMs = p.hostAvgMs = Float.NaN;
        assertEquals("2560x1440 59.9fps 디코더=c2.qti.hevc.decoder.low_latency 받음=60.0 그림=59.9 손실=0.25%"
                + " rtt=4ms(편차 1) 디코드=2.10ms", new StreamPerf(p, StreamPerf.UNKNOWN).text());
    }

    @Test void 패널의_수는_로그_줄에_적는_자리까지다() {
        assertEquals(new StreamUsage(59.9f, 0.25f, 4, 2.8f, 18.4f), new StreamPerf(perf(), 0).usage(18.4f));
        PocketopPerf p = perf();
        p.hostAvgMs = Float.NaN;
        assertTrue(Float.isNaN(new StreamPerf(p, 0).usage(18).hostMs()), "PC 가 알리지 않으면 모른다");
    }

    /** 디코더의 입력 스레드는 수만 받아 넘긴다: 받는 쪽이 글을 받으면 그 글을 그 스레드가 만든 것이다 (F-33) */
    @Test void 디코더는_통계를_글로_주지_않는다() {
        assertTrue(Arrays.stream(com.limelight.binding.video.PerfOverlayListener.class.getMethods())
                .noneMatch(m -> Arrays.asList(m.getParameterTypes()).contains(String.class)));
    }
}
