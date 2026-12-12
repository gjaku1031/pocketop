package io.github.gjaku1031.pocketop.shellinput;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import android.view.KeyEvent;

import org.junit.jupiter.api.Test;

/** 리눅스 키 번호 → 안드로이드 키코드 (ADR-0037): AOSP Generic.kl 의 값과 같은지 */
class EvdevKeysTest {
    @Test void 글자와_숫자는_미국_배열의_자리다() {
        assertEquals(KeyEvent.KEYCODE_A, EvdevKeys.keyCode(30));
        assertEquals(KeyEvent.KEYCODE_Q, EvdevKeys.keyCode(16));
        assertEquals(KeyEvent.KEYCODE_Z, EvdevKeys.keyCode(44));
        assertEquals(KeyEvent.KEYCODE_1, EvdevKeys.keyCode(2));
        assertEquals(KeyEvent.KEYCODE_0, EvdevKeys.keyCode(11));
        assertEquals(KeyEvent.KEYCODE_SPACE, EvdevKeys.keyCode(57));
        assertEquals(KeyEvent.KEYCODE_DEL, EvdevKeys.keyCode(14), "백스페이스");
        assertEquals(KeyEvent.KEYCODE_FORWARD_DEL, EvdevKeys.keyCode(111));
        assertEquals(KeyEvent.KEYCODE_ENTER, EvdevKeys.keyCode(28));
        assertEquals(KeyEvent.KEYCODE_ESCAPE, EvdevKeys.keyCode(1));
    }

    @Test void 한영_키와_한자_키는_안드로이드가_주던_키코드다() {
        assertEquals(KeyEvent.KEYCODE_KANA, EvdevKeys.keyCode(122), "KEY_HANGEUL: 한/영 조합과 스트림 PC 의 VK_HANGUL 이 이 키코드를 본다");
        assertEquals(KeyEvent.KEYCODE_EISU, EvdevKeys.keyCode(123), "KEY_HANJA");
    }

    @Test void 수식키는_좌우가_따로다() {
        int[][] pairs = {{29, KeyEvent.KEYCODE_CTRL_LEFT}, {97, KeyEvent.KEYCODE_CTRL_RIGHT}, {42, KeyEvent.KEYCODE_SHIFT_LEFT},
                {54, KeyEvent.KEYCODE_SHIFT_RIGHT}, {56, KeyEvent.KEYCODE_ALT_LEFT}, {100, KeyEvent.KEYCODE_ALT_RIGHT},
                {125, KeyEvent.KEYCODE_META_LEFT}, {126, KeyEvent.KEYCODE_META_RIGHT}};
        for (int[] p : pairs) {
            assertEquals(p[1], EvdevKeys.keyCode(p[0]));
            assertTrue(EvdevKeys.modifier(p[1]));
        }
        assertFalse(EvdevKeys.modifier(KeyEvent.KEYCODE_A));
        assertFalse(EvdevKeys.modifier(KeyEvent.KEYCODE_CAPS_LOCK), "KeyEvent.isModifierKey 와 같이 잠금 키는 수식키가 아니다");
        assertTrue(EvdevKeys.modifier(KeyEvent.KEYCODE_FUNCTION));
    }

    @Test void 폰이_할_키도_풀린다() {
        assertEquals(KeyEvent.KEYCODE_VOLUME_MUTE, EvdevKeys.keyCode(113));
        assertEquals(KeyEvent.KEYCODE_VOLUME_DOWN, EvdevKeys.keyCode(114));
        assertEquals(KeyEvent.KEYCODE_VOLUME_UP, EvdevKeys.keyCode(115));
        assertEquals(KeyEvent.KEYCODE_POWER, EvdevKeys.keyCode(116));
        assertEquals(KeyEvent.KEYCODE_HOME, EvdevKeys.keyCode(172));
        assertEquals(KeyEvent.KEYCODE_APP_SWITCH, EvdevKeys.keyCode(580));
    }

    @Test void 표에_없는_번호는_모르는_키다() {
        assertEquals(KeyEvent.KEYCODE_UNKNOWN, EvdevKeys.keyCode(0));
        assertEquals(KeyEvent.KEYCODE_UNKNOWN, EvdevKeys.keyCode(84));
        assertEquals(KeyEvent.KEYCODE_UNKNOWN, EvdevKeys.keyCode(183), "F13: 안드로이드 13 의 표에 없다");
        assertEquals(KeyEvent.KEYCODE_UNKNOWN, EvdevKeys.keyCode(0x110), "마우스 버튼은 ShellMouse 가 한다");
        assertEquals(KeyEvent.KEYCODE_UNKNOWN, EvdevKeys.keyCode(304), "게임패드 버튼은 옮기지 않았다");
        assertEquals(KeyEvent.KEYCODE_UNKNOWN, EvdevKeys.keyCode(465), "FUNCTION 깃발이 붙은 줄은 옮기지 않았다");
        assertEquals(KeyEvent.KEYCODE_UNKNOWN, EvdevKeys.keyCode(-1));
        assertEquals(KeyEvent.KEYCODE_UNKNOWN, EvdevKeys.keyCode(100_000));
    }

    @Test void 원본의_줄_수와_같다() {
        // android-13.0.0_r1 Generic.kl: 세 칸짜리 key 줄 230 − 게임패드 버튼 47 = 183
        assertEquals(183, EvdevKeys.size());
    }
}
