package io.github.gjaku1031.pocketop.shellinput;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 입력 상주의 가운데 (ADR-0037 결정 4): 독점한 키보드·마우스가 어디에도 닿지 않는 채로 남지 않는다.
 * 장치와 앱은 가짜다. 커널이 푸는 것(이 프로세스가 죽을 때)은 폰에서 본다.
 */
class InputRelayTest {
    private static final int KEY = InputWire.EV_KEY, REL = InputWire.EV_REL, SYN = InputWire.EV_SYN;
    private static final int A = 30, K = 37, CTRL = 29, ALT = 56, SHIFT = 42, RIGHT_CTRL = 97, BTN_LEFT = 272;
    private static final long SEC = 1_000_000_000L;
    private static final byte BOTH = InputWire.KEYBOARD | InputWire.MOUSE, KEYS = InputWire.KEYBOARD, MICE = InputWire.MOUSE;
    private static final ExternalDevices.Identity KEYBOARD = new ExternalDevices.Identity("event7", ExternalDevices.BUS_USB, "Lab Keyboard", true, false, true, "aa00aa00");
    private static final ExternalDevices.Identity MOUSE = new ExternalDevices.Identity("event8", ExternalDevices.BUS_BLUETOOTH, "Lab Mouse", false, true, true, "");

    private static final class FakeDevice implements InputRelay.Device {
        final String node;
        /** 커널이 아는 눌린 키. null 이면 읽지 못한다 */
        BitSet kernelDown = new BitSet();
        boolean canGrab = true, grabbed, closed, gone;
        final Deque<byte[]> pending = new ArrayDeque<>();
        /** 독점하는 순간에 와 있던 사건 */
        byte[] raced;

        FakeDevice(String node) { this.node = node; }

        @Override public boolean grab() {
            if (!canGrab) return false;
            grabbed = true;
            if (raced != null) pending.add(raced);
            return true;
        }

        @Override public int read(byte[] buf) {
            if (gone) return -1;
            byte[] b = pending.poll();
            if (b == null) return 0;
            System.arraycopy(b, 0, buf, 0, b.length);
            return b.length;
        }

        @Override public BitSet keysDown() { return kernelDown == null ? null : (BitSet) kernelDown.clone(); }
        @Override public void close() { closed = true; }
        boolean held() { return grabbed && !closed; }
    }

    private final class FakeDevices implements InputRelay.Devices {
        final List<ExternalDevices.Identity> present = new ArrayList<>(List.of(KEYBOARD, MOUSE));
        final Set<String> unopenable = new HashSet<>();
        /** 그 자리가 다음에 열릴 때 줄 장치, 넣은 순서대로 (없으면 새것) */
        final List<FakeDevice> queued = new ArrayList<>();
        /** 연 순서대로 전부 */
        final List<FakeDevice> opened = new ArrayList<>();
        int scans;

        /** false 면 장치 목록을 읽지 못한다 */
        boolean readable = true;

        @Override public ExternalDevices.Scan scan(long now) {
            scans++;
            return readable ? new ExternalDevices.Scan(new ArrayList<>(present), true) : new ExternalDevices.Scan(List.of(), false);
        }

        @Override public InputRelay.Device open(ExternalDevices.Identity id) {
            if (unopenable.contains(id.node())) return null;
            FakeDevice d = null;
            for (FakeDevice q : queued) if (d == null && q.node.equals(id.node())) d = q;
            if (d == null) d = new FakeDevice(id.node());
            queued.remove(d);
            opened.add(d);
            return d;
        }

        /** 지금 열려 있는 그 자리의 장치 */
        FakeDevice live(ExternalDevices.Identity id) {
            FakeDevice found = null;
            for (FakeDevice d : opened) if (d.node.equals(id.node()) && !d.closed) found = d;
            return found;
        }

        int openCount() {
            int n = 0;
            for (FakeDevice d : opened) if (!d.closed) n++;
            return n;
        }

        int heldCount() {
            int n = 0;
            for (FakeDevice d : opened) if (d.held()) n++;
            return n;
        }
    }

    private static final class FakeClient implements InputRelay.Client {
        final ByteArrayOutputStream got = new ByteArrayOutputStream();
        final InputWire.Decoder decoder = new InputWire.Decoder();
        /** 받은 장치 메시지의 이름표, 받은 순서대로 */
        final List<String> descriptors = new ArrayList<>();
        boolean reads = true, closed;

        @Override public boolean send(byte[] b, int len) {
            if (!reads) return false;
            got.write(b, 0, len);
            return true;
        }

        @Override public void close() { closed = true; }

        /** 지난번 뒤로 받은 것. 사건 {@code E장치 type/code/value}, 상태 {@code S상태 열림 독점 [k단축키 횟수]}, 장치 {@code D번호 종류 +|-} */
        List<String> take() {
            List<String> out = new ArrayList<>();
            byte[] b = got.toByteArray();
            got.reset();
            try {
                decoder.feed(b, 0, b.length, new InputWire.Sink() {
                    @Override public void event(int device, int type, int code, int value, long timeNs) { out.add("E" + device + " " + type + "/" + code + "/" + value); }
                    @Override public void state(int state, int open, int grabbed, int chords) { out.add("S" + state + " " + open + " " + grabbed + (chords == 0 ? "" : " k" + chords)); }
                    @Override public void device(int index, int kind, boolean present, String descriptor) {
                        out.add("D" + index + " " + kind + (present ? " +" : " -"));
                        descriptors.add(descriptor);
                    }
                    @Override public void counts(int[] counts) { out.add("C" + java.util.Arrays.toString(counts)); }
                });
            } catch (IOException e) { throw new AssertionError(e); }
            return out;
        }
    }

