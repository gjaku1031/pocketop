package io.github.gjaku1031.pocketop.shellinput;

import android.view.KeyEvent;

/**
 * 셸 길로 읽은 키 가운데 폰의 것 (ADR-0037, 이슈 #85 의 정한 것). 독점한 키보드의 키는 안드로이드가 보지 못하므로 앱이 돌려준다.
 * <ul>
 * <li>볼륨과 미디어: 공개 API 로 할 수 있어 앱이 한다 ({@code AudioManager}). 모니터 앱보다 폰이 먼저다.</li>
 * <li>전원·홈·밝기처럼 안드로이드가 어느 앱에도 주지 않고 스스로 하던 것: 공개 API 가 없어 입력 상주가 셸 권한으로 넣는다.</li>
 * </ul>
 * 나머지는 모니터 앱의 것이다. 상주는 {@link #returned} 인 키만 넣어 준다: 입력 문이 아무 키나 넣는 길이 되지 않게.
 */
final class PhoneKeys {
    private PhoneKeys() { }

    /** 볼륨: 앱이 {@code AudioManager} 로 바꾼다 */
    static boolean volume(int code) {
        return code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN || code == KeyEvent.KEYCODE_VOLUME_MUTE;
    }

    /** 미디어: 앱이 {@code AudioManager.dispatchMediaKeyEvent} 로 지금 재생 중인 폰 앱에 보낸다 */
    static boolean media(int code) {
        switch (code) {
            case KeyEvent.KEYCODE_MEDIA_PLAY: case KeyEvent.KEYCODE_MEDIA_PAUSE: case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
            case KeyEvent.KEYCODE_MEDIA_STOP: case KeyEvent.KEYCODE_MEDIA_NEXT: case KeyEvent.KEYCODE_MEDIA_PREVIOUS:
            case KeyEvent.KEYCODE_MEDIA_REWIND: case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD: case KeyEvent.KEYCODE_MEDIA_RECORD:
                return true;
            default: return false;
        }
    }

    /** 상주가 안드로이드에 넣는다: 시스템이 앱보다 먼저 가져가는 키뿐이라, 넣은 키가 Pocketop 의 창으로 되돌아오지 않는다 */
    static boolean returned(int code) {
        switch (code) {
            case KeyEvent.KEYCODE_POWER: case KeyEvent.KEYCODE_SLEEP: case KeyEvent.KEYCODE_WAKEUP:
            case KeyEvent.KEYCODE_HOME: case KeyEvent.KEYCODE_APP_SWITCH: case KeyEvent.KEYCODE_NOTIFICATION:
            case KeyEvent.KEYCODE_BRIGHTNESS_UP: case KeyEvent.KEYCODE_BRIGHTNESS_DOWN:
            case KeyEvent.KEYCODE_ASSIST: case KeyEvent.KEYCODE_VOICE_ASSIST:
                return true;
            default: return false;
        }
    }

    static boolean phone(int code) { return volume(code) || media(code) || returned(code); }
}
