package io.github.gjaku1031.pocketop.shellinput;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * 입력 문의 앱 쪽 (ADR-0037, 상주의 {@link InputRelay} 의 짝): 상주가 보낸 것을 풀어 키보드·마우스 풀이
 * ({@link ShellKeyboard}·{@link ShellMouse})로 넘기고, 무엇을 쥘지 상주에 말한다. 소켓과 스레드는 {@link InputLink},
 * 안드로이드 쪽은 {@link ShellInput} 이다: 여기는 판단만 한다 (JVM 시험). 메인 스레드 전용.
 * <p>
 * <b>놓은 장치에서 늦게 온 사건은 버린다.</b> 놓으라고 한 뒤에도 그 전에 읽힌 사건이 날아온다. 그것을 그대로 넘기면 폰 터미널을 연 뒤의
 * 키가 모니터 앱에 들어간다. 놓으라고 한 장치는 상주가 빠졌다고 알릴 때까지 없는 것으로 친다 (상주는 독점한 장치를 놓을 때마다
 * 빠졌다고 알린다). 눌러 둔 키와 버튼은 놓으라고 하기 전에 뗀다.
 * <p>
 * 글자판과 마우스가 한 장치면 키보드로 친다 (상주와 같다): 마우스만 놓아도 그 장치는 쥔 채라 이동이 계속 온다.
 * 그것은 받는 쪽이 마우스 잡기를 보고 버린다.
 */
public final class InputClient implements InputWire.Sink {
    /** 상주에 보내는 길 ({@link InputLink#send}). 연결이 없을 때는 부르지 않는다 */
    public interface Wire {
        void send(byte[] bytes);
    }

    /** 안드로이드가 그 이름표로 아는 장치의 번호. 모르면 음수 ({@code input.KeyLocations.deviceFor}) */
    public interface Devices {
        int deviceFor(String descriptor);
    }

    /**
     * 상주가 알린 것이 바뀜을 듣는 쪽 (입력 잡기 module). 값은 {@link #state}·{@link #seesKeyboard}·{@link #holdsKeyboard} 로 읽는다.
     * 받는 쪽의 말({@link #want})로 바뀐 것은 알리지 않는다: 말한 쪽이 안다
     */
    public interface Listener {
        void relayChanged(Chord chord);
    }

    /** 사용자가 놓고 잡는 단축키(Ctrl+Alt+Shift+K)로 키보드를 어떻게 했나. 앱의 말이나 끊김으로 바뀐 상태는 {@link #NONE} 이다 */
    public enum Chord { NONE, RELEASED, GRABBED }

    private static final class Device {
        final int kind;
        /** 놓으라고 했다: 상주가 빠졌다고 알릴 때까지 이 장치의 사건을 버린다 */
        boolean let;
        /** 지금 읽는 보고에 이동이 있었다 (걸린 시간을 보고마다 한 번 센다) */
        boolean moved;

        Device(int kind) { this.kind = kind; }

        boolean keyboard() { return (kind & InputWire.KEYBOARD) != 0; }
    }

    private final Wire wire;
    private final Devices lookup;
    private final ShellKeyboard keyboard;
    private final ShellMouse mouse;
    private final InputTally tally;
    private final LongSupplier nanos;
    private final Listener listener;
    private final Map<Integer, Device> devices = new HashMap<>();
    private InputWire.Decoder decoder = new InputWire.Decoder();
    private boolean connected;
    /** 받는 쪽이 바라는 종류와 상주에 마지막으로 말한 종류 ({@link InputWire#HOLD} 의 비트, 0 = 놓아라) */
    private int wanted, told;
    /** 상주가 알린 상태 */
    private int state = InputWire.IDLE, open;
    /** 지금 푸는 덩이를 연결이 받은 때와 메인 스레드가 풀기 시작한 때 */
    private long rxNs, nowNs;
    /** 듣는 쪽에 알릴 것이 있다 (덩이를 다 푼 뒤 한 번만 알린다) */
    private boolean dirty;
    /** 상주가 알린 단축키 횟수 (이 연결에서 아직 모르면 -1)와, 아직 알리지 않은 단축키 */
    private int chords = -1;
    private Chord chord = Chord.NONE;
    private Runnable onCounts;

    /** @param nanos 단조 시계 ({@code System.nanoTime}: 상주의 사건 시각, uptime ms 와 같은 시계다) */
    public InputClient(Wire wire, Devices lookup, ShellKeyboard keyboard, ShellMouse mouse, InputTally tally, LongSupplier nanos, Listener listener) {
        this.wire = wire;
        this.lookup = lookup;
        this.keyboard = keyboard;
        this.mouse = mouse;
        this.tally = tally;
        this.nanos = nanos;
        this.listener = listener;
    }

