package io.github.gjaku1031.pocketop.favourite;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import io.github.gjaku1031.pocketop.input.KeyboardLayout;

import org.junit.jupiter.api.Test;

import java.util.List;

/** 적은 단축키를 읽고 리눅스 키 번호로 바꾸기 (#157) */
class ShortcutTest {
    private static String text(String typed) { Shortcut s = Shortcut.parse(typed); return s == null ? null : s.text(); }
    private static List<Integer> us(String typed) { return Shortcut.parse(typed).scans(KeyboardLayout.US); }

    @Test void 대소문자와_빈칸과_다른_이름을_가리지_않고_한_꼴로_적는다() {
        assertEquals("Ctrl+Shift+I", text(" shift + CTRL+i "));
        assertEquals("Meta+Left", text("win+left"));
        assertEquals("Alt+F4", text("option+f4"));
        assertEquals("Meta", text("⌘"));
        assertEquals("Ctrl+PageDown", text("control+pgdn"));
        for (String s : List.of("Ctrl+Shift+I", "Meta", "F12", "Esc", "Ctrl+,", "Ctrl+\\", "Ctrl+?")) assertEquals(s, text(s), "저장한 글을 다시 읽어도 그대로");
        assertNotNull(Shortcut.parse(Shortcut.EXAMPLE));
    }

    @Test void 읽을_수_없는_글은_받지_않는다() {
        for (String s : List.of("", " ", "+", "Ctrl+", "Ctrl++", "Ctrl+K Ctrl+S", "A+B", "Ctrl+Ctrl+A", "F13", "hello", "Ctrl+한", "I+Ctrl")) assertNull(Shortcut.parse(s), s);
    }

    @Test void 수식키를_먼저_누르고_키를_마지막에() {
        assertEquals(List.of(29, 42, 23), us("Ctrl+Shift+I"));
        assertEquals(List.of(125), us("Meta"));
        assertEquals(List.of(56, 62), us("Alt+F4"));
        assertEquals(List.of(29, 11), us("Ctrl+0"));
        assertEquals(List.of(29, 53), us("Ctrl+/"));
        assertEquals(List.of(29, 41), us("Ctrl+`"));
        assertEquals(List.of(29, 13), us("Ctrl+="));
        assertEquals(List.of(29, 40), us("Ctrl+'"));
        assertEquals(List.of(29, 44), us("Ctrl+Z"));
    }

    @Test void Shift_로_찍히는_글자에는_Shift_를_더한다() {
        assertEquals(List.of(29, 42, 53), us("Ctrl+?"));
        assertEquals(List.of(29, 42, 53), us("Ctrl+Shift+?"));
    }

    @Test void 데스크탑의_배열에서_그_글자가_있는_자리를_친다() {
        assertEquals(List.of(29, 21), Shortcut.parse("Ctrl+Z").scans(KeyboardLayout.DE), "독일 배열의 Z 는 미국 배열의 Y 자리");
        assertEquals(List.of(29, 16), Shortcut.parse("Ctrl+A").scans(KeyboardLayout.FR));
        assertEquals(List.of(29, 2), Shortcut.parse("Ctrl+1").scans(KeyboardLayout.FR), "프랑스 배열의 숫자는 Shift 없이 그 자리");
        assertEquals(List.of(29, 23), Shortcut.parse("Ctrl+C").scans(KeyboardLayout.DVORAK));
    }
}