    private final FakeDevices devices = new FakeDevices();
    /** 안드로이드에 넣은 키 */
    private final List<String> phoneKeys = new ArrayList<>();
    private final InputRelay.Phone phone = (code, down, repeat) -> phoneKeys.add(code + (down ? " down " + repeat : " up"));
    private final InputRelay relay = new InputRelay(devices, phone, 24);
    private final FakeClient app = new FakeClient();

    /** 커널의 기록 (64비트: 시각 16바이트, type·code·value 8바이트, little-endian). 인자는 type, code, value 의 되풀이 */
    private static byte[] records(int size, int... tcv) {
        byte[] b = new byte[size * (tcv.length / 3)];
        for (int i = 0; i < tcv.length / 3; i++) {
            int at = i * size + size - 8, type = tcv[i * 3], code = tcv[i * 3 + 1], value = tcv[i * 3 + 2];
            b[at] = (byte) type; b[at + 1] = (byte) (type >> 8);
            b[at + 2] = (byte) code; b[at + 3] = (byte) (code >> 8);
            b[at + 4] = (byte) value; b[at + 5] = (byte) (value >> 8); b[at + 6] = (byte) (value >> 16); b[at + 7] = (byte) (value >> 24);
        }
        return b;
    }

    private void feed(ExternalDevices.Identity id, long now, int... tcv) {
        devices.live(id).pending.add(records(24, tcv));
        relay.readable(id.node(), now);
    }

    /** 그 자리가 다음에 열릴 때 나올 장치 */
    private FakeDevice queue(ExternalDevices.Identity id) {
        FakeDevice d = new FakeDevice(id.node());
        devices.queued.add(d);
        return d;
    }

    private void say(long now, byte... commands) { relay.command(commands, commands.length, now); }

    /** 앱이 붙어 둘 다 쥐라고 했고 키보드와 마우스를 독점했다 */
    private void held() {
        relay.attach(app, 0);
        say(0, InputWire.HOLD, BOTH);
        assertEquals(List.of("S0 0 0", "D0 1 +", "D1 2 +", "S1 2 2"), app.take());
    }

    private static BitSet keys(int... codes) {
        BitSet b = new BitSet();
        for (int c : codes) b.set(c);
        return b;
    }

    // ================= 독점은 부탁받은 동안만 =================
    @Test void 붙은_앱이_없으면_장치를_열지_않는다() {
        relay.devicesChanged(SEC);
        relay.tick(SEC);
        relay.readable("event7", SEC);
        assertEquals(0, devices.opened.size());
        assertEquals(0, devices.scans, "훑지도 않는다");
        assertFalse(relay.holdingDevices());
    }

    @Test void 앱이_붙기만_하고_부탁하지_않으면_열지_않는다() {
        relay.attach(app, 0);
        say(SEC, InputWire.ALIVE);
        relay.devicesChanged(SEC);
        relay.tick(2 * SEC);
        assertEquals(0, devices.opened.size());
        assertEquals(List.of("S0 0 0"), app.take());
        relay.tick(100 * SEC);
        assertFalse(app.closed, "쥔 것이 없으면 말이 없어도 끊지 않는다");
    }

    @Test void 부탁하면_바깥_키보드와_마우스를_독점하고_사건을_보낸다() {
        held();
        assertEquals(2, devices.heldCount());
        feed(KEYBOARD, 5, KEY, A, 1, SYN, 0, 0);
        feed(MOUSE, 6, REL, 0, -3, REL, 1, 4, SYN, 0, 0, KEY, BTN_LEFT, 1, SYN, 0, 0);
        feed(KEYBOARD, 7, 4, 4, 0x70004, KEY, A, 2, KEY, A, 0, SYN, 0, 0);
        assertEquals(List.of("E0 1/30/1", "E0 0/0/0",
                "E1 2/0/-3", "E1 2/1/4", "E1 0/0/0", "E1 1/272/1", "E1 0/0/0",
                "E0 1/30/2", "E0 1/30/0", "E0 0/0/0"), app.take(), "EV_MSC 는 보내지 않고 반복(2)은 그대로");
    }

    @Test void 사건의_시각은_읽은_때다() throws IOException {
        held();
        feed(KEYBOARD, 0x1122334455667788L, KEY, A, 1);
        long[] seen = new long[1];
        byte[] b = app.got.toByteArray();
        new InputWire.Decoder().feed(b, 0, b.length, new InputWire.Sink() {
            @Override public void event(int device, int type, int code, int value, long timeNs) { seen[0] = timeNs; }
            @Override public void state(int state, int open, int grabbed, int chords) { }
            @Override public void device(int index, int kind, boolean present, String descriptor) { }
            @Override public void counts(int[] counts) { }
        });
        assertEquals(0x1122334455667788L, seen[0]);
    }

