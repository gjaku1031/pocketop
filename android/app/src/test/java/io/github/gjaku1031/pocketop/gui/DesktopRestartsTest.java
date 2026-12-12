package io.github.gjaku1031.pocketop.gui;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 데스크탑이 끝나면 한 번 다시 띄우고, 잇달아 끝나면 그만 (#114) */
class DesktopRestartsTest {
    private static final long MIN = 60_000;

    @Test
    void 잇달아_끝나면_그만_띄운다() {
        DesktopRestarts r = new DesktopRestarts();
        assertTrue(r.ended(1_000));
        assertFalse(r.ended(20_000));
    }

    @Test
    void 뜬_뒤_4분_반마다_죽어도_잇달아_죽은_것이다() {
        DesktopRestarts r = new DesktopRestarts();
        assertTrue(r.ended(0));
        assertFalse(r.ended(MIN * 9 / 2));
    }

    @Test
    void 오래_쓰다_끝난_것은_다시_띄운다() {
        DesktopRestarts r = new DesktopRestarts();
        assertTrue(r.ended(0));
        assertTrue(r.ended(11 * MIN));
        assertTrue(r.ended(22 * MIN));
        assertFalse(r.ended(23 * MIN));
    }

    @Test
    void 다시_세면_처음부터() {
        DesktopRestarts r = new DesktopRestarts();
        r.ended(0);
        assertFalse(r.ended(1));
        r.reset();
        assertTrue(r.ended(2));
    }
}
