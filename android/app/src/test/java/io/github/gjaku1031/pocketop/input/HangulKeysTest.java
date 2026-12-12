package io.github.gjaku1031.pocketop.input;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import android.view.KeyEvent;

import org.junit.jupiter.api.Test;

/** 키 하나의 값({@link KeyStroke})이 한/영 입력의 키 값으로 그대로 옮겨지는지: 어느 길로 읽은 키든 여기를 지난다 */
class HangulKeysTest {
    private static KeyStroke stroke(int code, int action, int repeat, boolean shift, boolean ctrl, boolean alt, boolean meta, boolean modifier) {
        return new KeyStroke(code, 0, 3, action, repeat, shift, ctrl, alt, meta, modifier, false, 0);
    }

    private static HangulInput.Key down(int code) {
        return HangulKeys.of(stroke(code, KeyEvent.ACTION_DOWN, 0, false, false, false, false, false), false, false);
    }

    @Test void 글자와_띄어쓰기와_지우기와_한영_키() {
        assertEquals(HangulInput.Key.Kind.LETTER, down(KeyEvent.KEYCODE_A).kind);
        assertEquals('a', down(KeyEvent.KEYCODE_A).letter);
        assertEquals('z', down(KeyEvent.KEYCODE_Z).letter);
        assertEquals(HangulInput.Key.Kind.SPACE, down(KeyEvent.KEYCODE_SPACE).kind);
        assertEquals(HangulInput.Key.Kind.DEL, down(KeyEvent.KEYCODE_DEL).kind);
        assertEquals(HangulInput.Key.Kind.LANG, down(KeyEvent.KEYCODE_KANA).kind);
        assertEquals(HangulInput.Key.Kind.LANG, down(KeyEvent.KEYCODE_LANGUAGE_SWITCH).kind);
        assertEquals(HangulInput.Key.Kind.OTHER, down(KeyEvent.KEYCODE_ENTER).kind);
    }

    @Test void 수식키인지는_값에_적힌_대로() {
        HangulInput.Key shift = HangulKeys.of(stroke(KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.ACTION_DOWN, 0, true, false, false, false, true), false, false);
        assertEquals(HangulInput.Key.Kind.MODIFIER, shift.kind);
    }

    @Test void 뗌과_반복과_수식키_상태를_옮긴다() {
        HangulInput.Key k = HangulKeys.of(stroke(KeyEvent.KEYCODE_G, KeyEvent.ACTION_DOWN, 4, true, true, true, true, false), false, false);
        assertFalse(k.up);
        assertEquals(4, k.repeat);
        assertTrue(k.shift && k.ctrl && k.alt && k.meta);
        assertFalse(k.ctrlLatched || k.altLatched);
        assertTrue(HangulKeys.of(stroke(KeyEvent.KEYCODE_G, KeyEvent.ACTION_UP, 0, false, false, false, false, false), false, false).up);
    }

    @Test void 글자_묶음은_뗌처럼_다룬다() {
        assertTrue(HangulKeys.of(stroke(KeyEvent.KEYCODE_G, KeyEvent.ACTION_MULTIPLE, 0, false, false, false, false, false), false, false).up);
    }

    @Test void 눌러_둔_타일의_수식키를_붙인다() {
        HangulInput.Key k = HangulKeys.of(stroke(KeyEvent.KEYCODE_B, KeyEvent.ACTION_DOWN, 0, false, false, false, false, false), true, true);
        assertTrue(k.ctrlLatched && k.altLatched);
        assertFalse(k.ctrl || k.alt);
    }
}