    @Test void 놓으라고_하면_장치를_닫는다() {
        held();
        say(SEC, InputWire.RELEASE);
        assertEquals(0, devices.openCount());
        assertEquals(List.of("D0 1 -", "D1 2 -", "S0 0 0"), app.take());
        assertFalse(relay.holdingDevices());
        assertFalse(app.closed);
    }

    // ================= 앱이 죽거나 멈추면 =================
    @Test void 연결이_끊기면_바로_놓는다() {
        held();
        relay.clientGone();
        assertEquals(0, devices.openCount());
        assertTrue(devices.opened.get(0).closed && devices.opened.get(1).closed);
        assertTrue(app.closed);
        assertFalse(relay.holdingDevices());
        relay.devicesChanged(SEC);
        relay.tick(SEC);
        assertEquals(2, devices.opened.size(), "붙은 앱이 없으면 다시 열지 않는다");
    }

    @Test void 쥔_동안_앱이_말이_없으면_놓고_끊는다() {
        held();
        relay.tick(InputRelay.SILENCE_NS);
        assertEquals(2, devices.heldCount(), "딱 그만큼은 기다린다");
        say(2 * SEC, InputWire.ALIVE);
        relay.tick(2 * SEC + InputRelay.SILENCE_NS);
        assertEquals(2, devices.heldCount(), "살아 있다는 말이 시계를 되돌린다");
        relay.tick(2 * SEC + InputRelay.SILENCE_NS + 1);
        assertEquals(0, devices.openCount());
        assertTrue(app.closed);
    }

    @Test void 사건을_보내는_것은_앱이_살아_있다는_뜻이_아니다() {
        held();
        feed(KEYBOARD, 3 * SEC, KEY, A, 1);
        relay.tick(3 * SEC + 1);
        assertEquals(0, devices.openCount(), "사용자가 치고 있어도 앱이 말이 없으면 놓는다");
    }

    @Test void 앱이_받지_않으면_놓고_끊는다() {
        held();
        app.reads = false;
        feed(KEYBOARD, SEC, KEY, A, 1, SYN, 0, 0);
        assertEquals(0, devices.openCount());
        assertTrue(app.closed);
        assertFalse(relay.holdingDevices());
    }

    @Test void 지켜보는_동안에도_앱이_말이_없으면_닫는다() {
        held();
        feed(KEYBOARD, SEC, KEY, CTRL, 1, KEY, ALT, 1, KEY, SHIFT, 1, KEY, K, 1);
        assertEquals(1, devices.heldCount(), "마우스는 쥔 채다");
        relay.tick(SEC + InputRelay.SILENCE_NS + 1);
        assertEquals(0, devices.openCount());
        assertTrue(app.closed);
    }

    @Test void 끝내라고_하면_놓고_끝난다() {
        held();
        say(SEC, InputWire.QUIT);
        assertTrue(relay.quit());
        assertEquals(0, devices.openCount());
        assertTrue(app.closed);
    }

    @Test void 모르는_명령이면_놓고_끊는다() {
        held();
        say(SEC, InputWire.ALIVE, (byte) 'x', InputWire.HOLD, BOTH);
        assertEquals(0, devices.openCount());
        assertTrue(app.closed);
        assertFalse(relay.quit());
    }

    @Test void 새_연결이_오면_옛_연결을_끊고_다시_부탁받을_때까지_놓는다() {
        held();
        FakeClient second = new FakeClient();
        relay.attach(second, SEC);
        assertTrue(app.closed);
        assertEquals(0, devices.openCount());
        assertEquals(List.of("S0 0 0"), second.take());
        say(SEC, InputWire.HOLD, BOTH);
        assertEquals(2, devices.heldCount());
        assertEquals(List.of("D0 1 +", "D1 2 +", "S1 2 2"), second.take());
    }

    // ================= 종류별로 쥐기 =================
    @Test void 마우스만_쥐라고_하면_키보드는_열지도_않는다() {
        relay.attach(app, 0);
        say(0, InputWire.HOLD, MICE);
        assertEquals(List.of("S0 0 0", "D0 2 +", "S1 1 1"), app.take());
        assertEquals(1, devices.opened.size());
        assertTrue(devices.live(MOUSE).held());
    }

    @Test void 키보드만_쥐라고_하면_마우스는_열지도_않는다() {
        relay.attach(app, 0);
        say(0, InputWire.HOLD, KEYS);
        assertEquals(List.of("S0 0 0", "D0 1 +", "S1 1 1"), app.take());
        assertTrue(devices.live(KEYBOARD).held());
        assertEquals(1, devices.opened.size());
    }

    @Test void 쥘_종류를_바꾸면_빠진_종류는_놓고_더한_종류는_쥔다() {
        held();
        say(SEC, InputWire.HOLD, KEYS);
        assertEquals(List.of("D1 2 -", "S1 1 1"), app.take(), "마우스를 놓는다 (데스크탑의 M)");
        assertTrue(devices.live(KEYBOARD).held(), "키보드는 닫았다 열지 않는다");
        assertEquals(2, devices.opened.size());
        say(SEC, InputWire.HOLD, BOTH);
        assertEquals(List.of("D1 2 +", "S1 2 2"), app.take());
        say(SEC, InputWire.HOLD, MICE);
        assertEquals(List.of("D0 1 -", "S1 1 1"), app.take(), "키보드를 놓는다. 마우스만 쥐라고 했으니 단축키도 지켜보지 않는다");
        assertEquals(1, devices.openCount());
    }

