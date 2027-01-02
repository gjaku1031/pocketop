package io.github.gjaku1031.pocketop.vm;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class PhoneMemoryTest {
    @Test void 삼성의_줄까지_읽는다() {
        PhoneMemory m = PhoneMemory.parse("MemTotal:       11910144 kB\nMemFree:          300000 kB\nMemAvailable:    3772956 kB\nSwapFree:       11847680 kB\nGpuTotal:         231672 kB\nGpuFreePagePool:  2884588 kB\n");
        assertEquals(new PhoneMemory(3684, 11570, 226, 2816), m);
        assertEquals(1024, m.countedMb(), "많아도 1GB");
        assertEquals("3684 MB left on the phone, GPU 226 MB in use and 2816 MB freed but kept by its driver, 11570 MB of swap space free", m.english());
    }

    @Test void 없는_줄은_모른다() {
        PhoneMemory m = PhoneMemory.parse("MemAvailable:    2048000 kB\n");
        assertEquals(new PhoneMemory(2000, -1, -1, -1), m);
        assertEquals(0, m.countedMb());
        assertEquals("2000 MB left on the phone", m.english());
    }

    @Test void 작으면_반만_친다() { assertEquals(250, new PhoneMemory(0, 0, 0, 500).countedMb()); }
}
