package io.github.gjaku1031.pocketop.pacesetter;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** 박자 길이 재기 (#217): Choreographer 의 박자 소식에서 모니터의 실제 주사율을 읽는다 */
class BeatMeterTest {
    /** QHD 60 모니터의 실제 vsync (59.9506Hz) */
    private static final long TICK = 16_680_400L;
    private final BeatMeter meter = new BeatMeter();

    @Test
    void 소식을_0_5초_보기_전에는_답하지_않는다() {
        for (int k = 0; k < BeatMeter.MIN_BEATS - 1; k++) meter.beat(TICK);
        assertEquals(0, meter.periodNs());

        meter.beat(TICK);
        assertEquals(TICK, meter.periodNs());
    }

    @Test
    void 조금씩_오가는_소식에서는_가운데값을_쓴다() {
        // 소식의 길이가 ±0.3µs 오가고 한 번은 3µs 튄다
        for (int k = 0; k < 200; k++) meter.beat(TICK + (k == 100 ? 3_000 : (k % 3 - 1) * 300));

        assertEquals(TICK, meter.periodNs());
    }

    @Test
    void 박자_길이가_바뀌면_처음부터_다시_잰다() {
        for (int k = 0; k < 100; k++) meter.beat(TICK);
        // 기준 화면이 폰으로 돌아갔다 (16.646ms): 모니터의 값을 답으로 두지 않는다
        long phone = 16_646_000L;
        meter.beat(phone);
        assertEquals(0, meter.periodNs());

        for (int k = 1; k < BeatMeter.MIN_BEATS; k++) meter.beat(phone);
        assertEquals(phone, meter.periodNs());
    }

    @Test
    void 잊으면_다시_잴_때까지_모른다() {
        for (int k = 0; k < 100; k++) meter.beat(TICK);
        meter.reset();

        assertEquals(0, meter.periodNs());
        for (int k = 0; k < 10; k++) meter.beat(TICK);
        assertEquals(0, meter.periodNs());
    }

    @Test
    void 길이를_모르는_소식은_쓰지_않는다() {
        for (int k = 0; k < 100; k++) meter.beat(0);

        assertEquals(0, meter.periodNs());
    }
}
