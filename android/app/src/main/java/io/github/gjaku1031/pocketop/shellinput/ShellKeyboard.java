package io.github.gjaku1031.pocketop.shellinput;

import android.view.KeyEvent;

import io.github.gjaku1031.pocketop.evdev.EvdevKeys;
import io.github.gjaku1031.pocketop.input.KeyStroke;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 입력 상주가 읽은 키보드의 키 → 안드로이드가 주던 것과 같은 {@link KeyStroke} (ADR-0037). 안드로이드의 입력 계층이 하던 일 가운데
 * 앱에 필요한 것만 한다: 키 번호 풀기({@link EvdevKeys}와 키보드 배열 {@link Layout}), 수식키 상태, 길게 눌러 반복.
 * 안드로이드 쪽(시계·장치 찾기)은 port 뒤다 (JVM 시험). 메인 스레드 전용.
 * <p>
 * <b>수식키</b>: 모든 키보드에 눌린 것을 합친다 (안드로이드의 metaState 와 같다). 수식키 자신의 누름에는 그 키가 든 상태를,
 * 뗌에는 빠진 상태를 싣는다.
 * <p>
 * <b>반복</b>: 안드로이드는 장치의 커널 반복을 끄고 스스로 만든다 (AOSP {@code InputDispatcher}). 같은 규칙으로 만든다:
 * 마지막에 누른 키 하나만, 누른 때의 수식키로, 같은 장치의 어느 키든 떼면 멈춘다 (다른 장치의 뗌은 멈추지 않는다).
 * 반복을 쓰는 곳은 데스크탑의 한글 조합뿐이다 (스캔코드의 반복은 게스트가, 스트림 PC 의 반복은 PC 가 한다).
 * <p>
 * <b>뗌의 키코드는 누를 때 낸 것이다</b>: 누른 사이에 배열이 바뀌어도 같은 키가 떼어진다. 누른 적 없는 키의 뗌은 버린다
 * ({@link #release} 로 이미 뗀 키의 진짜 뗌). 어느 키인지는 로그에 남기지 않는다.
 */
public final class ShellKeyboard {
    /**
     * 키보드 배열: 미국 배열 자리의 키코드 → 그 장치의 배열에서 그 자리가 내는 키코드 ({@code input.KeyLocations.keyAt}).
     * 물을 때마다 시스템 서버를 다녀오므로 장치마다 자리별로 한 번만 묻고 기억한다. 배열이 바뀌면 {@link #layoutChanged}
     */
    public interface Layout {
        /**
         * 그 장치의 배열에서 그 자리가 내는 키코드를 묻는다 (메인 스레드, 시스템 서버를 다녀온다).
         *
         * @param deviceId        안드로이드의 장치 번호 (0 이상)
         * @param locationKeyCode 미국 배열에서 그 자리의 키코드
         * @return 그 장치의 배열이 내는 키코드
         */
        int keyAt(int deviceId, int locationKeyCode);
    }

    /** 반복의 시계: 한 번만 울리고, 울리면 주인이 {@link #repeat} 를 부른다. 다시 걸면 앞의 것은 없던 일이다 */
    public interface Timer {
        /**
         * 한 번 울릴 시계를 건다. 앞에 건 것은 지운다.
         *
         * @param delayMs 지금부터 울릴 때까지 (밀리초)
         */
        void set(long delayMs);
        /** 건 시계를 지운다. 걸린 것이 없어도 된다. */
        void cancel();
    }

    /** 낸 키가 가는 곳 */
    public interface Out {
        /**
         * 키 하나를 낸다 (메인 스레드).
         *
         * @param s 안드로이드에 넣을 키 (누름·뗌·반복, 수식키 상태 포함)
         */
        void key(KeyStroke s);
    }

    /** 안드로이드가 모르는 장치(이름표로 찾지 못함)에 주는 번호의 시작: 그 아래로 장치마다 하나. -1 은 가상 키보드다 */
    static final int UNKNOWN_DEVICE = -2;

    private static final class Device {
        /** 안드로이드의 장치 번호, 모르면 {@link #UNKNOWN_DEVICE} 아래 */
        final int id;
        /** 눌린 키: 키 번호 → 누를 때 낸 키코드. 누른 순서대로 */
        final Map<Integer, Integer> down = new LinkedHashMap<>();
        /** 물어 둔 배열: 자리의 키코드 → 이 장치가 내는 키코드 */
        final Map<Integer, Integer> layout = new HashMap<>();

        Device(int id) { this.id = id; }
    }

    private final Out out;
    private final Timer timer;
    private final Layout layout;
    private final InputTally tally;
    private final long repeatTimeoutMs, repeatDelayMs;
    /** 상주가 준 장치 번호 → 그 장치 */
    private final Map<Integer, Device> devices = new HashMap<>();
    /** 반복하는 키 (없으면 device 가 null): 마지막에 누른 것 */
    private Device repeatDevice;
    private int repeatScan, repeatCode, repeatCount;
    private boolean repeatShift, repeatCtrl, repeatAlt, repeatMeta;

    /**
     * 키보드 풀이를 만든다. 장치는 {@link #attach} 로 알린다.
     *
     * @param out             낸 키가 가는 곳
     * @param timer           반복의 시계
     * @param layout          장치의 키보드 배열을 묻는 곳
     * @param tally           누름·뗌·버린 키를 세는 곳
     * @param repeatTimeoutMs 누른 뒤 처음 반복까지 (밀리초, {@code ViewConfiguration.getKeyRepeatTimeout})
     * @param repeatDelayMs   반복 사이 (밀리초, {@code ViewConfiguration.getKeyRepeatDelay})
     */
    public ShellKeyboard(Out out, Timer timer, Layout layout, InputTally tally, long repeatTimeoutMs, long repeatDelayMs) {
        this.out = out;
        this.timer = timer;
        this.layout = layout;
        this.tally = tally;
        this.repeatTimeoutMs = repeatTimeoutMs;
        this.repeatDelayMs = repeatDelayMs;
    }

    /**
     * 상주가 그 장치를 독점했다. 같은 번호가 이미 있으면 갈아 끼운다.
     *
     * @param index    상주의 장치 번호
     * @param deviceId 안드로이드의 장치 번호, 찾지 못했으면 음수 (그러면 배열을 묻지 않고 미국 배열로 친다)
     */
    public void attach(int index, int deviceId) {
        devices.put(index, new Device(deviceId >= 0 ? deviceId : UNKNOWN_DEVICE - index));
    }

    /**
     * 키 하나를 받는다 (evdev 의 EV_KEY). 커널 반복(2)과 모르는 장치의 것은 버린다: 반복은 여기서 만든다.
     *
     * @param index  상주의 장치 번호 ({@link #attach} 로 알린 것)
     * @param scan   evdev 키 번호
     * @param value  1 누름, 0 뗌, 2 커널 반복
     * @param timeNs 상주가 읽은 때 (단조 시계 ns): 낸 키의 시각이 된다
     */
    public void key(int index, int scan, int value, long timeNs) {
        Device d = devices.get(index);
        // 커널 반복은 안드로이드가 꺼 둔다. 그래도 오면 버린다: 반복은 여기서 만든다
        if (d == null || value == 2) {
            tally.keyDropped++;
            return;
        }
        long ms = timeNs / 1_000_000L;
        if (value != 0) {
            int location = EvdevKeys.keyCode(scan);
            int code = location == KeyEvent.KEYCODE_UNKNOWN || d.id < 0 ? location
                    : d.layout.computeIfAbsent(location, l -> layout.keyAt(d.id, l));
            d.down.remove(scan);   // 뗌을 놓친 키를 다시 눌렀으면 새로 누른 것으로 (순서도 끝으로)
            d.down.put(scan, code);
            tally.keyDown++;
            // 반복을 먼저 건다: 받는 쪽이 이 누름으로 잡기를 끄며 떼면(release) 그때 멈춘다
            repeatDevice = d;
            repeatScan = scan;
            repeatCode = code;
            repeatCount = 0;
            repeatShift = pressed(KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.KEYCODE_SHIFT_RIGHT);
            repeatCtrl = pressed(KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.KEYCODE_CTRL_RIGHT);
            repeatAlt = pressed(KeyEvent.KEYCODE_ALT_LEFT, KeyEvent.KEYCODE_ALT_RIGHT);
            repeatMeta = pressed(KeyEvent.KEYCODE_META_LEFT, KeyEvent.KEYCODE_META_RIGHT);
            timer.set(repeatTimeoutMs);
            emit(d, scan, code, KeyEvent.ACTION_DOWN, 0, ms);
            return;
        }
        if (repeatDevice == d) stopRepeat();
        Integer code = d.down.remove(scan);
        if (code == null) {
            tally.keyDropped++;
            return;
        }
        tally.keyUp++;
        emit(d, scan, code, KeyEvent.ACTION_UP, 0, ms);
    }

    /** 키보드 배열이 바뀌었을 수 있다 (안드로이드 설정에서 배열을 고름): 다음 누름부터 다시 묻는다 */
    public void layoutChanged() { for (Device d : devices.values()) d.layout.clear(); }

    /**
     * 반복의 시계가 울렸다: 마지막에 누른 키를 한 번 더 낸다. 그 사이 키를 뗐으면 아무것도 하지 않는다.
     *
     * @param nowMs 지금 (uptime ms): 반복 사건의 시각이 된다
     */
    public void repeat(long nowMs) {
        Device d = repeatDevice;
        if (d == null) return;
        repeatCount++;
        tally.keyRepeat++;
        out.key(new KeyStroke(repeatCode, repeatScan, d.id, KeyEvent.ACTION_DOWN, repeatCount, repeatShift, repeatCtrl, repeatAlt, repeatMeta,
                EvdevKeys.modifier(repeatCode), false, nowMs));
        // 받는 쪽이 그 사이에 뗐을 수 있다 (잡기를 끄며 release)
        if (repeatDevice == d) timer.set(repeatDelayMs);
    }

    /**
     * 그 장치에 눌린 키를 모두 떼고 장치를 잊는다 (장치가 빠짐). 나중 누른 것부터: 수식키가 마지막에 떼어진다.
     *
     * @param index 상주의 장치 번호
     * @param nowMs 뗌 사건의 시각 (uptime ms)
     */
    public void release(int index, long nowMs) {
        Device d = devices.get(index);
        if (d == null) return;
        lift(d, nowMs);   // 잊기 전에: 뗌에 실을 수식키를 이 장치에서도 센다
        devices.remove(index);
    }

    /**
     * 모든 키보드에 눌린 키를 뗀다 (상주가 키보드를 놓음, 연결이 끊김, 잡기를 끄기 직전). 장치는 그대로 안다.
     *
     * @param nowMs 뗌 사건의 시각 (uptime ms)
     */
    public void releaseAll(long nowMs) {
        for (Device d : new ArrayList<>(devices.values())) lift(d, nowMs);
    }

    /** 장치를 모두 잊는다 (연결이 끊김). 눌린 키는 먼저 {@link #releaseAll} 로 뗀다 */
    public void forgetAll() {
        stopRepeat();
        devices.clear();
    }

    /**
     * 눌린 키가 있는지.
     *
     * @return 어느 장치든 눌러 둔 키가 있으면 참
     */
    public boolean anyDown() {
        for (Device d : devices.values()) if (!d.down.isEmpty()) return true;
        return false;
    }

    private void lift(Device d, long nowMs) {
        if (repeatDevice == d) stopRepeat();
        List<Integer> scans = new ArrayList<>(d.down.keySet());
        for (int i = scans.size() - 1; i >= 0; i--) {
            Integer code = d.down.remove(scans.get(i));
            // 받는 쪽이 뗌을 받다가 다시 이리로 들어와 먼저 뗐을 수 있다
            if (code == null) continue;
            tally.keyLifted++;
            emit(d, scans.get(i), code, KeyEvent.ACTION_UP, 0, nowMs);
        }
    }

    private void stopRepeat() {
        repeatDevice = null;
        timer.cancel();
    }

    private void emit(Device d, int scan, int code, int action, int repeat, long ms) {
        out.key(new KeyStroke(code, scan, d.id, action, repeat,
                pressed(KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.KEYCODE_SHIFT_RIGHT), pressed(KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.KEYCODE_CTRL_RIGHT),
                pressed(KeyEvent.KEYCODE_ALT_LEFT, KeyEvent.KEYCODE_ALT_RIGHT), pressed(KeyEvent.KEYCODE_META_LEFT, KeyEvent.KEYCODE_META_RIGHT),
                EvdevKeys.modifier(code), false, ms));
    }

    /** 어느 키보드에든 그 두 키 가운데 하나가 눌려 있나 */
    private boolean pressed(int left, int right) {
        for (Device d : devices.values()) for (int code : d.down.values()) if (code == left || code == right) return true;
        return false;
    }
}
