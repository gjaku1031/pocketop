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
}
