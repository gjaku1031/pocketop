package io.github.gjaku1031.pocketop.input;

import android.view.InputDevice;
import android.view.KeyEvent;

import io.github.gjaku1031.pocketop.capability.Api;

/**
 * 키의 자리를 그 키보드의 배열로 풀기: 안드로이드 설정에서 고른 물리 키보드 배열을 따른다 (#30, #85).
 * '자리' 는 미국 배열에서 그 자리에 있는 키의 값이다 (독일어 배열의 Z 는 자리 {@link KeyEvent#KEYCODE_Y}).
 * 배열을 묻는 곳은 여기 하나다: 셸에서 읽은 스캔코드를 키로 푸는 쪽과 게스트에 넘길 배열을 알아내는 쪽이 같은 답을 쓴다.
 * 아무 스레드에서나 부른다.
 */
public final class KeyLocations {
    private KeyLocations() { }

    /** 그 descriptor 의 장치. 지금 붙어 있지 않으면 -1 */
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
     */
    public static int keyAt(int deviceId, int locationKeyCode) {
        if (!Api.android13()) return locationKeyCode;
        InputDevice d = InputDevice.getDevice(deviceId);
        int k = d == null ? KeyEvent.KEYCODE_UNKNOWN : d.getKeyCodeForKeyLocation(locationKeyCode);
        return k == KeyEvent.KEYCODE_UNKNOWN ? locationKeyCode : k;
    }
}