    @Test void 같은_종류를_되풀이해_말해도_장치를_다시_보지_않는다() {
        held();
        int scans = devices.scans;
        say(1, InputWire.HOLD, BOTH, InputWire.HOLD, BOTH);
        assertEquals(scans, devices.scans);
        assertEquals(List.of(), app.take());
    }

    @Test void 종류_바이트가_다음_읽기에_와도_된다() {
        relay.attach(app, 0);
        say(0, InputWire.HOLD);
        assertEquals(0, devices.opened.size(), "종류를 듣기 전에는 열지 않는다");
        say(1, MICE, InputWire.ALIVE);
        assertEquals(1, devices.heldCount());
        assertFalse(app.closed);
    }

    @Test void 종류가_비었거나_모르는_것이면_놓고_끊는다() {
        held();
        say(SEC, InputWire.HOLD, (byte) 0);
        assertEquals(0, devices.openCount());
        assertTrue(app.closed);
        FakeClient second = new FakeClient();
        relay.attach(second, SEC);
        say(SEC, InputWire.HOLD, (byte) 8);
        assertTrue(second.closed);
        FakeClient third = new FakeClient();
        relay.attach(third, SEC);
        say(SEC, InputWire.HOLD, (byte) (InputWire.WATCH_KEYBOARD | InputWire.KEYBOARD));
        assertTrue(third.closed, "쥐라는 말과 지켜보기만 하라는 말은 함께 할 수 없다");
        assertEquals(0, devices.openCount());
    }

    // ================= 폰의 키 =================
    private static final int HOME = android.view.KeyEvent.KEYCODE_HOME, POWER = android.view.KeyEvent.KEYCODE_POWER;

    @Test void 폰의_키를_안드로이드에_넣는다() {
        held();
        say(SEC, InputWire.phoneKey(HOME, true, 0));
        byte[] up = InputWire.phoneKey(HOME, false, 0);
        say(SEC, up[0], up[1]);   // 읽기 사이에 걸쳐 와도 된다
        assertEquals(List.of(HOME + " down 0"), phoneKeys);
        say(SEC, up[2], up[3], up[4]);
        assertEquals(List.of(HOME + " down 0", HOME + " up"), phoneKeys);
        assertFalse(app.closed);
    }

    @Test void 누른_채_앱과_끊기면_폰의_키를_뗀다() {
        held();
        say(SEC, InputWire.phoneKey(POWER, true, 0));
        relay.clientGone();
        assertEquals(List.of(POWER + " down 0", POWER + " up"), phoneKeys, "전원 키가 눌린 채 남으면 폰이 꺼진다");
        relay.attach(new FakeClient(), 2 * SEC);
        relay.clientGone();
        assertEquals(2, phoneKeys.size(), "한 번만 뗀다");
    }

    @Test void 폰의_것이_아닌_키를_넣으라고_하면_끊는다() {
        held();
        say(SEC, InputWire.phoneKey(android.view.KeyEvent.KEYCODE_A, true, 0));
        assertEquals(List.of(), phoneKeys, "입력 문은 아무 키나 넣는 길이 아니다");
        assertTrue(app.closed);
        assertEquals(0, devices.openCount());
    }

    @Test void 끊긴_연결이_남긴_반쪽_명령을_새_연결이_잇지_않는다() {
        relay.attach(app, 0);
        say(0, InputWire.HOLD);
        FakeClient second = new FakeClient();
        relay.attach(second, SEC);
        say(SEC, InputWire.ALIVE);
        assertFalse(second.closed, "앞 연결의 G 뒤에 온 것으로 읽지 않는다");
        assertEquals(0, devices.opened.size());
    }

    @Test void 글자판과_마우스가_한_장치면_키보드를_따른다() {
        ExternalDevices.Identity combo = new ExternalDevices.Identity("event9", ExternalDevices.BUS_USB, "Lab Combo", true, true, true, "");
        devices.present.add(combo);
        relay.attach(app, 0);
        say(0, InputWire.HOLD, MICE);
        assertEquals(List.of("S0 0 0", "D0 2 +", "S1 1 1"), app.take(), "마우스만 쥘 때는 열지 않는다: 쥐면 글자판까지 폰에서 사라진다");
        say(SEC, InputWire.HOLD, KEYS);
        assertEquals(List.of("D1 1 +", "D0 2 -", "D0 3 +", "S1 2 2"), app.take(), "키보드와 한 장치짜리를 쥐고 마우스는 놓는다");
        assertTrue(devices.live(combo).held() && devices.live(KEYBOARD).held());
        assertEquals(2, devices.openCount());
    }

    @Test void 독점한_장치의_이름표를_앱에_알린다() {
        held();
        assertEquals(List.of("aa00aa00", ""), app.descriptors);
    }

