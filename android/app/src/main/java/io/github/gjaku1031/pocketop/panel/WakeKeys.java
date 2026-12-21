package io.github.gjaku1031.pocketop.panel;

/**
 * 패널이 꺼진 동안의 입력 사건에서 "켜라" 는 뜻을 찾는다: 두 번 두드리기, 터치 칩이 스스로 내는 깨우기 키, 볼륨 위아래 동시, 전원 버튼.
 * 두드림의 잣대(누름 360ms, 사이 520ms, 끈 직후 350ms 는 세지 않음)와 두 방식(손가락이 그대로 오는 폰, 칩이 키로 바꿔 주는 폰)은 OpalDesk 의
 * {@code DoubleTapWakeDetector}·{@code VolumeKeyWakeDetector} 에서 옮겼다 (MIT, {@code docs/third-party.md}).
 * 안드로이드 클래스를 쓰지 않는다 (JVM 시험).
 */
final class WakeKeys {
    static final int EV_KEY = 1, EV_ABS = 3;
    static final int KEY_VOLUMEDOWN = 114, KEY_VOLUMEUP = 115, KEY_POWER = 116, KEY_WAKEUP = 143, BTN_TOUCH = 330;
    static final int ABS_MT_TRACKING_ID = 57;
    /** 끄려고 누른 손가락이 두드림으로 세어지지 않게 */
    static final long GRACE_MS = 350;
    static final long TAP_MS = 360, BETWEEN_MS = 520;

    private long armedAt;
    private boolean button, down, volumeUp, volumeDown;
    private long downAt;
    /** 앞 두드림이 끝난 때. 없으면 -1 */
    private long tapAt = -1;

    /**
     * 끈 직후부터 센다.
     *
     * @param now 지금 (ms)
     */
    void arm(long now) {
        armedAt = now;
        down = false;
        tapAt = -1;
    }

    /**
     * 입력 사건 하나.
     *
     * @param type  사건의 종류 ({@code EV_*})
     * @param code  키나 축
     * @param value 값
     * @param now   읽은 때 (ms)
     * @param touch 폰의 터치 화면에서 왔다
     * @return 켤 까닭, 아니면 null
     */
    PanelGuard.Why on(int type, int code, int value, long now, boolean touch) {
        if (type == EV_KEY && code == KEY_POWER && value == 1) return touch ? PanelGuard.Why.WAKE_KEY : PanelGuard.Why.POWER_KEY;
        if (type == EV_KEY && code == KEY_WAKEUP && value == 1) return PanelGuard.Why.WAKE_KEY;
        if (type == EV_KEY && (code == KEY_VOLUMEUP || code == KEY_VOLUMEDOWN)) {
            if (code == KEY_VOLUMEUP) volumeUp = value != 0; else volumeDown = value != 0;
            return volumeUp && volumeDown ? PanelGuard.Why.VOLUME_BOTH : null;
        }
        if (!touch) return null;
        if (type == EV_KEY && code == BTN_TOUCH) {
            button = true;
            return touch(value != 0, now);
        }
        // BTN_TOUCH 를 내는 폰에서는 손가락 번호를 보지 않는다: 같은 두드림을 두 번 세지 않게
        if (!button && type == EV_ABS && code == ABS_MT_TRACKING_ID) return touch(value >= 0, now);
        return null;
    }

    private PanelGuard.Why touch(boolean pressed, long now) {
        if (now - armedAt < GRACE_MS) return null;
        if (pressed) {
            if (!down) downAt = now;
            down = true;
            return null;
        }
        if (!down) return null;
        down = false;
        if (now - downAt > TAP_MS) {
            tapAt = -1;
            return null;
        }
        if (tapAt >= 0 && now - tapAt <= BETWEEN_MS) {
            tapAt = -1;
            return PanelGuard.Why.DOUBLE_TAP;
        }
        tapAt = now;
        return null;
    }
}
