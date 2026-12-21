package io.github.gjaku1031.pocketop.input;

import android.view.KeyEvent;

/**
 * 키 하나의 값. 키를 받는 쪽({@code PocketopActivity.keyIn})은 이것만 본다: 안드로이드가 준 {@link KeyEvent} 든 다른 길로 읽은 키든
 * 같은 값으로 옮겨 담으면 같은 풀이를 지난다. 판단은 하지 않는다.
 *
 * @param code        안드로이드 키코드 ({@code KeyEvent.KEYCODE_*})
 * @param scan        물리 키의 스캔코드 (리눅스 evdev 의 키 번호). 없으면 0
 * @param device      키를 낸 장치의 번호 ({@code KeyEvent.getDeviceId}). 화면 내비게이션 바 같은 가상 키보드는 {@link #VIRTUAL_KEYBOARD}
 * @param action      {@code KeyEvent.ACTION_DOWN}·{@code ACTION_UP}·{@code ACTION_MULTIPLE}
 * @param repeat      누른 채 반복된 횟수 (처음 누름은 0)
 * @param modifier    그 자체가 수식키인 키 ({@code KeyEvent.isModifierKey})
 * @param mouseSource 마우스 장치가 만든 키 (옆 버튼의 BACK·FORWARD)
 * @param eventTime   키가 들어온 시각 (uptime ms)
 */
public record KeyStroke(int code, int scan, int device, int action, int repeat, boolean shift, boolean ctrl, boolean alt, boolean meta,
                        boolean modifier, boolean mouseSource, long eventTime) {
    /** {@code KeyCharacterMap.VIRTUAL_KEYBOARD} */
    public static final int VIRTUAL_KEYBOARD = -1;

    /**
     * 안드로이드 {@link KeyEvent} 에서 옮겨 담는다.
     *
     * @param e 안드로이드가 준 키
     * @return 같은 값의 키
     */
    public static KeyStroke of(KeyEvent e) {
        return new KeyStroke(e.getKeyCode(), e.getScanCode(), e.getDeviceId(), e.getAction(), e.getRepeatCount(),
                e.isShiftPressed(), e.isCtrlPressed(), e.isAltPressed(), e.isMetaPressed(), KeyEvent.isModifierKey(e.getKeyCode()),
                e.isFromSource(android.view.InputDevice.SOURCE_MOUSE) || e.isFromSource(android.view.InputDevice.SOURCE_MOUSE_RELATIVE),
                e.getEventTime());
    }

    /** @return 누름인가 ({@code ACTION_DOWN}) */
    public boolean down() { return action == KeyEvent.ACTION_DOWN; }
    /** @return 뗌인가 ({@code ACTION_UP}. {@code ACTION_MULTIPLE} 은 둘 다 아니다) */
    public boolean up() { return action == KeyEvent.ACTION_UP; }
    /** @return 가상 키보드(화면 내비게이션 바 등)가 낸 키인가 */
    public boolean virtualKeyboard() { return device == VIRTUAL_KEYBOARD; }
}