    @Test void 지켜보는_동안_앱이_마우스를_빼면_마우스를_놓고_키보드는_계속_지켜본다() {
        held();
        feed(KEYBOARD, SEC, KEY, CTRL, 1, KEY, ALT, 1, KEY, SHIFT, 1, KEY, K, 1);
        feed(KEYBOARD, SEC, KEY, K, 0, KEY, CTRL, 0, KEY, ALT, 0, KEY, SHIFT, 0);
        app.take();
        // 문라이트의 K 는 둘 다 놓는다: 앱이 상태를 보고 마우스를 뺀다
        say(SEC, InputWire.HOLD, KEYS);
        assertEquals(List.of("D1 2 -", "S2 1 0 k1"), app.take());
        assertFalse(devices.live(KEYBOARD).grabbed);
        // 단축키를 다시 누르면 키보드를 쥐고, 앱이 마우스를 다시 바란다
        feed(KEYBOARD, 2 * SEC, KEY, CTRL, 1, KEY, ALT, 1, KEY, SHIFT, 1, KEY, K, 1);
        feed(KEYBOARD, 2 * SEC, KEY, K, 0, KEY, CTRL, 0, KEY, ALT, 0, KEY, SHIFT, 0);
        assertEquals(List.of("S1 1 0 k2", "D0 1 +", "S1 1 1 k2"), app.take());
        say(2 * SEC, InputWire.HOLD, BOTH);
        assertEquals(List.of("D1 2 +", "S1 2 2 k2"), app.take());
    }

    @Test void 지켜보기만_하라고_하면_키보드는_폰에_두고_단축키로_쥔다() {
        relay.attach(app, 0);
        say(0, InputWire.HOLD, (byte) (InputWire.WATCH_KEYBOARD | InputWire.MOUSE));
        assertEquals(List.of("S0 0 0", "D0 2 +", "S2 2 1"), app.take());
        assertFalse(devices.live(KEYBOARD).grabbed, "키보드는 안드로이드로 간다");
        feed(KEYBOARD, 0, KEY, A, 1, SYN, 0, 0, KEY, A, 0, SYN, 0, 0);
        assertEquals(List.of(), app.take(), "폰에 치는 키는 보내지 않는다");
        feed(KEYBOARD, 0, KEY, CTRL, 1, KEY, ALT, 1, KEY, SHIFT, 1, KEY, K, 1);
        feed(KEYBOARD, 0, KEY, K, 0, KEY, CTRL, 0, KEY, ALT, 0, KEY, SHIFT, 0);
        assertEquals(List.of("S1 2 1 k1", "D1 1 +", "S1 2 2 k1"), app.take());
        say(0, InputWire.HOLD, BOTH);
        assertEquals(List.of(), app.take(), "이미 쥔 것을 다시 열지 않는다");
    }

    @Test void 쥐던_키보드를_지켜보기만_하라고_하면_놓고_단축키_횟수는_그대로다() {
        held();
        say(0, InputWire.HOLD, (byte) (InputWire.WATCH_KEYBOARD | InputWire.MOUSE));
        assertEquals(List.of("D0 1 -", "S2 2 1"), app.take());
        assertTrue(devices.live(MOUSE).held(), "마우스는 쥔 채다");
        say(0, InputWire.HOLD, BOTH);
        assertFalse(devices.live(KEYBOARD).grabbed, "놓으라는 말 없이는 다시 쥐지 않는다");
    }

    @Test void 마우스만_쥔_동안에는_단축키를_지켜보지_않는다() {
        relay.attach(app, 0);
        say(0, InputWire.HOLD, MICE);
        app.take();
        relay.readable("event7", SEC);
        assertEquals(1, devices.opened.size(), "키보드는 열려 있지 않아 안드로이드가 그 키를 받는다");
        assertEquals(List.of(), app.take());
    }

    // ================= 단축키 =================
    @Test void 단축키는_앱의_답_없이_놓는다() {
        held();
        feed(KEYBOARD, SEC, KEY, CTRL, 1, KEY, ALT, 1, KEY, SHIFT, 1, SYN, 0, 0);
        app.take();
        queue(KEYBOARD).kernelDown = keys(CTRL, ALT, SHIFT, K);
        feed(KEYBOARD, SEC, KEY, K, 1, SYN, 0, 0);
        assertEquals(List.of("D0 1 -", "S2 2 1 k1"), app.take(), "K 는 보내지 않는다");
        assertTrue(devices.opened.get(0).closed, "키보드의 독점은 닫아서 푼다");
        assertFalse(devices.live(KEYBOARD).grabbed, "독점 없이 다시 열어 단축키를 지켜본다");
        assertTrue(devices.live(MOUSE).held(), "마우스는 앱이 바란 대로 쥔 채다 (데스크탑의 K 는 키보드만 놓는다)");
        assertTrue(relay.holdingDevices());
    }

    @Test void 지켜보는_동안의_키는_보내지_않는다() {
        held();
        feed(KEYBOARD, SEC, KEY, CTRL, 1, KEY, ALT, 1, KEY, SHIFT, 1, KEY, K, 1);
        app.take();
        feed(KEYBOARD, SEC, KEY, K, 0, KEY, CTRL, 0, KEY, ALT, 0, KEY, SHIFT, 0, SYN, 0, 0);
        feed(KEYBOARD, SEC, KEY, A, 1, SYN, 0, 0, KEY, A, 0, SYN, 0, 0);
        feed(KEYBOARD, SEC, KEY, K, 1, KEY, K, 0);
        assertEquals(List.of(), app.take());
        assertFalse(devices.live(KEYBOARD).grabbed);
        feed(MOUSE, SEC, REL, 0, 2, SYN, 0, 0);
        assertEquals(List.of("E1 2/0/2", "E1 0/0/0"), app.take(), "마우스의 사건은 그대로 간다");
    }

