package io.github.gjaku1031.pocketop.settings;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 터미널 색 테마 (#229) */
class TermThemeTest {
    @Test
    void 팔레트가_있으면_256칸을_xterm_계산으로_채워_넘긴다() {
        int[] n = TermTheme.BUILT_IN.get(1).toNative();
        assertEquals(3 + 256, n.length);
        assertEquals(0x45475A, n[3]);
        assertEquals(0x000000, n[3 + 16], "16 = 색 정육면체의 검정");
        assertEquals(0xFFFFFF, n[3 + 231]);
        assertEquals(0x080808, n[3 + 232]);
        assertEquals(0xEEEEEE, n[3 + 255]);
        assertArrayEquals(new int[]{0xE6E6E6, 0x000000, -1}, TermTheme.BUILT_IN.get(0).toNative(), "기본은 내장 팔레트");
    }

    @Test
    void 이름으로_찾고_없는_이름은_기본() {
        assertEquals("Dracula", TermTheme.find("Dracula").name);
        assertEquals("Pocketop 기본", TermTheme.find("옛 판에서 가져온 테마").name);
        assertTrue(TermTheme.builtIn("Dracula"));
        assertFalse(TermTheme.builtIn("옛 판에서 가져온 테마"));
    }
}
