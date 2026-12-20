package io.github.gjaku1031.pocketop.screen.terminal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import io.github.gjaku1031.pocketop.input.KeyRoute;

/** 폰 터미널: 폰 키보드 글자를 키로 바꿀지, 글자 크기 (#101) */
class PhoneTerminalTest {
    @Test
    void 영문_숫자_기호_줄바꿈은_키로() {
        assertTrue(PhoneTerminal.asKeys("a"));
        assertTrue(PhoneTerminal.asKeys("ls -al ~/"));
        assertTrue(PhoneTerminal.asKeys("\n"));
    }

    @Test
    void 완성된_한글_이모지는_그대로_쓴다() {
        assertFalse(PhoneTerminal.asKeys("한"));
        assertFalse(PhoneTerminal.asKeys("a한"));
        assertFalse(PhoneTerminal.asKeys("😀"));
    }

    @Test
    void 빈_글과_제어_문자는_키가_아니다() {
        assertFalse(PhoneTerminal.asKeys(""));
        assertFalse(PhoneTerminal.asKeys(null));
        assertFalse(PhoneTerminal.asKeys("\t"));
    }

    @Test
    void 글자_크기는_2px_씩_범위_안에서_Ctrl_0_은_모니터_크기() {
        assertEquals(26, PhoneTerminal.resized(24, 2, 30, 12, 96));
        assertEquals(22, PhoneTerminal.resized(24, -2, 30, 12, 96));
        assertEquals(30, PhoneTerminal.resized(18, KeyRoute.TEXT_RESET, 30, 12, 96));
        assertEquals(96, PhoneTerminal.resized(95, 2, 30, 12, 96));
        assertEquals(12, PhoneTerminal.resized(13, -2, 30, 12, 96));
    }
}
