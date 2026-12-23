package io.github.gjaku1031.pocketop.phoneoutput;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

public class PhoneOutputSizeTest {
    @Test public void 가로로_눕힌_폰은_모니터_높이의_비율로() {
        // 1440p 모니터, 3120x1440 폰을 눕힘, 75%: 긴 변 1080, 짧은 변은 폰 비율 (1080 × 1440 ÷ 3120 = 498.46 → 498)
        assertArrayEquals(new int[] {1080, 498}, PhoneOutputSize.of(2560, 1440, 3120, 1440, 75));
    }

    @Test public void 세운_폰은_세로가_길다() {
        assertArrayEquals(new int[] {498, 1080}, PhoneOutputSize.of(2560, 1440, 1440, 3120, 75));
    }

    @Test public void 폰의_진짜_픽셀보다_크게는_안_만든다() {
        // 4K 모니터의 125% 는 2700 이지만 폰의 긴 변이 2340 이다
        assertArrayEquals(new int[] {2340, 1080}, PhoneOutputSize.of(3840, 2160, 2340, 1080, 125));
    }

    @Test public void 세운_모니터는_짧은_변이_기준() {
        assertArrayEquals(new int[] {1080, 498}, PhoneOutputSize.of(1440, 2560, 3120, 1440, 75));
    }

    @Test public void 너무_작으면_바닥값() {
        assertArrayEquals(new int[] {320, 160}, PhoneOutputSize.of(640, 480, 2000, 1000, 50));
    }

    @Test public void 값이_모자라면_null() {
        assertNull(PhoneOutputSize.of(0, 1440, 3120, 1440, 75));
        assertNull(PhoneOutputSize.of(2560, 1440, 0, 0, 75));
    }
}