    @Test void 단축키를_다시_누르면_키를_다_뗀_뒤에_독점한다() {
        held();
        feed(KEYBOARD, SEC, KEY, CTRL, 1, KEY, ALT, 1, KEY, SHIFT, 1, KEY, K, 1);
        feed(KEYBOARD, SEC, KEY, K, 0, KEY, CTRL, 0, KEY, ALT, 0, KEY, SHIFT, 0);
        app.take();
        feed(KEYBOARD, 2 * SEC, KEY, CTRL, 1, KEY, ALT, 1, KEY, SHIFT, 1, KEY, K, 1, SYN, 0, 0);
        assertEquals(List.of("S1 2 1 k2"), app.take(), "키보드는 아직");
        assertFalse(devices.live(KEYBOARD).grabbed);
        feed(KEYBOARD, 2 * SEC, KEY, K, 0, KEY, SHIFT, 0, KEY, ALT, 0);
        assertFalse(devices.live(KEYBOARD).grabbed, "Ctrl 이 아직 눌려 있다");
        feed(KEYBOARD, 2 * SEC, KEY, CTRL, 0, SYN, 0, 0);
        assertTrue(devices.live(KEYBOARD).grabbed);
        assertEquals(List.of("D0 1 +", "S1 2 2 k2"), app.take(), "뗀 것은 안드로이드가 받았으니 보내지 않는다");
    }

    @Test void 단축키로_놓은_것은_앱이_쥐라고_해도_뒤집히지_않는다() {
        held();
        feed(KEYBOARD, SEC, KEY, CTRL, 1, KEY, ALT, 1, KEY, SHIFT, 1, KEY, K, 1);
        feed(KEYBOARD, SEC, KEY, K, 0, KEY, CTRL, 0, KEY, ALT, 0, KEY, SHIFT, 0);
        app.take();
        say(SEC, InputWire.HOLD, BOTH, InputWire.ALIVE, InputWire.HOLD, BOTH);
        assertFalse(devices.live(KEYBOARD).grabbed);
        assertEquals(List.of(), app.take());
        // 앱이 뜻을 갖고 다시 쥐는 길: 놓으라고 한 뒤에 (사용자가 타일로 키보드를 다시 켰을 때처럼)
        say(SEC, InputWire.RELEASE, InputWire.HOLD, BOTH);
        assertEquals(2, devices.heldCount());
    }

    @Test void 수식키는_키보드_여럿을_합쳐_본다() {
        ExternalDevices.Identity second = new ExternalDevices.Identity("event9", ExternalDevices.BUS_BLUETOOTH, "Lab Keyboard 2", true, false, true, "");
        devices.present.add(second);
        relay.attach(app, 0);
        say(0, InputWire.HOLD, BOTH);
        feed(KEYBOARD, SEC, KEY, RIGHT_CTRL, 1, KEY, ALT, 1);
        feed(second, SEC, KEY, SHIFT, 1);
        app.take();
        feed(second, SEC, KEY, K, 1);
        assertEquals(1, devices.heldCount(), "마우스만 쥔 채다");
        assertFalse(devices.live(KEYBOARD).grabbed || devices.live(second).grabbed, "키보드 둘은 지켜보기만 한다");
        assertEquals(3, devices.openCount());
    }

    @Test void 수식키가_다_눌리지_않으면_단축키가_아니다() {
        held();
        feed(KEYBOARD, SEC, KEY, CTRL, 1, KEY, ALT, 1, KEY, K, 1);
        feed(KEYBOARD, SEC, KEY, K, 0, KEY, SHIFT, 1, KEY, K, 2);
        assertEquals(2, devices.heldCount(), "반복(2)은 새로 누른 것이 아니다");
        assertTrue(app.take().contains("E0 1/37/1"));
    }

    // ================= 눌린 키 =================
    @Test void 키를_누른_채_부탁하면_뗄_때까지_독점을_미룬다() {
        queue(KEYBOARD).kernelDown = keys(A, CTRL);
        relay.attach(app, 0);
        say(0, InputWire.HOLD, BOTH);
        assertEquals(List.of("S0 0 0", "D0 2 +", "S1 2 1"), app.take());
        assertFalse(devices.live(KEYBOARD).grabbed);
        feed(KEYBOARD, SEC, KEY, A, 0, SYN, 0, 0);
        assertFalse(devices.live(KEYBOARD).grabbed);
        feed(KEYBOARD, SEC, KEY, CTRL, 0, SYN, 0, 0);
        assertTrue(devices.live(KEYBOARD).grabbed);
        assertEquals(List.of("D1 1 +", "S1 2 2"), app.take());
    }

