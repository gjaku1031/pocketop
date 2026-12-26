package io.github.gjaku1031.pocketop.moonlight;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import android.view.KeyEvent;

import com.limelight.binding.input.KeyboardTranslator;
import com.limelight.preferences.PreferenceConfiguration;

import org.junit.jupiter.api.Test;

/**
 * 안드로이드 키 → 스트림 PC 의 Windows 가상 키 (#85). 기대값은 Windows 의 Virtual-Key Codes 표
 * (https://learn.microsoft.com/windows/win32/inputdev/virtual-key-codes).
 * 상류 KeyboardTranslator 를 그대로 돌린다: 장치 번호 -1 이면 안드로이드 API(키보드 배열 조회)를 타지 않고 표만 본다.
 */
class StreamKeysTest {
    private final StreamKeys keys = new StreamKeys(new KeyboardTranslator(new PreferenceConfiguration()));

    private int vk(int keyCode) { return keys.vk(keyCode, 0, -1); }

    @Test
    void 글자와_숫자와_기능_키() {
        assertEquals(0x41, vk(KeyEvent.KEYCODE_A));
        assertEquals(0x5A, vk(KeyEvent.KEYCODE_Z));
        assertEquals(0x30, vk(KeyEvent.KEYCODE_0));
        assertEquals(0x39, vk(KeyEvent.KEYCODE_9));
        assertEquals(0x70, vk(KeyEvent.KEYCODE_F1));
        assertEquals(0x7B, vk(KeyEvent.KEYCODE_F12));
        assertEquals(0x20, vk(KeyEvent.KEYCODE_SPACE));
        assertEquals(0x0D, vk(KeyEvent.KEYCODE_ENTER));
        assertEquals(0x08, vk(KeyEvent.KEYCODE_DEL), "안드로이드의 DEL 은 Backspace");
        assertEquals(0x2E, vk(KeyEvent.KEYCODE_FORWARD_DEL));
        assertEquals(0x25, vk(KeyEvent.KEYCODE_DPAD_LEFT));
        assertEquals(0x28, vk(KeyEvent.KEYCODE_DPAD_DOWN));
    }

    @Test
    void 완료_조건의_조합에_드는_키_Win_Alt_Tab_Win_D_Ctrl_Shift_Esc() {
        assertEquals(0x5B, vk(KeyEvent.KEYCODE_META_LEFT), "Win");
        assertEquals(0x5C, vk(KeyEvent.KEYCODE_META_RIGHT));
        assertEquals(0xA4, vk(KeyEvent.KEYCODE_ALT_LEFT));
        assertEquals(0xA5, vk(KeyEvent.KEYCODE_ALT_RIGHT));
        assertEquals(0x09, vk(KeyEvent.KEYCODE_TAB));
        assertEquals(0x44, vk(KeyEvent.KEYCODE_D));
        assertEquals(0xA2, vk(KeyEvent.KEYCODE_CTRL_LEFT));
        assertEquals(0xA3, vk(KeyEvent.KEYCODE_CTRL_RIGHT));
        assertEquals(0xA0, vk(KeyEvent.KEYCODE_SHIFT_LEFT));
        assertEquals(0xA1, vk(KeyEvent.KEYCODE_SHIFT_RIGHT));
        assertEquals(0x1B, vk(KeyEvent.KEYCODE_ESCAPE));
    }

    @Test
    void 키보드의_한영_한자_키는_PC_의_한영_한자_키로() {
        // 리눅스 스캔코드 122(KEY_HANGEUL)·123(KEY_HANJA)을 안드로이드는 KANA·EISU 로 준다. 상류 표에는 없어 Pocketop 이 더했다
        assertEquals(0x15, keys.vk(KeyEvent.KEYCODE_KANA, 122, -1), "VK_HANGUL");
        assertEquals(0x19, keys.vk(KeyEvent.KEYCODE_EISU, 123, -1), "VK_HANJA");
    }

    @Test
    void 안드로이드_키_번호로_모르면_스캔코드로_찾는다() {
        // 리눅스 스캔코드 100 = KEY_RIGHTALT, 125 = KEY_LEFTMETA
        assertEquals(0xA5, keys.vk(KeyEvent.KEYCODE_UNKNOWN, 100, -1), "오른쪽 Alt");
        assertEquals(0x5B, keys.vk(KeyEvent.KEYCODE_UNKNOWN, 125, -1), "왼쪽 Win");
    }

    @Test
    void PrtSc_는_Windows_의_PrtSc_로() {
        assertEquals(0x2C, vk(KeyEvent.KEYCODE_SYSRQ), "VK_SNAPSHOT (전에는 Windows 에 없는 154 였다)");
        assertEquals(0x2C, vk(KeyEvent.KEYCODE_SCREENSHOT));
        assertEquals(0x2A, vk(KeyEvent.KEYCODE_PRINT), "VK_PRINT");
    }

    @Test
    void F13_부터_F24_까지() {
        assertEquals(0x7C, vk(KeyEvent.KEYCODE_F13));
        assertEquals(0x87, vk(KeyEvent.KEYCODE_F24));
    }

