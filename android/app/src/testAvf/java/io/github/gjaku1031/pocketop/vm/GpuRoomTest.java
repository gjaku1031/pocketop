package io.github.gjaku1031.pocketop.vm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class GpuRoomTest {
    private static final long MB = 1 << 20;

    @Test void 남은_메모리가_선에_닿으면_더_쓰지_않는다() {
        assertEquals(0, GpuRoom.spareBytes(GpuRoom.STOP_MB * MB));
        assertEquals(0, GpuRoom.spareBytes(0));
        assertEquals(150 * MB, GpuRoom.spareBytes((GpuRoom.STOP_MB + 300) * MB), "스왑과 프로그램들이 나머지를 쓴다");
    }

    @Test void 그림이_다_써도_가상_머신을_끄는_선은_남는다() {
        long available = 5000 * MB;
        assertTrue(available - GpuRoom.spareBytes(available) > VmEngine.LOW_MB * MB);
    }

    /**
     * S26 에서 그림이 많은 쪽 하나로 5초에 2~3GB 가 줄어 꺼진 일의 셈이다. 남은 3446MB 에서 GPU 메모리 2500MB, 공유 창 531MB, 스왑 1000MB 를 한꺼번에 바라고, 폰은 아무
     * 앱도 정리하지 못한다.
     *
     * @param stop     프로그램이 바로 잡는 것을 막는 선 (MB)
     * @param gpu      GPU 메모리를 잡는 빠르기 (초마다 MB)
     * @param swapRate 스왑에 맡기는 빠르기
     * @return 가장 적을 때 남은 메모리 (MB)
     */
    private static double least(int stop, double gpu, double swapRate) {
        final double step = 0.01;
        double left = 3446, least = left, own = 0, window = 0, held = 0;
        double[] raw = new double[1200];
        int allow = 0;
        for (int i = 0; i < raw.length; i++) {
            if (i % 25 == 0) allow = SwapPlan.allowMb(6784, (int) held, 0, (long) left, 2048, Integer.MAX_VALUE);   // 모자랄 때는 0.25초마다
            double o = Math.min(gpu * step, 2500 - own);
            if (left - o < stop) o = 0;
            double w = Math.min(265 * step, 531 - window);
            raw[i] = Math.max(0, Math.min(swapRate * step, Math.min(1000, allow) - held));
            own += o;
            window += w;
            held += raw[i];
            left -= o + w + raw[i];
            if (i >= 10) left += raw[i - 10] * (1 - 1 / 2.9);   // 0.1초 지난 것은 폰이 압축한다
            least = Math.min(least, left);
        }
        return least;
    }

    @Test void 그림이_많은_쪽이_초마다_수백_MB_를_바라도_끄는_선에_닿지_않는다() {
        assertTrue(least(0, 600, 400) < VmEngine.LOW_MB, "막지 않으면 꺼진다");
        assertTrue(least(GpuRoom.OWN_STOP_MB, 600, 400) > VmEngine.LOW_MB);
        assertTrue(least(GpuRoom.OWN_STOP_MB, 1500, 1000) > VmEngine.LOW_MB, "두 배 넘게 빨라도");
    }

    @Test void 렌더러에_주는_차례() {
        org.junit.jupiter.api.Assertions.assertArrayEquals(new long[] {1024 * MB, 2304 * MB, 1664 * MB, 1024 * MB}, GpuRoom.limits());
    }
}
