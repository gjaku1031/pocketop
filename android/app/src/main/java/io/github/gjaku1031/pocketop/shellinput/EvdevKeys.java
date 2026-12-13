package io.github.gjaku1031.pocketop.shellinput;

import android.view.KeyEvent;

/**
 * 리눅스 키 번호(evdev 의 code, 안드로이드가 스캔코드라 부르는 값) → 안드로이드 키코드 (ADR-0037).
 * 입력 상주가 읽은 키를 앱이 안드로이드가 주던 것과 같은 키코드로 풀어야 한/영·단축키·스트림 PC 의 키가 지금과 같다. 공개 API 에는 이 변환이 없다.
 * <p>
 * 표는 AOSP {@code frameworks/base/data/keyboards/Generic.kl} (android-13.0.0_r1, Apache-2.0, docs/third-party.md)의
 * {@code key <번호> <이름>} 줄 그대로다: 안드로이드가 제 키 표가 없는 키보드에 쓰는 기본 표다. 옮기지 않은 줄:
 * {@code FUNCTION} 깃발이 붙은 465~484, {@code key usage} 줄, 게임패드 버튼 256~318 (여는 장치는 키보드와 마우스뿐이고
 * 마우스 버튼은 {@link ShellMouse} 가 한다). 뒤 판에서 더해진 키(F13~F24 등)는 없다: 그런 키는 {@link KeyEvent#KEYCODE_UNKNOWN} 으로
 * 나가고, 스캔코드는 그대로 가므로 데스크탑에는 닿는다.
 * <p>
 * 값은 미국 배열의 자리다. 키보드 배열(글자 자리)은 앱이 {@code input.KeyLocations} 로 맞추고, 키보드마다 따로 있는 키 표
 * ({@code Vendor_….kl})는 따르지 못한다. 표를 다시 만들 때: 원본에서
 * {@code awk '$1=="key" && NF==3 && $3 !~ /^BUTTON_/'} 로 줄을 고른다.
 */
public final class EvdevKeys {
    private static final int[] CODES = new int[584];

    private EvdevKeys() { }

    /** 그 키 번호의 안드로이드 키코드. 표에 없으면 {@link KeyEvent#KEYCODE_UNKNOWN} */
    public static int keyCode(int scan) { return scan >= 0 && scan < CODES.length ? CODES[scan] : KeyEvent.KEYCODE_UNKNOWN; }

    /** 그 안드로이드 키코드를 내는 키 번호 가운데 첫 것. 없으면 0 */
    public static int scan(int keyCode) {
        for (int n = 1; n < CODES.length; n++) if (CODES[n] == keyCode) return n;
        return 0;
    }

    /** 표에 든 키 번호의 수 (시험이 원본의 줄 수와 견준다) */
    static int size() {
        int n = 0;
        for (int c : CODES) if (c != KeyEvent.KEYCODE_UNKNOWN) n++;
        return n;
    }