    @Test
    void 더하기_키는_Shift_를_더해_보낸다() {
        assertEquals(0xBB, vk(KeyEvent.KEYCODE_PLUS), "VK_OEM_PLUS (=/+ 키)");
        assertEquals(StreamInput.MOD_SHIFT, keys.modifiers(KeyEvent.KEYCODE_PLUS, -1, 0));
        assertEquals(StreamInput.MOD_SHIFT | StreamInput.MOD_CTRL, keys.modifiers(KeyEvent.KEYCODE_PLUS, -1, StreamInput.MOD_CTRL));
        assertEquals(0, keys.modifiers(KeyEvent.KEYCODE_EQUALS, -1, 0), "= 키는 그대로");
        assertEquals(0, keys.modifiers(KeyEvent.KEYCODE_NUMPAD_ADD, -1, 0), "숫자판의 + 는 제 키가 있다");
    }

    @Test
    void 숫자판의_키는_모두_PC_로_간다() {
        assertEquals(0x60, vk(KeyEvent.KEYCODE_NUMPAD_0));
        assertEquals(0x69, vk(KeyEvent.KEYCODE_NUMPAD_9));
        assertEquals(0x6A, vk(KeyEvent.KEYCODE_NUMPAD_MULTIPLY));
        assertEquals(0x6B, vk(KeyEvent.KEYCODE_NUMPAD_ADD));
        assertEquals(0x6C, vk(KeyEvent.KEYCODE_NUMPAD_COMMA), "VK_SEPARATOR");
        assertEquals(0x6D, vk(KeyEvent.KEYCODE_NUMPAD_SUBTRACT));
        assertEquals(0x6E, vk(KeyEvent.KEYCODE_NUMPAD_DOT));
        assertEquals(0x6F, vk(KeyEvent.KEYCODE_NUMPAD_DIVIDE));
        assertEquals(0x90, vk(KeyEvent.KEYCODE_NUM_LOCK));
        assertEquals(0x0D, vk(KeyEvent.KEYCODE_NUMPAD_ENTER), "VK_RETURN: Windows 에 숫자판 Enter 의 가상 키는 따로 없다");
    }

    @Test
    void 숫자판_Enter_는_확장_키_표시로_Enter_와_갈린다() {
        assertEquals(StreamKeys.MOD_EXTENDED, keys.modifiers(KeyEvent.KEYCODE_NUMPAD_ENTER, -1, 0));
        assertEquals(StreamKeys.MOD_EXTENDED | StreamInput.MOD_ALT, keys.modifiers(KeyEvent.KEYCODE_NUMPAD_ENTER, -1, StreamInput.MOD_ALT));
        assertEquals(0, keys.modifiers(KeyEvent.KEYCODE_ENTER, -1, 0));
    }

    @Test
    void 제조사_키보드가_아주_큰_키_번호를_알려도_표를_만든다() {
        // 본가 #1635·#1612: 덧붙인 키를 745 로 알리는 키보드가 붙어 있으면 스트림을 시작하다 죽었다
        int max = 340;
        int[] table = KeyboardTranslator.pocketopQwertyTable(max, at ->
                at == KeyEvent.KEYCODE_Q ? KeyEvent.KEYCODE_A : at == 300 ? 745 : at == 301 ? max + 1 : at == 302 ? -5 : at == max ? max : KeyEvent.KEYCODE_UNKNOWN);
        assertEquals(KeyEvent.KEYCODE_Q, KeyboardTranslator.pocketopQwertyKeyCode(table, KeyEvent.KEYCODE_A), "아는 키는 그대로 찾는다");
        assertEquals(max, KeyboardTranslator.pocketopQwertyKeyCode(table, max));
        for (int odd : new int[]{745, max + 1, -5}) assertEquals(KeyEvent.KEYCODE_UNKNOWN, KeyboardTranslator.pocketopQwertyKeyCode(table, odd), "키 " + odd);
    }

    @Test
    void PC_로_보내는_값은_가상_키에_상류의_윗바이트_0x80_을_붙인_것이다() {
        // 상류 KeyboardTranslator.translate 가 돌려주는 형식 (KEY_PREFIX). PC(Apollo)는 아랫바이트만 본다
        assertEquals((short) 0x8041, StreamKeys.wire(0x41));
        assertEquals((short) 0x8015, StreamKeys.wire(StreamInput.VK_HANGUL));
        assertEquals((short) 0x80A2, StreamKeys.wire(0xA2));
        assertEquals(new KeyboardTranslator(new PreferenceConfiguration()).translate(KeyEvent.KEYCODE_A, 0, -1), StreamKeys.wire(0x41),
                "상류가 A 에 주는 값과 같다");
    }

    @Test
    void 장치를_모르는_키는_미국_배열로_맞춘_것으로_보지_않는다() {
        // adb·화면 키보드(장치 번호 -1): PC 가 제 키보드 배열로 푼다 (SS_KBE_FLAG_NON_NORMALIZED). 진짜 키보드는 폰에서만 확인된다
        assertFalse(keys.normalized(KeyEvent.KEYCODE_A, -1));
        assertFalse(keys.normalized(KeyEvent.KEYCODE_KANA, -1));
    }

    @Test
    void 바꿀_수_없는_키는_0() {
        assertEquals(0, vk(KeyEvent.KEYCODE_BACK), "마우스 옆 버튼이 만드는 BACK 등");
        assertEquals(0, keys.vk(KeyEvent.KEYCODE_BACK, 0x113, -1), "스캔코드 BTN_SIDE 도 표에 없다");
        assertEquals(0, vk(KeyEvent.KEYCODE_UNKNOWN));
    }
}
