package io.github.gjaku1031.pocketop.search;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.favourite.Shortcut;
import io.github.gjaku1031.pocketop.input.KeyboardLayout;

import org.junit.jupiter.api.Test;

import java.util.List;

/** 검색창을 여는 키 (#160) */
class SearchKeyTest {
    @Test void 한_꼴로_적고_글자를_막는_키와_이미_쓰는_키는_받지_않는다() {
        assertEquals("Meta+Space", SearchKey.read("cmd + space"));
        for (String s : SearchKey.OFFERED) assertEquals(s, SearchKey.read(s));
        for (String s : List.of("", "a", "Shift+A", "Space", "Meta", "Ctrl+Alt+Shift+K", "shift+alt+ctrl+q", "Ctrl+Shift+Alt+M")) assertNull(SearchKey.read(s), s);
    }

    @Test void 수식키가_꼭_같을_때만_열린다() {
        Shortcut s = Shortcut.parse(SearchKey.DEFAULT);
        assertTrue(s.pressed(57, false, false, false, true, KeyboardLayout.US));
        assertFalse(s.pressed(57, false, true, false, true, KeyboardLayout.US));
        assertFalse(s.pressed(57, true, false, false, true, KeyboardLayout.US));
        assertFalse(s.pressed(57, false, false, false, false, KeyboardLayout.US));
        assertFalse(s.pressed(30, false, false, false, true, KeyboardLayout.US));
    }

    @Test void 배열의_글자를_키_번호에서_읽는다() {
        assertEquals('a', KeyboardLayout.US.glyph(30, false));
        assertEquals('A', KeyboardLayout.US.glyph(30, true));
        assertEquals('*', KeyboardLayout.US.glyph(9, true));
        assertEquals(0, KeyboardLayout.US.glyph(59, false), "F1 은 글자가 아니다");
    }
}