    @Test void 독점하는_틈에_눌린_키가_있으면_닫고_뗄_때까지_미룬다() {
        FakeDevice first = queue(KEYBOARD), again = queue(KEYBOARD);
        first.raced = records(24, KEY, A, 1, SYN, 0, 0);
        again.kernelDown = keys(A);
        relay.attach(app, 0);
        say(0, InputWire.HOLD, BOTH);
        assertTrue(first.closed, "안드로이드가 누름을 받은 장치를 쥐고 있지 않는다");
        assertFalse(again.grabbed);
        assertEquals(List.of("S0 0 0", "D0 2 +", "S1 2 1"), app.take(), "그 키는 보내지 않는다");
        relay.tick(SEC);
        assertFalse(again.grabbed, "아직 눌려 있다");
        feed(KEYBOARD, SEC, KEY, A, 0, SYN, 0, 0);
        assertTrue(again.grabbed);
        assertEquals(List.of("D1 1 +", "S1 2 2"), app.take());
    }

    @Test void 독점하는_틈에_온_것이_뗌과_이동뿐이면_그대로_독점한다() {
        FakeDevice mouse = queue(MOUSE);
        mouse.raced = records(24, REL, 0, 5, SYN, 0, 0, KEY, BTN_LEFT, 0);
        held();
        assertTrue(mouse.held());
        assertEquals(List.of(), app.take(), "안드로이드가 이미 받은 것은 보내지 않는다");
    }

    @Test void 눌린_키를_읽지_못하면_사건으로만_따라간다() {
        queue(KEYBOARD).kernelDown = null;
        relay.attach(app, 0);
        say(0, InputWire.HOLD, BOTH);
        assertTrue(devices.live(KEYBOARD).grabbed, "모르면 없는 것으로 본다");
    }

    // ================= 장치 =================
    @Test void 열지_못하거나_독점하지_못한_장치는_닫아_두고_조금_뒤에_다시_해_본다() {
        devices.unopenable.add("event8");
        queue(KEYBOARD).canGrab = false;
        relay.attach(app, 0);
        say(0, InputWire.HOLD, BOTH);
        assertEquals(1, devices.opened.size());
        assertTrue(devices.opened.get(0).closed, "독점하지 못한 장치는 열어 두지 않는다");
        assertEquals(List.of("S0 0 0", "S1 0 0"), app.take());
        say(SEC, InputWire.ALIVE);
        relay.tick(SEC);
        relay.devicesChanged(InputRelay.RETRY_NS - 1);
        assertEquals(1, devices.opened.size(), "볼 때마다 다시 열지 않는다");
        devices.unopenable.clear();
        relay.devicesChanged(InputRelay.RETRY_NS);
        assertEquals(2, devices.heldCount());
        assertEquals(List.of("D0 1 +", "D1 2 +", "S1 2 2"), app.take());
    }

    @Test void 다시_부탁받으면_못_열던_장치도_바로_다시_해_본다() {
        devices.unopenable.add("event8");
        relay.attach(app, 0);
        say(0, InputWire.HOLD, BOTH);
        assertEquals(1, devices.heldCount());
        devices.unopenable.clear();
        say(1, InputWire.RELEASE, InputWire.HOLD, BOTH);
        assertEquals(2, devices.heldCount());
    }

    @Test void 쥔_동안에는_틱이_장치를_다시_본다() {
        devices.present.remove(MOUSE);
        relay.attach(app, 0);
        say(0, InputWire.HOLD, BOTH);
        int scans = devices.scans;
        devices.present.add(MOUSE);
        relay.tick(InputRelay.RESCAN_NS - 1);
        assertEquals(scans, devices.scans);
        assertEquals(1, devices.heldCount());
        relay.tick(InputRelay.RESCAN_NS);
        assertEquals(2, devices.heldCount(), "새로 꽂힌 마우스");
        say(2 * SEC, InputWire.RELEASE);
        scans = devices.scans;
        relay.tick(10 * SEC);
        assertEquals(scans, devices.scans, "놓은 뒤에는 보지 않는다");
    }

    @Test void 장치_목록을_읽지_못하면_아무_장치도_열지_않는다() {
        devices.readable = false;
        relay.attach(app, 0);
        say(0, InputWire.HOLD, BOTH);
        assertEquals(0, devices.opened.size());
        assertEquals(List.of("S0 0 0", "S1 0 0"), app.take(), "앱은 독점한 장치가 없다는 것을 안다");
        devices.readable = true;
        relay.tick(InputRelay.RESCAN_NS);
        assertEquals(2, devices.heldCount(), "읽히면 그때 연다");
    }

    @Test void 쥔_동안_장치_목록을_읽지_못하게_되면_쥔_장치를_놓는다() {
        held();
        devices.readable = false;
        relay.tick(InputRelay.RESCAN_NS);
        assertEquals(0, devices.openCount(), "무엇인지 모르게 된 장치를 쥐고 있지 않는다");
        assertEquals(List.of("D0 1 -", "D1 2 -", "S1 0 0"), app.take());
    }

    @Test void 쥔_동안_새로_꽂힌_장치를_독점하고_빠진_장치를_닫는다() {
        devices.present.remove(MOUSE);
        relay.attach(app, 0);
        say(0, InputWire.HOLD, BOTH);
        assertEquals(List.of("S0 0 0", "D0 1 +", "S1 1 1"), app.take());
        devices.present.add(MOUSE);
        relay.devicesChanged(SEC);
        assertEquals(List.of("D1 2 +", "S1 2 2"), app.take());
        FakeDevice keyboard = devices.live(KEYBOARD);
        devices.present.remove(KEYBOARD);
        relay.devicesChanged(SEC);
        assertTrue(keyboard.closed);
        assertEquals(List.of("D0 1 -", "S1 1 1"), app.take());
    }

