// Pocketop 이 고친 파일 (modified for Pocketop, 2026-12). 고친 곳은 "Pocketop:" 주석, 목록은 android/moonlight/UPSTREAM.md, 본가의 열린 PR 에서 옮긴 것은 docs/UPSTREAM.md U-49
// 원본: Artemis (https://github.com/ClassicOldSong/moonlight-android), GPL-3.0
package com.limelight.binding.input;

import android.annotation.TargetApi;
import android.hardware.input.InputManager;
import android.os.Build;
import android.util.SparseArray;
import android.view.InputDevice;
import android.view.KeyEvent;

import com.limelight.LimeLog;
import com.limelight.nvstream.input.KeyboardPacket;
import com.limelight.preferences.PreferenceConfiguration;
import com.limelight.utils.KeyMapper;

import java.util.Arrays;

/**
 * Class to translate a Android key code into the codes GFE is expecting
 * @author Diego Waxemberg
 * @author Cameron Gutman
 */
public class KeyboardTranslator implements InputManager.InputDeviceListener {
    
    /**
     * GFE's prefix for every key code
     */
    private static final short KEY_PREFIX = (short) 0x80;
    
    public static final int VK_0 = 48;
    public static final int VK_9 = 57;
    public static final int VK_A = 65;
    public static final int VK_Z = 90;
    public static final int VK_NUMPAD0 = 96;
    public static final int VK_BACK_SLASH = 92;
    public static final int VK_CAPS_LOCK = 20;
    public static final int VK_CLEAR = 12;
    public static final int VK_COMMA = 44;
    public static final int VK_BACK_SPACE = 8;
    public static final int VK_EQUALS = 61;
    public static final int VK_ESCAPE = 27;
    public static final int VK_F1 = 112;
    public static final int VK_F12 = 123;
    // Pocketop: 본가 8974dcda (안드로이드 16 의 F13~F24)
    public static final int VK_F13 = 0x7C;

    public static final int VK_END = 35;
    public static final int VK_HOME = 36;
    public static final int VK_NUM_LOCK = 144;
    public static final int VK_PAGE_UP = 33;
    public static final int VK_PAGE_DOWN = 34;
    public static final int VK_PLUS = 521;
    public static final int VK_CLOSE_BRACKET = 93;
    public static final int VK_SCROLL_LOCK = 145;
    public static final int VK_SEMICOLON = 59;
    public static final int VK_SLASH = 47;
    public static final int VK_SPACE = 32;
    // Pocketop: 본가 PR #1618. 상류의 VK_PRINTSCREEN 154 는 Java AWT 의 값이라 Windows 에는 없는 키였다
    public static final int VK_SNAPSHOT = 0x2C;
    public static final int VK_TAB = 9;
    public static final int VK_LEFT = 37;
    public static final int VK_RIGHT = 39;
    public static final int VK_UP = 38;
    public static final int VK_DOWN = 40;
    public static final int VK_BACK_QUOTE = 192;
    public static final int VK_QUOTE = 222;
    public static final int VK_PAUSE = 19;

    public static final int VK_B = 66;

    public static final int VK_C = 67;
    public static final int VK_D = 68;
    public static final int VK_G = 71;
    public static final int VK_V = 86;
    public static final int VK_Q = 81;

    public static final int VK_S = 83;

    public static final int VK_U = 85;

    public static final int VK_X = 88;
    public static final int VK_R = 82;

    public static final int VK_I = 73;

    public static final int VK_F11 = 122;
    public static final int VK_LWIN = 91;
    public static final int VK_LSHIFT = 160;
    public static final int VK_LCONTROL = 162;

    //Left ALT key
    public static final int VK_LMENU = 164;
    //ENTER key
    public static final int VK_RETURN = 13;

    public static final int VK_F4 = 115;

    public static byte getModifier(short key) {
        switch (key) {
            case VK_LSHIFT:
                return KeyboardPacket.MODIFIER_SHIFT;
            case VK_LCONTROL:
                return KeyboardPacket.MODIFIER_CTRL;
            case VK_LWIN:
                return KeyboardPacket.MODIFIER_META;
            case VK_LMENU:
                return KeyboardPacket.MODIFIER_ALT;
            default:
                return 0;
        }
    }

    private final PreferenceConfiguration prefConfig;

    private static class KeyboardMapping {
        private final InputDevice device;
        private final int[] deviceKeyCodeToQwertyKeyCode;

