package io.github.gjaku1031.pocketop.phoneoutput;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

public class PhoneOutputPointerTest {
    private static final PhoneOutputLayout BELOW = new PhoneOutputLayout(0, 0, 2560, 1440, 740, 1440, 1080, 498, true);

    @Test public void 꺼져_있으면_끼어들지_않는다() {
        PhoneOutputPointer p = new PhoneOutputPointer();
        assertNull(p.move(100, 100, 10, 10));
        p.layout(new PhoneOutputLayout(0, 0, 2560, 1440, 740, 1440, 1080, 498, false));
        assertFalse(p.active());
        assertNull(p.move(100, 100, 10, 10));
    }

    @Test public void 맞닿은_가장자리에서_넘어가고_돌아온다() {
        PhoneOutputPointer p = new PhoneOutputPointer();
        p.layout(BELOW);
        PhoneOutputPointer.Spot s = p.move(1000, 1430, 0, 20);
        assertTrue(s.phone);
        assertEquals(260f, s.x, 0);   // 1000 − 740
        assertEquals(10f, s.y, 0);
        assertTrue(p.onPhone());
        s = p.move(0, 0, 0, -20);     // 폰 위에서는 모니터 자리를 쓰지 않는다
        assertFalse(s.phone);
        assertEquals(1000f, s.x, 0);
        assertEquals(1430f, s.y, 0);
    }

    @Test public void 폰이_없는_쪽_가장자리에서는_멈추고_미끄러진다() {
        PhoneOutputPointer p = new PhoneOutputPointer();
        p.layout(BELOW);
        PhoneOutputPointer.Spot s = p.move(100, 1430, 30, 50);
        assertFalse(s.phone);
        assertEquals(130f, s.x, 0);
        assertEquals(1439f, s.y, 0);
    }

    @Test public void 폰_안에서_빈_곳으로는_못_나간다() {
        PhoneOutputPointer p = new PhoneOutputPointer();
        p.layout(BELOW);
        p.touch(5, 400);
        PhoneOutputPointer.Spot s = p.move(0, 0, -50, 200);
        assertTrue(s.phone);
        assertEquals(0f, s.x, 0);
        assertEquals(497f, s.y, 0);
    }

    @Test public void 폰_위에_있을_때_꺼지면_모니터로() {
        PhoneOutputPointer p = new PhoneOutputPointer();
        p.layout(BELOW);
        p.touch(10, 10);
        assertTrue(p.onPhone());
        p.layout(null);
        assertFalse(p.onPhone());
    }

    @Test public void 왼쪽에_세운_폰() {
        PhoneOutputPointer p = new PhoneOutputPointer();
        p.layout(new PhoneOutputLayout(498, 0, 2560, 1440, 0, 0, 498, 1080, true));
        PhoneOutputPointer.Spot s = p.move(2, 50, -10, 0);
        assertTrue(s.phone);
        assertEquals(490f, s.x, 0);
        assertEquals(50f, s.y, 0);
    }
}