    @Test void 읽다가_장치가_사라지면_닫고_알린다() {
        held();
        FakeDevice mouse = devices.live(MOUSE);
        mouse.gone = true;
        relay.readable("event8", SEC);
        assertTrue(mouse.closed);
        assertEquals(List.of("D1 2 -", "S1 1 1"), app.take());
    }

    @Test void 같은_자리에_다른_장치가_오면_옛것을_닫고_새로_연다() {
        held();
        FakeDevice old = devices.live(MOUSE);
        devices.present.remove(MOUSE);
        devices.present.add(new ExternalDevices.Identity("event8", ExternalDevices.BUS_USB, "Other Keyboard", true, false, true, ""));
        relay.devicesChanged(SEC);
        assertTrue(old.closed);
        assertEquals(List.of("D1 2 -", "D1 1 +"), app.take(), "열린 수와 독점한 수가 같아 상태는 다시 보내지 않는다");
    }

    @Test void 커널이_사건을_버리면_닫았다_열어_눌린_키를_새로_읽는다() {
        held();
        FakeDevice old = devices.live(KEYBOARD);
        feed(KEYBOARD, SEC, KEY, A, 1, SYN, InputWire.SYN_DROPPED, 0, KEY, A, 0);
        assertTrue(old.closed);
        assertTrue(devices.live(KEYBOARD).grabbed);
        assertEquals(List.of("E0 1/30/1", "D0 1 -", "D0 1 +"), app.take(), "앱은 빠진 장치의 눌린 키를 뗀다. 버려진 뒤의 사건은 보내지 않는다");
    }

    @Test void 프로세스가_32비트면_기록이_16바이트다() {
        InputRelay narrow = new InputRelay(devices, phone, 16);
        narrow.attach(app, 0);
        narrow.command(new byte[]{InputWire.HOLD, BOTH}, 2, 0);
        app.take();
        devices.live(KEYBOARD).pending.add(records(16, KEY, A, 1, SYN, 0, 0));
        narrow.readable("event7", SEC);
        assertEquals(List.of("E0 1/30/1", "E0 0/0/0"), app.take());
    }

    // ================= 누적 수 (#98·#99 가 단계마다 견준다) =================
    @Test void 보낸_사건을_갈래마다_세어_물으면_답한다() {
        held();
        feed(KEYBOARD, 5, KEY, A, 1, SYN, 0, 0, KEY, A, 2, SYN, 0, 0, KEY, A, 0, SYN, 0, 0);
        feed(MOUSE, 6, REL, 0, -3, REL, 1, 4, SYN, 0, 0, KEY, BTN_LEFT, 1, SYN, 0, 0, KEY, BTN_LEFT, 0, SYN, 0, 0);
        app.take();
        say(7, InputWire.TALLY);
        assertEquals(List.of("C[3, 2, 2, 6, 0, 0, 0, 0]"), app.take(), "키·버튼 누름(커널 반복 포함) 3, 뗌 2, 이동 2, 묶음 끝 6");
    }

    @Test void 단축키를_본_묶음의_나머지와_단축키를_센다() {
        held();
        feed(KEYBOARD, 5, KEY, CTRL, 1, KEY, ALT, 1, KEY, SHIFT, 1, SYN, 0, 0);
        feed(KEYBOARD, 6, KEY, A, 1, SYN, 0, 0, KEY, K, 1, SYN, 0, 0);
        app.take();
        say(7, InputWire.TALLY);
        assertEquals(List.of("C[3, 0, 0, 1, 2, 0, 0, 1]"), app.take(), "단축키와 같은 묶음에 담긴 누름 하나와 묶음 끝 하나는 보내지 못했다");
    }

    @Test void 독점하지_않은_장치의_키_사건과_커널이_버린_횟수를_센다() {
        FakeDevice held = queue(KEYBOARD);
        held.kernelDown = keys(A);
        relay.attach(app, 0);
        say(0, InputWire.HOLD, KEYS);
        feed(KEYBOARD, 1, KEY, A, 2, KEY, A, 0, SYN, 0, 0);   // 누른 채 열려 독점을 미룬 동안: 안드로이드가 받았다
        assertTrue(devices.live(KEYBOARD).grabbed, "다 떼어 독점");
        feed(KEYBOARD, 2, KEY, A, 1, SYN, InputWire.SYN_DROPPED, 0);
        app.take();
        say(3, InputWire.TALLY);
        assertEquals(List.of("C[1, 0, 0, 0, 0, 1, 2, 0]"), app.take());
    }

    @Test void 앱이_받지_않아_버린_사건은_보내지_못한_것으로_센다() {
        held();
        app.reads = false;
        feed(KEYBOARD, 5, KEY, A, 1, SYN, 0, 0);
        assertTrue(app.closed);
        FakeClient next = new FakeClient();
        relay.attach(next, 6);
        say(6, InputWire.TALLY);
        assertEquals(List.of("S0 0 0", "C[0, 0, 0, 0, 2, 0, 0, 0]"), next.take(), "수는 상주가 뜬 뒤로 이어진다 (연결이 바뀌어도)");
    }
}
