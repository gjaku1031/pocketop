package io.github.gjaku1031.pocketop.input;

import android.view.InputDevice;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;

import io.github.gjaku1031.pocketop.capability.Api;

import java.util.ArrayList;
import java.util.List;

/**
 * 키의 자리를 그 키보드의 배열로 풀기: 안드로이드 설정에서 고른 물리 키보드 배열을 따른다: 단축키와 데스크탑 배열이 키보드에 찍힌 글자와 맞게.
 * '자리' 는 미국 배열에서 그 자리에 있는 키의 값이다 (독일어 배열의 Z 는 자리 {@link KeyEvent#KEYCODE_Y}).
 * 배열을 묻는 곳은 여기 하나다: 셸에서 읽은 스캔코드를 키로 푸는 쪽과 게스트에 넘길 배열을 알아내는 쪽이 같은 답을 쓴다.
 * 아무 스레드에서나 부른다.
 */
public final class KeyLocations {
    private KeyLocations() { }

    /**
     * 글자 표의 자리 ({@link KeyboardGlyphs}, {@code tools/dev/keyboard-glyphs.py} 의 KEYS 와 같은 차례).
     * ISO 키보드에만 있는 키와 그 옆 \ 자리는 없다: 안드로이드의 기본 키 표에서 둘이 같은 키 값이라 자리로 가를 수 없다.
     */
    static final int[] SLOTS = {
        KeyEvent.KEYCODE_GRAVE, KeyEvent.KEYCODE_1, KeyEvent.KEYCODE_2, KeyEvent.KEYCODE_3, KeyEvent.KEYCODE_4, KeyEvent.KEYCODE_5,
        KeyEvent.KEYCODE_6, KeyEvent.KEYCODE_7, KeyEvent.KEYCODE_8, KeyEvent.KEYCODE_9, KeyEvent.KEYCODE_0, KeyEvent.KEYCODE_MINUS, KeyEvent.KEYCODE_EQUALS,
        KeyEvent.KEYCODE_Q, KeyEvent.KEYCODE_W, KeyEvent.KEYCODE_E, KeyEvent.KEYCODE_R, KeyEvent.KEYCODE_T, KeyEvent.KEYCODE_Y,
        KeyEvent.KEYCODE_U, KeyEvent.KEYCODE_I, KeyEvent.KEYCODE_O, KeyEvent.KEYCODE_P, KeyEvent.KEYCODE_LEFT_BRACKET, KeyEvent.KEYCODE_RIGHT_BRACKET,
        KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_S, KeyEvent.KEYCODE_D, KeyEvent.KEYCODE_F, KeyEvent.KEYCODE_G, KeyEvent.KEYCODE_H,
        KeyEvent.KEYCODE_J, KeyEvent.KEYCODE_K, KeyEvent.KEYCODE_L, KeyEvent.KEYCODE_SEMICOLON, KeyEvent.KEYCODE_APOSTROPHE,
        KeyEvent.KEYCODE_Z, KeyEvent.KEYCODE_X, KeyEvent.KEYCODE_C, KeyEvent.KEYCODE_V, KeyEvent.KEYCODE_B, KeyEvent.KEYCODE_N,
        KeyEvent.KEYCODE_M, KeyEvent.KEYCODE_COMMA, KeyEvent.KEYCODE_PERIOD, KeyEvent.KEYCODE_SLASH,
    };

    /**
     * descriptor 로 지금 붙은 장치를 찾는다 (장치 번호는 다시 붙으면 바뀌고 descriptor 는 그대로다).
     *
     * @param descriptor {@code InputDevice.getDescriptor} 의 값
     * @return 장치 번호, 지금 붙어 있지 않으면 -1
     */
    public static int deviceFor(String descriptor) {
        for (int id : InputDevice.getDeviceIds()) {
            InputDevice d = InputDevice.getDevice(id);
            if (d != null && d.getDescriptor().equals(descriptor)) return id;
        }
        return -1;
    }

    /**
     * 그 장치에서 그 자리의 키가 내는 키 값. 자리→키를 묻는 API 는 안드로이드 13 부터라 그 아래에서는,
     * 그리고 장치가 없거나 답이 없으면 자리 값 그대로다 (미국 배열로 본다).
     *
     * @param deviceId        장치 번호
     * @param locationKeyCode 자리 (미국 배열에서 그 자리의 키코드)
     * @return 그 배열에서 그 자리의 키코드
     */
    public static int keyAt(int deviceId, int locationKeyCode) {
        if (!Api.android13()) return locationKeyCode;
        InputDevice d = InputDevice.getDevice(deviceId);
        int k = d == null ? KeyEvent.KEYCODE_UNKNOWN : d.getKeyCodeForKeyLocation(locationKeyCode);
        return k == KeyEvent.KEYCODE_UNKNOWN ? locationKeyCode : k;
    }

    /** @return 자리마다의 글자를 읽을 수 있는 폰인가 (안드로이드 13 부터: {@link #keyAt} 이 배열을 따르는 판) */
    public static boolean readable() { return Api.android13(); }

    /** @return 바깥(USB·블루투스)에 붙은 글자판 키보드들의 장치 번호. 폰 몸체의 키와 화면 키보드는 뺀다 */
    public static List<Integer> externalKeyboards() {
        List<Integer> out = new ArrayList<>();
        for (int id : InputDevice.getDeviceIds()) {
            InputDevice d = InputDevice.getDevice(id);
            if (d != null && !d.isVirtual() && d.isExternal() && d.supportsSource(InputDevice.SOURCE_KEYBOARD)
                    && d.getKeyboardType() == InputDevice.KEYBOARD_TYPE_ALPHABETIC) out.add(id);
        }
        return out;
    }

    /**
     * 그 장치에서 자리마다 찍히는 글자 셋(기본·Shift·AltGr), {@link KeyboardLayoutMatch#nearest} 에 넘기는 꼴.
     *
     * @param deviceId 장치 번호
     * @return 기본·Shift·AltGr 세 글, 장치가 없거나 자리를 물을 수 없는 판이면 null
     */
    public static String[] glyphs(int deviceId) {
        InputDevice d = readable() ? InputDevice.getDevice(deviceId) : null;
        if (d == null) return null;
        KeyCharacterMap map = d.getKeyCharacterMap();
        // 자리→키는 물을 때마다 시스템 서버를 다녀온다: 자리마다 한 번만 묻는다
        int[] keys = new int[SLOTS.length];
        for (int i = 0; i < SLOTS.length; i++) keys[i] = keyAt(deviceId, SLOTS[i]);
        int[] metas = {0, KeyEvent.META_SHIFT_ON | KeyEvent.META_SHIFT_LEFT_ON, KeyEvent.META_ALT_ON | KeyEvent.META_ALT_RIGHT_ON};
        String[] out = new String[metas.length];
        for (int m = 0; m < metas.length; m++) {
            StringBuilder sb = new StringBuilder(SLOTS.length);
            for (int key : keys) sb.append(glyph(map.get(key, metas[m])));
            out[m] = sb.toString();
        }
        return out;
    }

    /** {@link KeyCharacterMap#get} 의 답 → 글자 표의 글자 */
    static char glyph(int c) {
        if ((c & KeyCharacterMap.COMBINING_ACCENT) != 0) return KeyboardGlyphs.DEAD;
        // 빈칸·제어 글자와 16비트를 넘는 글자는 표에도 없다 (keyboard-glyphs.py 와 같은 규칙)
        if (c <= 0x20 || c > 0xFFFF || c >= 0x7F && c < 0xA0) return KeyboardGlyphs.NONE;
        return (char) c;
    }
}
