package io.github.gjaku1031.pocketop.shellinput;

import android.view.MotionEvent;

import java.util.HashMap;
import java.util.Map;

/**
 * 입력 상주가 읽은 마우스 → 포인터 캡처로 받던 것과 같은 값 (ADR-0037): 이동량, 버튼 상태({@code MotionEvent.BUTTON_*}), 휠의 칸 수.
 * 받는 쪽은 {@code MouseController} 의 지금 입구다. 메인 스레드 전용.
 * <p>
 * <b>이동은 한 번에 받은 덩이만큼 하나로 모은다</b> ({@link #flush}): 메인 스레드가 밀려 여러 보고가 한꺼번에 오면 커서를 한 번만 옮긴다.
 * 안드로이드가 묶어 주던 것과 같은 뜻이라, 모인 보고 수와 첫 보고의 시각이 마우스 지연 재기({@code MouseLag})의 '묶인 사건' 이 된다.
 * 버튼이 바뀌거나 휠이 든 보고에서는 끊는다: 거기까지의 이동을 먼저 내고 그 자리에서 버튼을 바꾼다 (끌기의 시작과 끝 자리가 밀리지 않게).
 * <p>
 * 버튼은 안드로이드와 같이 푼다 (AOSP {@code CursorButtonAccumulator}): 옆 버튼은 BTN_SIDE·BTN_BACK 이 뒤로, BTN_EXTRA·BTN_FORWARD 가
 * 앞으로다. 옆 버튼이 만들던 BACK·FORWARD 키는 만들지 않는다: 지금 길에서도 먹고 버린다 ({@code KeyRoute}).
 * <p>
 * <b>휠은 한 칸이 1 이다</b> (위·오른쪽이 양수). 안드로이드는 휠을 빨리 돌리면 값을 키우지만 포인터 캡처 중에는 키우지 않는다
 * (안드로이드 13 부터, AOSP {@code CursorInputMapper} 의 FLAT_VELOCITY_CONTROL_PARAMS): 견줄 지금 길이 캡처라 여기도 키우지 않는다.
 * 안드로이드 16 부터는 고해상도 값(칸의 1/120)을 주는 휠이면 그 값을 쓴다 ({@code CursorScrollAccumulator}): 여기도 그 판에서만 쓴다.
 * 커널은 둘을 같은 보고에 담으므로 한쪽만 센다.
 */
public final class ShellMouse {
    /** linux/input-event-codes.h */
    static final int BTN_MOUSE = 0x110, BTN_LEFT = 0x110, BTN_RIGHT = 0x111, BTN_MIDDLE = 0x112, BTN_SIDE = 0x113, BTN_EXTRA = 0x114,
            BTN_FORWARD = 0x115, BTN_BACK = 0x116, BTN_MOUSE_END = 0x120;
    static final int REL_X = 0, REL_Y = 1, REL_HWHEEL = 6, REL_WHEEL = 8,
            REL_WHEEL_HI_RES = 11, REL_HWHEEL_HI_RES = 12;
    /** 고해상도 휠 값의 한 칸 */
    private static final float HI_RES_NOTCH = 120f;

    /** 낸 것이 가는 곳. 받지 않았으면(마우스 잡기가 꺼져 있다) false */
    public interface Out {
        /**
         * 이동과 그때의 버튼 상태를 낸다 (메인 스레드).
         *
         * @param eventNs  마지막 보고를 상주가 읽은 때 (단조 시계 ns)
         * @param oldestNs 모인 것 가운데 첫 보고를 읽은 때
         * @param samples  모인 보고 수 (이동이 없으면 0)
         * @param dx       가로로 움직인 양 (장치 단위, 오른쪽이 +)
         * @param dy       세로로 움직인 양 (장치 단위, 아래가 +)
         * @param buttons  눌린 버튼 비트 (evdev 버튼 번호 − BTN_MOUSE)
         * @return 받았으면 참, 마우스 잡기가 꺼져 있어 버렸으면 거짓
         */
        boolean move(long eventNs, long oldestNs, int samples, float dx, float dy, int buttons);
        /**
         * 휠을 낸다.
         *
         * @param vertical   세로 칸 수 (위가 +, 고해상도 휠이면 소수)
         * @param horizontal 가로 칸 수 (오른쪽이 +)
         * @return 받았으면 참, 아니면 거짓
         */
        boolean wheel(float vertical, float horizontal);
    }

    /**
     * 그 키 번호가 마우스 버튼인지 본다 (EV_KEY 는 키보드의 키와 마우스의 버튼이 같이 쓴다).
     *
     * @param code evdev 키 번호
     * @return BTN_MOUSE(0x110) 이상 0x120 미만이면 참
     */
    public static boolean button(int code) { return code >= BTN_MOUSE && code < BTN_MOUSE_END; }

    private final Out out;
    private final InputTally tally;
    /** 고해상도 휠 값을 쓴다 (안드로이드 16 부터 지금 길이 그렇다) */
    private final boolean hiRes;
    /** 장치마다 눌린 버튼 (evdev 의 버튼 번호 − {@link #BTN_MOUSE} 의 비트) */
    private final Map<Integer, Integer> held = new HashMap<>();
    /** 받는 쪽에 마지막으로 알린 버튼 상태 */
    private int sent;
    /** 지금 읽는 보고의 것 (묶음 끝이 오기 전) */
    private int reportX, reportY, reportWheel, reportHWheel, reportWheelFine, reportHWheelFine;
    private boolean reportButtons;
    /** 아직 내지 않고 모은 이동 */
    private int dx, dy, samples;
    private long oldestNs, newestNs;