    /** 그 자체가 수식키인 키. {@code KeyEvent.isModifierKey} 와 같은 목록이다 (JVM 시험의 그 함수는 껍데기라 여기에 둔다) */
    public static boolean modifier(int keyCode) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_SHIFT_LEFT: case KeyEvent.KEYCODE_SHIFT_RIGHT:
            case KeyEvent.KEYCODE_ALT_LEFT: case KeyEvent.KEYCODE_ALT_RIGHT:
            case KeyEvent.KEYCODE_CTRL_LEFT: case KeyEvent.KEYCODE_CTRL_RIGHT:
            case KeyEvent.KEYCODE_META_LEFT: case KeyEvent.KEYCODE_META_RIGHT:
            case KeyEvent.KEYCODE_SYM: case KeyEvent.KEYCODE_NUM: case KeyEvent.KEYCODE_FUNCTION:
                return true;
            default:
                return false;
        }
    }

    private static void k(int scan, int keyCode) { CODES[scan] = keyCode; }

    static {
        k(1, KeyEvent.KEYCODE_ESCAPE); k(2, KeyEvent.KEYCODE_1); k(3, KeyEvent.KEYCODE_2);
        k(4, KeyEvent.KEYCODE_3); k(5, KeyEvent.KEYCODE_4); k(6, KeyEvent.KEYCODE_5);
        k(7, KeyEvent.KEYCODE_6); k(8, KeyEvent.KEYCODE_7); k(9, KeyEvent.KEYCODE_8);
        k(10, KeyEvent.KEYCODE_9); k(11, KeyEvent.KEYCODE_0); k(12, KeyEvent.KEYCODE_MINUS);
        k(13, KeyEvent.KEYCODE_EQUALS); k(14, KeyEvent.KEYCODE_DEL); k(15, KeyEvent.KEYCODE_TAB);
        k(16, KeyEvent.KEYCODE_Q); k(17, KeyEvent.KEYCODE_W); k(18, KeyEvent.KEYCODE_E);
        k(19, KeyEvent.KEYCODE_R); k(20, KeyEvent.KEYCODE_T); k(21, KeyEvent.KEYCODE_Y);
        k(22, KeyEvent.KEYCODE_U); k(23, KeyEvent.KEYCODE_I); k(24, KeyEvent.KEYCODE_O);
        k(25, KeyEvent.KEYCODE_P); k(26, KeyEvent.KEYCODE_LEFT_BRACKET); k(27, KeyEvent.KEYCODE_RIGHT_BRACKET);
        k(28, KeyEvent.KEYCODE_ENTER); k(29, KeyEvent.KEYCODE_CTRL_LEFT); k(30, KeyEvent.KEYCODE_A);
        k(31, KeyEvent.KEYCODE_S); k(32, KeyEvent.KEYCODE_D); k(33, KeyEvent.KEYCODE_F);
        k(34, KeyEvent.KEYCODE_G); k(35, KeyEvent.KEYCODE_H); k(36, KeyEvent.KEYCODE_J);
        k(37, KeyEvent.KEYCODE_K); k(38, KeyEvent.KEYCODE_L); k(39, KeyEvent.KEYCODE_SEMICOLON);
        k(40, KeyEvent.KEYCODE_APOSTROPHE); k(41, KeyEvent.KEYCODE_GRAVE); k(42, KeyEvent.KEYCODE_SHIFT_LEFT);
        k(43, KeyEvent.KEYCODE_BACKSLASH); k(44, KeyEvent.KEYCODE_Z); k(45, KeyEvent.KEYCODE_X);
        k(46, KeyEvent.KEYCODE_C); k(47, KeyEvent.KEYCODE_V); k(48, KeyEvent.KEYCODE_B);
        k(49, KeyEvent.KEYCODE_N); k(50, KeyEvent.KEYCODE_M); k(51, KeyEvent.KEYCODE_COMMA);
        k(52, KeyEvent.KEYCODE_PERIOD); k(53, KeyEvent.KEYCODE_SLASH); k(54, KeyEvent.KEYCODE_SHIFT_RIGHT);
        k(55, KeyEvent.KEYCODE_NUMPAD_MULTIPLY); k(56, KeyEvent.KEYCODE_ALT_LEFT); k(57, KeyEvent.KEYCODE_SPACE);
        k(58, KeyEvent.KEYCODE_CAPS_LOCK); k(59, KeyEvent.KEYCODE_F1); k(60, KeyEvent.KEYCODE_F2);
        k(61, KeyEvent.KEYCODE_F3); k(62, KeyEvent.KEYCODE_F4); k(63, KeyEvent.KEYCODE_F5);
        k(64, KeyEvent.KEYCODE_F6); k(65, KeyEvent.KEYCODE_F7); k(66, KeyEvent.KEYCODE_F8);
        k(67, KeyEvent.KEYCODE_F9); k(68, KeyEvent.KEYCODE_F10); k(69, KeyEvent.KEYCODE_NUM_LOCK);
        k(70, KeyEvent.KEYCODE_SCROLL_LOCK); k(71, KeyEvent.KEYCODE_NUMPAD_7); k(72, KeyEvent.KEYCODE_NUMPAD_8);
        k(73, KeyEvent.KEYCODE_NUMPAD_9); k(74, KeyEvent.KEYCODE_NUMPAD_SUBTRACT); k(75, KeyEvent.KEYCODE_NUMPAD_4);
        k(76, KeyEvent.KEYCODE_NUMPAD_5); k(77, KeyEvent.KEYCODE_NUMPAD_6); k(78, KeyEvent.KEYCODE_NUMPAD_ADD);
        k(79, KeyEvent.KEYCODE_NUMPAD_1); k(80, KeyEvent.KEYCODE_NUMPAD_2); k(81, KeyEvent.KEYCODE_NUMPAD_3);
        k(82, KeyEvent.KEYCODE_NUMPAD_0); k(83, KeyEvent.KEYCODE_NUMPAD_DOT); k(85, KeyEvent.KEYCODE_ZENKAKU_HANKAKU);
        k(86, KeyEvent.KEYCODE_BACKSLASH); k(87, KeyEvent.KEYCODE_F11); k(88, KeyEvent.KEYCODE_F12);
        k(89, KeyEvent.KEYCODE_RO); k(92, KeyEvent.KEYCODE_HENKAN); k(93, KeyEvent.KEYCODE_KATAKANA_HIRAGANA);
        k(94, KeyEvent.KEYCODE_MUHENKAN); k(95, KeyEvent.KEYCODE_NUMPAD_COMMA); k(96, KeyEvent.KEYCODE_NUMPAD_ENTER);
        k(97, KeyEvent.KEYCODE_CTRL_RIGHT); k(98, KeyEvent.KEYCODE_NUMPAD_DIVIDE); k(99, KeyEvent.KEYCODE_SYSRQ);
        k(100, KeyEvent.KEYCODE_ALT_RIGHT); k(102, KeyEvent.KEYCODE_MOVE_HOME); k(103, KeyEvent.KEYCODE_DPAD_UP);
        k(104, KeyEvent.KEYCODE_PAGE_UP); k(105, KeyEvent.KEYCODE_DPAD_LEFT); k(106, KeyEvent.KEYCODE_DPAD_RIGHT);
        k(107, KeyEvent.KEYCODE_MOVE_END); k(108, KeyEvent.KEYCODE_DPAD_DOWN); k(109, KeyEvent.KEYCODE_PAGE_DOWN);
        k(110, KeyEvent.KEYCODE_INSERT); k(111, KeyEvent.KEYCODE_FORWARD_DEL); k(113, KeyEvent.KEYCODE_VOLUME_MUTE);
        k(114, KeyEvent.KEYCODE_VOLUME_DOWN); k(115, KeyEvent.KEYCODE_VOLUME_UP); k(116, KeyEvent.KEYCODE_POWER);
        k(117, KeyEvent.KEYCODE_NUMPAD_EQUALS); k(119, KeyEvent.KEYCODE_BREAK); k(121, KeyEvent.KEYCODE_NUMPAD_COMMA);
        k(122, KeyEvent.KEYCODE_KANA); k(123, KeyEvent.KEYCODE_EISU); k(124, KeyEvent.KEYCODE_YEN);
        k(125, KeyEvent.KEYCODE_META_LEFT); k(126, KeyEvent.KEYCODE_META_RIGHT); k(127, KeyEvent.KEYCODE_MENU);
        k(128, KeyEvent.KEYCODE_MEDIA_STOP); k(133, KeyEvent.KEYCODE_COPY); k(135, KeyEvent.KEYCODE_PASTE);
        k(137, KeyEvent.KEYCODE_CUT); k(139, KeyEvent.KEYCODE_MENU); k(140, KeyEvent.KEYCODE_CALCULATOR);
        k(142, KeyEvent.KEYCODE_SLEEP); k(143, KeyEvent.KEYCODE_WAKEUP); k(150, KeyEvent.KEYCODE_EXPLORER);
        k(152, KeyEvent.KEYCODE_POWER); k(155, KeyEvent.KEYCODE_ENVELOPE); k(156, KeyEvent.KEYCODE_BOOKMARK);
        k(158, KeyEvent.KEYCODE_BACK); k(159, KeyEvent.KEYCODE_FORWARD); k(160, KeyEvent.KEYCODE_MEDIA_CLOSE);
        k(161, KeyEvent.KEYCODE_MEDIA_EJECT); k(162, KeyEvent.KEYCODE_MEDIA_EJECT); k(163, KeyEvent.KEYCODE_MEDIA_NEXT);
        k(164, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE); k(165, KeyEvent.KEYCODE_MEDIA_PREVIOUS); k(166, KeyEvent.KEYCODE_MEDIA_STOP);
        k(167, KeyEvent.KEYCODE_MEDIA_RECORD); k(168, KeyEvent.KEYCODE_MEDIA_REWIND); k(169, KeyEvent.KEYCODE_CALL);
        k(171, KeyEvent.KEYCODE_MUSIC); k(172, KeyEvent.KEYCODE_HOME); k(173, KeyEvent.KEYCODE_REFRESH);
        k(177, KeyEvent.KEYCODE_PAGE_UP); k(178, KeyEvent.KEYCODE_PAGE_DOWN); k(179, KeyEvent.KEYCODE_NUMPAD_LEFT_PAREN);
        k(180, KeyEvent.KEYCODE_NUMPAD_RIGHT_PAREN); k(200, KeyEvent.KEYCODE_MEDIA_PLAY); k(201, KeyEvent.KEYCODE_MEDIA_PAUSE);
        k(204, KeyEvent.KEYCODE_NOTIFICATION); k(207, KeyEvent.KEYCODE_MEDIA_PLAY); k(208, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD);
        k(212, KeyEvent.KEYCODE_CAMERA); k(213, KeyEvent.KEYCODE_MUSIC); k(215, KeyEvent.KEYCODE_ENVELOPE);
        k(217, KeyEvent.KEYCODE_SEARCH); k(224, KeyEvent.KEYCODE_BRIGHTNESS_DOWN); k(225, KeyEvent.KEYCODE_BRIGHTNESS_UP);
        k(226, KeyEvent.KEYCODE_HEADSETHOOK); k(353, KeyEvent.KEYCODE_DPAD_CENTER); k(362, KeyEvent.KEYCODE_GUIDE);
        k(366, KeyEvent.KEYCODE_DVR); k(370, KeyEvent.KEYCODE_CAPTIONS); k(377, KeyEvent.KEYCODE_TV);
        k(397, KeyEvent.KEYCODE_CALENDAR); k(398, KeyEvent.KEYCODE_PROG_RED); k(399, KeyEvent.KEYCODE_PROG_GREEN);
        k(400, KeyEvent.KEYCODE_PROG_YELLOW); k(401, KeyEvent.KEYCODE_PROG_BLUE); k(402, KeyEvent.KEYCODE_CHANNEL_UP);
        k(403, KeyEvent.KEYCODE_CHANNEL_DOWN); k(405, KeyEvent.KEYCODE_LAST_CHANNEL); k(429, KeyEvent.KEYCODE_CONTACTS);
        k(464, KeyEvent.KEYCODE_FUNCTION); k(522, KeyEvent.KEYCODE_STAR); k(523, KeyEvent.KEYCODE_POUND);
        k(580, KeyEvent.KEYCODE_APP_SWITCH); k(582, KeyEvent.KEYCODE_VOICE_ASSIST); k(583, KeyEvent.KEYCODE_ASSIST);
    }
}
