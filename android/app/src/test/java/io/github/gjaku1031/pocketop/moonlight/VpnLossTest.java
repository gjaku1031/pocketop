package io.github.gjaku1031.pocketop.moonlight;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** VPN 을 지나는 스트림이 나빠졌을 때만 한 번 알린다 (#64) */
class VpnLossTest {
    private static final long MINUTE = 60_000;
    private final VpnLoss.Watch watch = new VpnLoss.Watch();

    @Test
    void 십오_분에_세_번_잃으면_한_번만_알린다() {
        assertFalse(watch.see(MINUTE, 1, false));
        assertFalse(watch.see(6 * MINUTE, 2, false));
        assertTrue(watch.see(16 * MINUTE, 3, false));
        assertFalse(watch.see(17 * MINUTE, 9, false), "스트림 한 번에 한 번");
    }

    @Test
    void 드문_손실은_알리지_않는다() {
        // 시간당 0.6번이 평소다. 30분에 한 번씩 이어져도 쌓아 두고 알리지 않는다
        for (int i = 1; i <= 20; i++) assertFalse(watch.see(i * 30 * MINUTE, i, false), i + "번째");
    }

    @Test
    void 손실이_늘지_않은_10초는_세지_않는다() {
        for (int i = 1; i <= 90; i++) assertFalse(watch.see(i * 10_000L, 2, false));
    }

    @Test
    void 한꺼번에_여러_번_잃어도_알린다() {
        assertTrue(watch.see(MINUTE, 5, false));
    }

    @Test
    void 와이파이_쉼과_겹친_손실은_VPN_탓으로_보지_않는다() {
        assertFalse(watch.see(MINUTE, 5, true));
        assertFalse(watch.see(2 * MINUTE, 6, false), "쉼에서 잃은 다섯 번은 이미 지난 것");
    }
}
