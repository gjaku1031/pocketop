package io.github.gjaku1031.pocketop.gui;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 데스크탑이 끝나면 다시 띄우되, 1분 안에 3번 끝나면 그만 (#412 ② 기술 결정 3c) */
class DesktopRestartsTest {

    @Test
    void 일분_안에_세_번_끝나면_그만_띄운다() {
        DesktopRestarts r = new DesktopRestarts();
        assertTrue(r.ended(1_000));
        assertTrue(r.ended(20_000));
        assertFalse(r.ended(40_000));
    }

    @Test
    void 세_번째가_일분_뒤면_다시_띄운다() {
        DesktopRestarts r = new DesktopRestarts();
        assertTrue(r.ended(0));
        assertTrue(r.ended(30_000));
        assertTrue(r.ended(61_000));
        // 최근 셋 (30s·61s·70s) 이 1분 안: 그만
        assertFalse(r.ended(70_000));
    }

    @Test
    void 다시_세면_처음부터() {
        DesktopRestarts r = new DesktopRestarts();
        r.ended(0);
        r.ended(1);
        assertFalse(r.ended(2));
        r.reset();
        assertTrue(r.ended(3));
        assertTrue(r.ended(4));
    }
}
