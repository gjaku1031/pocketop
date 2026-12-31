package io.github.gjaku1031.pocketop.vm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 비운 메모리를 나누는 셈: 칩의 한도를 넘지 않고, 켤 때의 확인에 걸리지 않는다 */
class RoomTest {
    @Test void 모드가_아니면_늘_정해진_크기() { assertEquals(2048, Room.of(5120, 9000, false).vmMb()); }

    @Test void 비운_만큼_늘리되_한도까지() {
        assertEquals(new Room(5120, 9000 - 2048 - 512 - 5120), Room.of(5120, 9000, true));
        assertEquals(3840, Room.of(5120, 6500, true).vmMb());
        assertEquals(new Room(2048, 8700 - 2048 - 512 - 2048), Room.of(2048, 8700, true), "한도가 작은 칩은 나머지가 크다");
    }

    @Test void 모자라도_정해진_크기_아래로_줄이지_않는다() { assertEquals(new Room(2048, 0), Room.of(5120, 3000, true)); }

    @Test void 늘린_크기는_켤_때의_확인을_지난다() {
        for (long available = 4608; available < 12_000; available += 37) {
            Room r = Room.of(5120, available, true);
            assertTrue(available - Room.MARGIN_MB >= r.vmMb() + VmEngine.SPARE_MB, "" + available);
            assertTrue(r.vmMb() <= 5120 && r.vmMb() % 256 == 0);
        }
    }
}