    // ================= 읽기 =================
    public boolean connected() { return connected; }

    /** 상주가 알린 상태 ({@link InputWire#IDLE}·{@link InputWire#HOLDING}·{@link InputWire#WATCHING}). 연결이 없으면 쉼 */
    public int state() { return state; }

    /**
     * 상주가 키보드를 보고 있다 (쥐었거나, 단축키로 놓고 지켜본다): Ctrl+Alt+Shift+K 는 상주가 보고 상태로 알린다.
     * 열린 장치 가운데 마우스가 아닌 것이 있을 때만이다: 키보드를 하나도 열지 못했으면 그 단축키를 볼 것이 없다
     */
    public boolean seesKeyboard() {
        boolean asked = state == InputWire.WATCHING || (state == InputWire.HOLDING && (told & (InputWire.KEYBOARD | InputWire.WATCH_KEYBOARD)) != 0);
        int mice = 0;
        for (Device d : devices.values()) if (!d.keyboard()) mice++;
        return asked && open > mice;
    }

    /** 상주가 키보드를 독점해 그 키가 이 길로 온다 */
    public boolean holdsKeyboard() {
        if (state != InputWire.HOLDING) return false;
        for (Device d : devices.values()) if (d.keyboard() && !d.let) return true;
        return false;
    }

    /** 눌러 둔 키나 버튼이 있다 */
    public boolean anyDown() { return keyboard.anyDown() || mouse.anyDown(); }

    // ================= 받는 쪽의 말 =================
    /**
     * 그 종류를 쥐어 달라 ({@link InputWire#HOLD} 의 비트, 0 = 모두 놓아라). 연결이 없으면 적어 두었다가 붙을 때 말한다. 같은 말은
     * 되풀이하지 않는다. 지켜보던 키보드를 쥐려면 놓으라고 한 뒤에 말한다: 그래야 상주가 쥔다 (멈춘 앱이 사용자의 단축키를 뒤집지 못하게)
     */
    public void want(int kinds) {
        wanted = kinds;
        if (!connected) return;
        boolean regrab = (kinds & InputWire.KEYBOARD) != 0 && state == InputWire.WATCHING;
        if (told != 0 && (kinds == 0 || regrab)) {
            let(0);
            send(InputWire.RELEASE);
            told = 0;
            // 상주는 이 말로 쉰다: 그 전에 보낸 상태가 늦게 오면 그때 다시 맞춘다
            state = InputWire.IDLE;
            open = 0;
        }
        if (kinds == 0 || kinds == told) return;
        let(kinds);
        send(InputWire.HOLD, (byte) kinds);
        told = kinds;
        if ((kinds & InputWire.WATCH_KEYBOARD) != 0) state = InputWire.WATCHING;   // 상주가 곧 그렇게 알린다
    }

    /** 이 길로 눌러 둔 그 종류의 키·버튼을 지금 뗀다. 받는 쪽이 잡기를 끄기 전에 부른다: 끈 뒤의 뗌은 모니터 앱에 닿지 않는다 */
    public void lift(int kinds) {
        if ((kinds & InputWire.KEYBOARD) != 0) keyboard.releaseAll(nowMs());
        if ((kinds & InputWire.MOUSE) != 0) mouse.releaseAll(nanos.getAsLong());
    }

    /** 살아 있다고 말한다. 메인 스레드의 시계가 1초마다 부른다: 메인이 멈추면 이 말도 멈춰 상주가 놓는다 */
    public void alive() { if (connected) send(InputWire.ALIVE); }

    /** 상주의 누적 수를 묻는다. 답이 오면 then (연결이 없거나 끊기면 부르지 않는다) */
    public void askCounts(Runnable then) {
        if (!connected) return;
        onCounts = then;
        send(InputWire.TALLY);
    }

    /** 폰의 것인 키를 상주가 안드로이드에 넣게 한다 ({@link PhoneKeys#returned}). 연결이 없으면 false */
    public boolean phoneKey(int code, boolean down, int repeat) {
        if (!connected) return false;
        wire.send(InputWire.phoneKey(code, down, repeat));
        return true;
    }

    /** 상주를 끝낸다 (무선 디버깅이 꺼져 셸로 내릴 수 없을 때도 된다) */
    public void quit() { if (connected) send(InputWire.QUIT); }

    // ================= 연결 =================
    /** 문에 붙어 서로 확인을 마쳤다 */
    public void attached() {
        connected = true;
        decoder = new InputWire.Decoder();
        told = 0;
        chords = -1;
        if (wanted != 0) want(wanted);
        markDirty();
        flush();
    }