    /**
     * 마우스 풀이를 만든다.
     *
     * @param out   낸 것이 가는 곳
     * @param tally 휠·버린 이동을 세는 곳
     * @param hiRes 고해상도 휠 값(칸의 1/120)을 쓴다: 안드로이드 16 부터만 참으로 준다
     */
    public ShellMouse(Out out, InputTally tally, boolean hiRes) {
        this.out = out;
        this.tally = tally;
        this.hiRes = hiRes;
    }

    /**
     * 이동·휠 하나를 받는다 (evdev 의 EV_REL). 묶음 끝({@link #report})까지 모은다.
     *
     * @param code  축 (REL_X·REL_Y·REL_WHEEL·REL_HWHEEL 과 고해상도 휠, 그 밖은 버린다)
     * @param value 움직인 양 (장치 단위)
     */
    public void rel(int code, int value) {
        switch (code) {
            case REL_X: reportX += value; break;
            case REL_Y: reportY += value; break;
            case REL_WHEEL: reportWheel += value; break;
            case REL_HWHEEL: reportHWheel += value; break;
            case REL_WHEEL_HI_RES: if (hiRes) reportWheelFine += value; break;
            case REL_HWHEEL_HI_RES: if (hiRes) reportHWheelFine += value; break;
            default: break;
        }
    }

    /**
     * 버튼 하나를 받는다 (evdev 의 EV_KEY 가운데 {@link #button(int)} 인 것).
     *
     * @param index 상주의 장치 번호
     * @param code  evdev 버튼 번호
     * @param value 0 이면 뗌, 아니면 누름
     */
    public void button(int index, int code, int value) {
        int bit = 1 << (code - BTN_MOUSE), was = held.getOrDefault(index, 0);
        held.put(index, value != 0 ? was | bit : was & ~bit);
        reportButtons = true;
    }

    /**
     * 보고 하나가 끝났다 (SYN_REPORT). 버튼이나 휠이 있으면 모은 이동과 함께 바로 내고, 이동만이면 {@link #flush} 까지 모은다.
     *
     * @param timeNs 상주가 읽은 때 (단조 시계 ns)
     */
    public void report(long timeNs) {
        float wheel = reportWheelFine != 0 ? reportWheelFine / HI_RES_NOTCH : reportWheel;
        float hwheel = reportHWheelFine != 0 ? reportHWheelFine / HI_RES_NOTCH : reportHWheel;
        boolean moved = reportX != 0 || reportY != 0, cut = reportButtons || wheel != 0 || hwheel != 0;
        if (moved) {
            if (samples++ == 0) oldestNs = timeNs;
            dx += reportX;
            dy += reportY;
        }
        // 키보드의 묶음 끝도 여기로 온다: 마우스의 것이 아니면 시각을 건드리지 않는다
        if (moved || cut) newestNs = timeNs;
        reportX = reportY = reportWheel = reportHWheel = reportWheelFine = reportHWheelFine = 0;
        reportButtons = false;
        if (!cut) return;
        emit();
        if (wheel != 0 || hwheel != 0) {
            tally.wheels++;
            if (!out.wheel(wheel, hwheel)) tally.mouseDropped++;
        }
    }

    /** 한 번에 받은 덩이를 다 읽었다: 모은 이동을 낸다 */
    public void flush() { if (samples > 0) emit(); }

    /**
     * 그 장치에 눌린 버튼을 뗀다 (장치가 빠짐).
     *
     * @param index 상주의 장치 번호
     * @param nowNs 뗌의 시각 (단조 시계 ns)
     */
    public void release(int index, long nowNs) {
        if (held.remove(index) == null) return;
        newestNs = nowNs;
        emit();
    }

    /**
     * 모든 마우스에 눌린 버튼을 뗀다 (연결이 끊김, 마우스 잡기를 끄기 직전). 읽다 만 보고와 모은 이동은 버린다.
     *
     * @param nowNs 뗌의 시각 (단조 시계 ns)
     */
    public void releaseAll(long nowNs) {
        held.clear();
        reportX = reportY = reportWheel = reportHWheel = reportWheelFine = reportHWheelFine = dx = dy = samples = 0;
        reportButtons = false;
        newestNs = nowNs;
        emit();
    }

    /**
     * 눌린 버튼이 있는지.
     *
     * @return 어느 장치든 눌러 둔 버튼이 있으면 참
     */
    public boolean anyDown() { return buttons() != 0; }

    /** 모은 이동과 지금 버튼 상태를 낸다. 이동도 없고 버튼도 그대로면 아무것도 */
    private void emit() {
        int buttons = buttons(), n = samples;
        if (n == 0 && buttons == sent) return;
        int x = dx, y = dy;
        long oldest = n == 0 ? newestNs : oldestNs;
        dx = dy = samples = 0;
        if (n > 0) {
            tally.moves++;
            tally.moveSamples += n;
        }
        if (buttons != sent) tally.buttons++;
        sent = buttons;
        if (!out.move(newestNs, oldest, n, x, y, buttons)) tally.mouseDropped++;
    }

    private int buttons() {
        int raw = 0;
        for (int b : held.values()) raw |= b;
        return (bit(raw, BTN_LEFT) ? MotionEvent.BUTTON_PRIMARY : 0) | (bit(raw, BTN_RIGHT) ? MotionEvent.BUTTON_SECONDARY : 0)
                | (bit(raw, BTN_MIDDLE) ? MotionEvent.BUTTON_TERTIARY : 0)
                | (bit(raw, BTN_SIDE) || bit(raw, BTN_BACK) ? MotionEvent.BUTTON_BACK : 0)
                | (bit(raw, BTN_EXTRA) || bit(raw, BTN_FORWARD) ? MotionEvent.BUTTON_FORWARD : 0);
    }

    private static boolean bit(int raw, int code) { return (raw & 1 << (code - BTN_MOUSE)) != 0; }
}
