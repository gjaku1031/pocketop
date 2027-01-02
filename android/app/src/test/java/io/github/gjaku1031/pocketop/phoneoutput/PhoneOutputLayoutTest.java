package io.github.gjaku1031.pocketop.phoneoutput;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

public class PhoneOutputLayoutTest {
    @Test public void 게스트가_적은_줄을_읽는다() {
        PhoneOutputLayout l = PhoneOutputLayout.parse("0 0 2560 1440 740 1440 1080 498 1\n");
        assertEquals("0 0 2560 1440 740 1440 1080 498 1", l.line());
        assertEquals(new PhoneOutputLayout(0, 0, 2560, 1440, 740, 1440, 1080, 498, true), l);
        assertTrue(l.inMonitor(2559, 1439));
        assertFalse(l.inMonitor(2560, 0));
        assertTrue(l.inPhone(740, 1440));
        assertFalse(l.inPhone(739, 1440));
    }

    @Test public void 음수_좌표와_꺼진_출력() {
        PhoneOutputLayout l = PhoneOutputLayout.parse("498 0 2560 1440 0 -20 498 1080 0");
        assertFalse(l.enabled);
        assertEquals(-20, l.phoneY);
    }

    @Test public void 이상한_줄은_null() {
        assertNull(PhoneOutputLayout.parse(null));
        assertNull(PhoneOutputLayout.parse(""));
        assertNull(PhoneOutputLayout.parse("0 0 2560 1440 740 1440 1080 498"));
        assertNull(PhoneOutputLayout.parse("0 0 2560 1440 740 1440 1080 x 1"));
        assertNull(PhoneOutputLayout.parse("0 0 0 1440 740 1440 1080 498 1"));
    }
}