        @TargetApi(33)
        public KeyboardMapping(InputDevice device) {
            int maxKeyCode = KeyEvent.getMaxKeyCode();

            this.device = device;
            // Pocketop: 표 만들기와 찾기를 아래 두 함수로 뗐다 (키보드 없이 시험하게)
            this.deviceKeyCodeToQwertyKeyCode = pocketopQwertyTable(maxKeyCode, device::getKeyCodeForKeyLocation);
        }

        @TargetApi(33)
        public int getDeviceKeyCodeForQwertyKeyCode(int qwertyKeyCode) {
            return device.getKeyCodeForKeyLocation(qwertyKeyCode);
        }

        public int getQwertyKeyCodeForDeviceKeyCode(int deviceKeyCode) {
            return pocketopQwertyKeyCode(deviceKeyCodeToQwertyKeyCode, deviceKeyCode);
        }
    }

    /**
     * Pocketop: 키보드가 알린 키 번호 → 그 자리의 QWERTY 키 번호 표. 제조사 키보드는 덧붙인 키를 getMaxKeyCode() 보다 큰 번호로
     * 알리기도 한다 (본가 PR #1651: 745, 501). 상류는 그 번호로 배열 밖에 써서 죽었다. 그런 키는 표에 넣지 않는다.
     *
     * @param maxKeyCode 이 폰이 아는 가장 큰 키 번호
     * @param keyCodeAt  QWERTY 자리의 키 번호 → 이 키보드가 그 자리에서 내는 키 번호
     * @return 키 번호로 찾는 표. 모르는 칸은 KEYCODE_UNKNOWN
     */
    public static int[] pocketopQwertyTable(int maxKeyCode, java.util.function.IntUnaryOperator keyCodeAt) {
        int[] table = new int[maxKeyCode + 1];

        // Any unmatched keycodes are treated as unknown
        Arrays.fill(table, KeyEvent.KEYCODE_UNKNOWN);

        for (int i = 0; i <= maxKeyCode; i++) {
            int deviceKeyCode = keyCodeAt.applyAsInt(i);
            if (deviceKeyCode > KeyEvent.KEYCODE_UNKNOWN && deviceKeyCode <= maxKeyCode) {
                table[deviceKeyCode] = i;
            }
        }
        return table;
    }

    /**
     * Pocketop: 표에서 QWERTY 키 번호를 찾는다. 표 밖의 번호(음수 포함)는 모르는 키다 (본가 PR #1651).
     *
     * @param table         {@link #pocketopQwertyTable} 의 표
     * @param deviceKeyCode 키보드가 알린 키 번호
     * @return QWERTY 키 번호, 모르면 KEYCODE_UNKNOWN
     */
    public static int pocketopQwertyKeyCode(int[] table, int deviceKeyCode) {
        if (deviceKeyCode < 0 || deviceKeyCode >= table.length) {
            return KeyEvent.KEYCODE_UNKNOWN;
        }
        return table[deviceKeyCode];
    }

    private final SparseArray<KeyboardMapping> keyboardMappings = new SparseArray<>();