    /** 연결이 받은 덩이 하나를 푼다. rxNs = 연결이 받은 때. 형식이 어긋났으면 false: 부른 쪽이 끊는다 */
    public boolean bytes(byte[] b, int n, long rxNs) {
        this.rxNs = rxNs;
        nowNs = nanos.getAsLong();
        try {
            decoder.feed(b, 0, n, this);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    /** 와 있던 덩이를 다 풀었다: 모은 이동을 내고, 상태가 바뀌었으면 알린다 */
    public void flush() {
        mouse.flush();
        if (!dirty) return;
        dirty = false;
        Chord c = chord;
        chord = Chord.NONE;
        listener.relayChanged(c);
    }

    /** 연결이 끊겼다 (상주가 죽었거나 놓고 끊었다): 눌러 둔 것을 모두 떼고 잊는다. 입력은 안드로이드로 돌아간다 */
    public void detached() {
        if (!connected) return;
        connected = false;
        keyboard.releaseAll(nowMs());
        mouse.releaseAll(nanos.getAsLong());
        keyboard.forgetAll();
        devices.clear();
        told = 0;
        state = InputWire.IDLE;
        open = 0;
        onCounts = null;
        dirty = false;
        chord = Chord.NONE;
        listener.relayChanged(Chord.NONE);
    }

    // ================= 상주가 보낸 것 =================
    @Override public void event(int device, int type, int code, int value, long timeNs) {
        if (type == InputWire.EV_KEY) {
            if (value != 0) tally.rxKeyDown++;
            else tally.rxKeyUp++;
        } else if (type == InputWire.EV_REL) tally.rxRel++;
        else tally.rxSyn++;
        Device d = devices.get(device);
        if (d == null || d.let) {
            tally.late++;
            return;
        }
        if (type == InputWire.EV_KEY) {
            if (ShellMouse.button(code)) mouse.button(device, code, value);
            else {
                tally.keyToLink.add(rxNs - timeNs);
                tally.keyToMain.add(nowNs - rxNs);
                keyboard.key(device, code, value, timeNs);
            }
        } else if (type == InputWire.EV_REL) {
            if (code == ShellMouse.REL_X || code == ShellMouse.REL_Y) d.moved = true;
            mouse.rel(code, value);
        } else {
            if (d.moved) {
                d.moved = false;
                tally.moveToLink.add(rxNs - timeNs);
                tally.moveToMain.add(nowNs - rxNs);
            }
            mouse.report(timeNs);
        }
    }

    @Override public void state(int state, int open, int grabbed, int chords) {
        if (this.chords >= 0 && chords != this.chords) chord = state == InputWire.HOLDING ? Chord.GRABBED : Chord.RELEASED;
        this.chords = chords;
        boolean dropped = state == InputWire.WATCHING && this.state != InputWire.WATCHING;
        this.state = state;
        this.open = open;
        // 키보드를 놓았다 (거의 사용자의 단축키다): 키보드로 눌러 둔 키를 모두 뗀다 (단축키의 Ctrl·Alt·Shift 가 모니터 앱에 눌린 채 남지 않게)
        if (dropped) keyboard.releaseAll(nowMs());
        markDirty();
    }

    @Override public void device(int index, int kind, boolean present, String descriptor) {
        // 같은 번호가 다시 오면 앞의 장치는 빠진 것이다
        if (devices.remove(index) != null) {
            keyboard.release(index, nowMs());
            mouse.release(index, nanos.getAsLong());
        }
        if (present) {
            Device d = new Device(kind);
            devices.put(index, d);
            if (d.keyboard()) keyboard.attach(index, descriptor.isEmpty() ? -1 : lookup.deviceFor(descriptor));
        }
        markDirty();
    }

    @Override public void counts(int[] counts) {
        tally.relay(counts);
        Runnable then = onCounts;
        onCounts = null;
        if (then != null) then.run();
    }

    // ================= 안쪽 =================
    /** kinds 에 들지 않는 장치를 놓은 것으로 친다 (0 이면 모두): 눌러 둔 것을 떼고, 빠졌다는 말이 올 때까지 그 사건을 버린다 */
    private void let(int kinds) {
        for (Map.Entry<Integer, Device> e : new ArrayList<>(devices.entrySet())) {
            Device d = e.getValue();
            boolean kept = (kinds & (d.keyboard() ? InputWire.KEYBOARD : InputWire.MOUSE)) != 0;
            if (kept || d.let) continue;
            d.let = true;
            keyboard.release(e.getKey(), nowMs());
            mouse.release(e.getKey(), nanos.getAsLong());
        }
    }

    private void markDirty() { dirty = true; }

    private long nowMs() { return nanos.getAsLong() / 1_000_000L; }

    private void send(byte... bytes) { wire.send(bytes); }
}
