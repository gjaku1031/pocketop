package io.github.gjaku1031.pocketop.gui;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.phoneoutput.PhoneOutputLayout;
import io.github.gjaku1031.pocketop.phoneoutput.PhoneOutputPointer;

import org.junit.jupiter.api.Test;

class PointerMapTest {
    private static final ScreenFit FIT = new ScreenFit(1920, 1080, 1920, 1080);

    /** KWin 이 되돌려 읽는 데스크탑의 자리 */
    private static String at(int[] units, int w, int h) { return (int) (units[0] * (double) w / 65536) + "," + (int) (units[1] * (double) h / 65536); }

    @Test void 화면이_하나면_그_화면이_전부다() {
        for (PhoneOutputLayout l : new PhoneOutputLayout[] {null, PhoneOutputLayout.parse("0 0 1920 1080 0 0 1 1 0")}) {
            PointerMap m = new PointerMap(FIT, l, 810, 374);
            assertArrayEquals(new int[] {FIT.x(700), FIT.y(300)}, m.monitor(700, 300));
            assertNull(m.phone(1, 1));
        }
    }

    @Test void 둘이면_모든_픽셀이_놓인_자리에_간다() {
        PointerMap m = new PointerMap(FIT, PhoneOutputLayout.parse("0 0 1920 1080 555 1080 810 374 1"), 810, 374);
        for (int x = 0; x < 1920; x++) assertEquals(x + ",5", at(m.monitor(x, 5), 1920, 1454));
        for (int y = 0; y < 1080; y++) assertEquals("5," + y, at(m.monitor(5, y), 1920, 1454));
        for (int x = 0; x < 810; x++) assertEquals(555 + x + ",1083", at(m.phone(x, 3), 1920, 1454));
        for (int y = 0; y < 374; y++) assertEquals("555," + (1080 + y), at(m.phone(-4, y), 1920, 1454));
    }

    @Test void 폰을_왼쪽에_두고_모니터를_두_배로_보아도_맞는다() {
        // 모니터의 배율이 200% 라 논리 크기가 반이다
        PointerMap m = new PointerMap(FIT, PhoneOutputLayout.parse("374 0 960 540 0 100 374 810 1"), 374, 810);
        assertEquals("374,0", at(m.monitor(1, 1), 1334, 910));
        assertEquals("1333,539", at(m.monitor(1919, 1079), 1334, 910));
        assertEquals("373,909", at(m.phone(999, 999), 1334, 910));
    }

    @Test void 마우스를_아래로_밀면_배율이_있는_폰으로_넘어가_거기서_움직인다() {
        PhoneOutputLayout l = PhoneOutputLayout.parse("0 0 2560 1440 760 1440 1040 480 1");   // 폰은 2340x1080, 225%
        PhoneOutputPointer mouse = new PhoneOutputPointer();
        mouse.pixels(2560, 1440, 2340, 1080);
        mouse.layout(l);
        PointerMap m = new PointerMap(new ScreenFit(2560, 1440, 2560, 1440), l, 2340, 1080);
        PhoneOutputPointer.Spot s = mouse.move(1280, 1430, 0, 110);
        assertTrue(s.phone);
        assertEquals("1280,1540", at(m.phone((int) s.x, (int) s.y), 2560, 1920));
        s = mouse.move(1280, 1430, 90, 0);   // 모니터의 90 픽셀만큼
        assertEquals("1370,1540", at(m.phone((int) s.x, (int) s.y), 2560, 1920));
        assertFalse(mouse.move(1280, 1430, 0, -200).phone);
    }
}