    public KeyboardTranslator(PreferenceConfiguration prefConfig) {
        this.prefConfig = prefConfig;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            for (int deviceId : InputDevice.getDeviceIds()) {
                InputDevice device = InputDevice.getDevice(deviceId);
                if (device != null && device.getKeyboardType() == InputDevice.KEYBOARD_TYPE_ALPHABETIC) {
                    keyboardMappings.set(deviceId, new KeyboardMapping(device));
                }
            }
        }
    }

    public boolean hasNormalizedMapping(int keycode, int deviceId) {
        if (deviceId >= 0) {
            KeyboardMapping mapping = keyboardMappings.get(deviceId);
            if (mapping != null) {
                // Try to map this device-specific keycode onto a QWERTY layout.
                // GFE assumes incoming keycodes are from a QWERTY keyboard.
                int qwertyKeyCode = mapping.getQwertyKeyCodeForDeviceKeyCode(keycode);
                if (qwertyKeyCode != KeyEvent.KEYCODE_UNKNOWN) {
                    return true;
                }
            }
        }

        return false;
    }

    /**
     * Translates the given keycode and returns the GFE keycode
     * @param keycode the code to be translated
     * @param deviceId InputDevice.getId() or -1 if unknown
     * @return a GFE keycode for the given keycode
     */
    public short translate(int keycode, int scancode, int deviceId) {
        int translated;

        // If a device ID was provided, look up the keyboard mapping
        // Force qwerty will break user's keyboard layout settings
        if (prefConfig.forceQwerty && deviceId >= 0) {
            KeyboardMapping mapping = keyboardMappings.get(deviceId);
            if (mapping != null) {
                // Try to map this device-specific keycode onto a QWERTY layout.
                // GFE assumes incoming keycodes are from a QWERTY keyboard.
                int qwertyKeyCode = mapping.getQwertyKeyCodeForDeviceKeyCode(keycode);
                if (qwertyKeyCode != KeyEvent.KEYCODE_UNKNOWN) {
                    keycode = qwertyKeyCode;
                }
            }
        }
        
        // This is a poor man's mapping between Android key codes
        // and Windows VK_* codes. For all defined VK_ codes, see:
        // https://msdn.microsoft.com/en-us/library/windows/desktop/dd375731(v=vs.85).aspx
        if (keycode >= KeyEvent.KEYCODE_0 &&
            keycode <= KeyEvent.KEYCODE_9) {
            translated = (keycode - KeyEvent.KEYCODE_0) + VK_0;
        }
        else if (keycode >= KeyEvent.KEYCODE_A &&
                 keycode <= KeyEvent.KEYCODE_Z) {
            translated = (keycode - KeyEvent.KEYCODE_A) + VK_A;
        }
        else if (keycode >= KeyEvent.KEYCODE_NUMPAD_0 &&
                 keycode <= KeyEvent.KEYCODE_NUMPAD_9) {
            translated = (keycode - KeyEvent.KEYCODE_NUMPAD_0) + VK_NUMPAD0;
        }
        else if (keycode >= KeyEvent.KEYCODE_F1 &&
                 keycode <= KeyEvent.KEYCODE_F12) {
            translated = (keycode - KeyEvent.KEYCODE_F1) + VK_F1;
        }
        // Pocketop: 본가 8974dcda. 없으면 배열 표가 있는 키보드에서는 스캔코드로도 찾지 않아 버려진다
        else if (keycode >= KeyEvent.KEYCODE_F13 &&
                 keycode <= KeyEvent.KEYCODE_F24) {
            translated = (keycode - KeyEvent.KEYCODE_F13) + VK_F13;
        }
        else {
            switch (keycode) {
            case KeyEvent.KEYCODE_ALT_LEFT:
                translated = 0xA4;
                break;

            case KeyEvent.KEYCODE_ALT_RIGHT:
                translated = 0xA5;
                break;
                
            case KeyEvent.KEYCODE_BACKSLASH:
                translated = 0xdc;
                break;
                
            case KeyEvent.KEYCODE_CAPS_LOCK:
                translated = VK_CAPS_LOCK;
                break;
                
            case KeyEvent.KEYCODE_CLEAR:
                translated = VK_CLEAR;
                break;
                
            case KeyEvent.KEYCODE_COMMA:
                translated = 0xbc;
                break;
                
            case KeyEvent.KEYCODE_CTRL_LEFT:
                translated = 0xA2;
                break;

            case KeyEvent.KEYCODE_CTRL_RIGHT:
                translated = 0xA3;
                break;
                
            case KeyEvent.KEYCODE_DEL:
                translated = VK_BACK_SPACE;
                break;
                
            case KeyEvent.KEYCODE_ENTER:
            // Pocketop: Windows 에서는 숫자판 Enter 도 VK_RETURN 이다. 확장 키 표시로 갈리고, 그 표시는 StreamKeys 가 붙인다
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
                translated = 0x0d;
                break;

            case KeyEvent.KEYCODE_PLUS:
            case KeyEvent.KEYCODE_EQUALS:
                translated = 0xbb;
                break;
                
            case KeyEvent.KEYCODE_ESCAPE:
                translated = VK_ESCAPE;
                break;
                
            case KeyEvent.KEYCODE_FORWARD_DEL:
                translated = 0x2e;
                break;
                
            case KeyEvent.KEYCODE_INSERT:
                translated = 0x2d;
                break;
                
            case KeyEvent.KEYCODE_LEFT_BRACKET:
                translated = 0xdb;
                break;

            case KeyEvent.KEYCODE_META_LEFT:
                translated = 0x5b;
                break;

            case KeyEvent.KEYCODE_META_RIGHT:
                translated = 0x5c;
                break;

            case KeyEvent.KEYCODE_MENU:
                translated = 0x5d;
                break;

            case KeyEvent.KEYCODE_MINUS:
                translated = 0xbd;
                break;
                
            case KeyEvent.KEYCODE_MOVE_END:
                translated = VK_END;
                break;
                
            case KeyEvent.KEYCODE_MOVE_HOME:
                translated = VK_HOME;
                break;
                
            case KeyEvent.KEYCODE_NUM_LOCK:
                translated = VK_NUM_LOCK;
                break;
                
            case KeyEvent.KEYCODE_PAGE_DOWN:
                translated = VK_PAGE_DOWN;
                break;
                
            case KeyEvent.KEYCODE_PAGE_UP:
                translated = VK_PAGE_UP;
                break;
                
            case KeyEvent.KEYCODE_PERIOD:
                translated = 0xbe;
                break;
                
            case KeyEvent.KEYCODE_RIGHT_BRACKET:
                translated = 0xdd;
                break;
                
            case KeyEvent.KEYCODE_SCROLL_LOCK:
                translated = VK_SCROLL_LOCK;
                break;
                
            case KeyEvent.KEYCODE_SEMICOLON:
                translated = 0xba;
                break;
                
            case KeyEvent.KEYCODE_SHIFT_LEFT:
                translated = 0xA0;
                break;

            case KeyEvent.KEYCODE_SHIFT_RIGHT:
                translated = 0xA1;
                break;
                
            case KeyEvent.KEYCODE_SLASH:
                translated = 0xbf;
                break;
                
            case KeyEvent.KEYCODE_SPACE:
                translated = VK_SPACE;
                break;
                
            // Pocketop: 본가 PR #1618 (SYSRQ)·8974dcda (SCREENSHOT)
            case KeyEvent.KEYCODE_SYSRQ:
            case KeyEvent.KEYCODE_SCREENSHOT:
                // Android defines SYSRQ as SysRq/PrntScrn
                translated = VK_SNAPSHOT;
                break;
                
            case KeyEvent.KEYCODE_TAB:
                translated = VK_TAB;
                break;
                
            case KeyEvent.KEYCODE_DPAD_LEFT:
                translated = VK_LEFT;
                break;
                
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                translated = VK_RIGHT;
                break;
                
            case KeyEvent.KEYCODE_DPAD_UP:
                translated = VK_UP;
                break;
                
            case KeyEvent.KEYCODE_DPAD_DOWN:
                translated = VK_DOWN;
                break;
                
            case KeyEvent.KEYCODE_GRAVE:
                translated = VK_BACK_QUOTE;
                break;
                
            case KeyEvent.KEYCODE_APOSTROPHE:
                translated = 0xde;
                break;
                
            case KeyEvent.KEYCODE_BREAK:
                translated = VK_PAUSE;
                break;

            case KeyEvent.KEYCODE_NUMPAD_DIVIDE:
                translated = 0x6F;
                break;

            case KeyEvent.KEYCODE_NUMPAD_MULTIPLY:
                translated = 0x6A;
                break;

            case KeyEvent.KEYCODE_NUMPAD_SUBTRACT:
                translated = 0x6D;
                break;

            case KeyEvent.KEYCODE_NUMPAD_ADD:
                translated = 0x6B;
                break;

            case KeyEvent.KEYCODE_NUMPAD_DOT:
                translated = 0x6E;
                break;

            // Pocketop: VK_SEPARATOR. 본가 moonlight-qt·moonlight-ios 와 같은 값
            case KeyEvent.KEYCODE_NUMPAD_COMMA:
                translated = 0x6C;
                break;

            // Pocketop: 본가 8974dcda
            case KeyEvent.KEYCODE_PRINT:
                translated = 0x2A;
                break;

            default:
                translated = 0;
            }
        }

        if (translated == 0) {
            // Do not translate with scan code if we have a normalized mapping
            if (hasNormalizedMapping(keycode, deviceId)) {
                return 0;
            }

            // Fall back to scancode translation
            translated = KeyMapper.getWindowsKeyCode(scancode);
            if (translated < 0) {
                return 0;
            }
        }

        return (short) ((KEY_PREFIX << 8) | translated);
    }

    @Override
    public void onInputDeviceAdded(int index) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            InputDevice device = InputDevice.getDevice(index);
            if (device != null && device.getKeyboardType() == InputDevice.KEYBOARD_TYPE_ALPHABETIC) {
                keyboardMappings.put(index, new KeyboardMapping(device));
            }
        }
    }

    @Override
    public void onInputDeviceRemoved(int index) {
        keyboardMappings.remove(index);
    }

    @Override
    public void onInputDeviceChanged(int index) {
        keyboardMappings.remove(index);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            InputDevice device = InputDevice.getDevice(index);
            if (device != null && device.getKeyboardType() == InputDevice.KEYBOARD_TYPE_ALPHABETIC) {
                keyboardMappings.set(index, new KeyboardMapping(device));
            }
        }
    }
}
