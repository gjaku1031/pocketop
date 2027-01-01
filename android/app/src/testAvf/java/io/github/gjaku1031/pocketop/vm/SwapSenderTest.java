package io.github.gjaku1031.pocketop.vm;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class SwapSenderTest {
    private final SwapSender s = new SwapSender();

    @Test void 남은_메모리가_적으면_서두른다() {
        assertEquals(SwapPlan.SEND_MS, s.afterMs(0, 0, SwapPlan.HURRY_MB, 9000, 0));
        assertEquals(SwapPlan.SEND_HURRY_MS, s.afterMs(0, 0, SwapPlan.HURRY_MB - 1, 9000, 1000));
        assertEquals(SwapPlan.SEND_MS, s.afterMs(0, 0, 6000, -1, 2000), "zram 을 못 읽는 폰에서도 보낸다");
    }

    @Test void 폰의_zram_이_차_가면_보내지_않는다() {
        assertEquals(SwapSender.OFF, s.afterMs(0, 0, 2500, SwapPlan.ZRAM_LEFT_MB - 1, 0));
        assertEquals(SwapPlan.SEND_HURRY_MS, s.afterMs(0, 0, 2500, SwapPlan.ZRAM_LEFT_MB, 1000));
    }

    @Test void 보내도_남은_메모리가_늘지_않으면_쉬었다_다시_한다() {
        s.afterMs(1000, 0, 5000, 9000, 0);
        assertEquals(SwapPlan.SEND_MS, s.afterMs(1000, 300, 5010, 9000, 1000), "한 번은 다른 앱 탓일 수 있다");
        assertEquals(SwapSender.OFF, s.afterMs(1000, 600, 5020, 9000, 2000));
        assertEquals(SwapSender.OFF, s.afterMs(1000, 600, 5020, 9000, 31_999));
        assertEquals(SwapPlan.SEND_MS, s.afterMs(1000, 600, 5020, 9000, 32_000));
    }

    @Test void 남은_메모리가_적으면_쉬는_것도_짧다() {
        s.afterMs(1000, 0, 4000, 9000, 0);
        s.afterMs(1000, 300, 3500, 9000, 1000);
        assertEquals(SwapSender.OFF, s.afterMs(1000, 600, 3100, 9000, 2000), "다른 앱이 먹어도 헛일로 보인다");
        assertEquals(SwapSender.OFF, s.afterMs(1000, 600, 2900, 9000, 4999));
        assertEquals(SwapPlan.SEND_HURRY_MS, s.afterMs(1000, 600, 2900, 9000, 5000), "쉬는 사이에 급해져도 곧 다시 한다");
    }

    @Test void 그_사이_새로_담은_만큼은_줄어도_된다() {
        s.afterMs(1000, 0, 5000, 9000, 0);
        // 600MB 를 더 담고 300MB 를 보내 200MB 를 얻었다
        for (int i = 1; i <= 4; i++) assertEquals(SwapPlan.SEND_MS, s.afterMs(1000 + 600 * i, 300 * i, 5000 - 400 * i, 9000, 1000 * i), "" + i);
    }

    @Test void 우분투가_되찾아_줄면_거기서부터_다시_센다() {
        s.afterMs(1000, 900, 5000, 9000, 0);
        s.afterMs(500, 400, 5000, 9000, 1000);
        s.afterMs(800, 700, 4900, 9000, 2000);
        assertEquals(SwapPlan.SEND_MS, s.afterMs(1100, 1000, 4850, 9000, 3000));
    }
}
