package io.github.gjaku1031.pocketop.terminal;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;

import org.junit.jupiter.api.Test;

/** 터미널 색 테마 읽기·저장 (#229) */
class TermThemeTest {
    @Test
    void ghostty_테마_파일을_읽는다() {
        String text = "# Catppuccin\npalette = 0=#45475a\npalette = 1=#f38ba8\nbackground = 1e1e2e\nforeground = cdd6f4\ncursor-color = f5e0dc\n";
        TermTheme t = TermTheme.parse("c", text);
        assertEquals(0xCDD6F4, t.fg);
        assertEquals(0x1E1E2E, t.bg);
        assertEquals(0xF5E0DC, t.cursor);
        assertEquals(0x45475A, t.palette16()[0]);
        assertEquals(0xF38BA8, t.palette16()[1]);
        assertEquals(TermTheme.XTERM16[2], t.palette16()[2], "빈 칸은 xterm 기본");
    }

    @Test
    void kitty_테마_파일을_읽는다() {
        TermTheme t = TermTheme.parse("k", "foreground #fff\nbackground #000000\ncolor4  #0000ee\ncursor #ff0000\n");
        assertEquals(0xFFFFFF, t.fg);
        assertEquals(0x0000EE, t.palette16()[4]);
        assertEquals(0xFF0000, t.cursor);
    }

    @Test
    void 바탕이나_글자가_없으면_못_읽은_것() {
        assertNull(TermTheme.parse("x", "palette = 0=#000000\n"));
        assertNull(TermTheme.parse("x", "아무 글"));
    }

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
    void 가져온_테마를_저장했다_읽고_이름으로_찾는다() {
        TermTheme t = TermTheme.parse("mine", "background = 101010\nforeground = eeeeee\npalette = 3=#123456\n");
        List<TermTheme> back = TermTheme.decode(TermTheme.encode(List.of(t)));
        assertEquals(0x123456, back.get(0).palette16()[3]);
        assertEquals("mine", TermTheme.find(back, "mine").name);
        assertEquals("Dracula", TermTheme.find(back, "Dracula").name);
        assertEquals("Pocketop 기본", TermTheme.find(back, "없는 이름").name);
    }

    @Test
    void 가져온_테마_이름은_겹치지_않는다() {
        TermTheme two = new TermTheme("가져온 테마 2", 0, 0, -1, null);
        assertEquals("가져온 테마 1", TermTheme.freeName("가져온 테마", List.of(two)));
        TermTheme one = new TermTheme("가져온 테마 1", 0, 0, -1, null);
        assertEquals("가져온 테마 3", TermTheme.freeName("가져온 테마", List.of(one, two)), "하나를 지운 뒤(개수+1)에도 겹치지 않게");
    }
}
