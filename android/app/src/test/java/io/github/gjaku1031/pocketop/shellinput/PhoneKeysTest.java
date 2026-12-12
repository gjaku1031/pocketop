package io.github.gjaku1031.pocketop.shellinput;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import android.view.KeyEvent;

import org.junit.jupiter.api.Test;

/** 셸 길로 읽은 키 가운데 폰에 돌려줄 것 (이슈 #85: 볼륨·미디어 키는 폰으로) */
class PhoneKeysTest {
    @Test void 키_하나는_한_갈래에만_든다() {
        for (int code = 0; code <= 400; code++) {
            int n = (PhoneKeys.volume(code) ? 1 : 0) + (PhoneKeys.media(code) ? 1 : 0) + (PhoneKeys.returned(code) ? 1 : 0);
            assertTrue(n <= 1, "키 " + code);
            assertEquals(n == 1, PhoneKeys.phone(code), "키 " + code);
        }
    }

    @Test void 모니터_앱이_쓰는_키는_돌려주지_않는다() {
        for (int code : new int[]{KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_META_LEFT, KeyEvent.KEYCODE_TAB, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_BACK,
                KeyEvent.KEYCODE_SYSRQ, KeyEvent.KEYCODE_KANA, KeyEvent.KEYCODE_MOVE_HOME}) assertFalse(PhoneKeys.phone(code), "키 " + code);
    }
}
