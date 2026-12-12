package io.github.gjaku1031.pocketop.shellinput;

import android.util.Log;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 입력 상주의 가운데 (ADR-0037): 붙은 앱의 말과 장치의 사건을 받아 무엇을 열고, 독점하고, 앱에 보낼지 정한다.
 * 장치와 소켓은 밖에서 받는다 ({@link Devices}·{@link Client}): 단위 시험이 가짜로 돌린다. 한 스레드에서만 부른다.
 * <p>
 * <b>입력이 먹통으로 남지 않게 하는 규칙</b> (ADR-0037 결정 4). 독점한 장치의 사건은 안드로이드에 가지 않으므로, 이 프로세스가 쥔 채
 * 받아 줄 앱이 없으면 키보드와 마우스가 어디에도 닿지 않는다.
 * <ol>
 * <li>독점은 앱이 {@link InputWire#HOLD} 를 보낸 동안만 한다. 붙은 앱이 없으면 장치를 열지도 않는다.</li>
 * <li>앱과의 연결이 끊기면 바로 놓는다. 장치를 쥔 동안 앱이 {@link #SILENCE_NS} 동안 말이 없거나, 앱이 읽지 않아 보낼 수 없으면
 *     놓고 끊는다 (멈춘 앱).</li>
 * <li>Ctrl+Alt+Shift+K 는 여기서 직접 본다: 앱이 멈춰 있어도 사용자가 놓을 수 있다. 놓은 뒤에는 키보드만 독점 없이 열어 두고
 *     같은 단축키만 본다 ({@link InputWire#WATCHING}). 그동안의 사건은 보내지 않고, 앱이 쥐라고 해도 따르지 않는다.</li>
 * <li>눌린 키가 있는 장치는 다 뗄 때까지 독점을 미룬다: 누른 채 독점하면 안드로이드가 뗌을 못 받아 그 키를 끝없이 반복한다.</li>
 * <li>폰 몸체의 장치는 열지 않는다 ({@link ExternalDevices}): 전원·볼륨·터치는 늘 폰의 것이다.</li>
 * </ol>
 * 독점은 이 프로세스의 fd 에 달려 있어, 프로세스가 죽으면(무선 디버깅을 끔, 강제 종료) 커널이 푼다.
 * <b>놓기는 닫기다</b>: 자바는 독점을 푸는 ioctl 을 부를 수 없다 ({@link Evdev}). 그래서 지켜볼 때는 닫았다 다시 연다.
 * <p>
 * <b>친 키는 로그에 남기지 않는다.</b> 남기는 것은 장치 이름, 개수, 상태뿐이다.
 */
@NotShown("셸 프로세스의 로그")
final class InputRelay {
    static final String TAG = "DeckShellInput";
    /** 장치를 쥔 동안 앱이 이만큼 말이 없으면 멈춘 것으로 본다. 앱은 1초마다 {@link InputWire#ALIVE} 를 보낸다 */
    static final long SILENCE_NS = 3_000_000_000L;
    /** 쥐거나 지켜보는 동안 장치가 꽂히고 빠졌는지 이만큼마다 다시 본다 */
    static final long RESCAN_NS = 1_000_000_000L;
    /** 열거나 독점하지 못한 장치는 이만큼 뒤에 다시 해 본다 (막 꽂힌 장치는 권한이 붙기 전일 수 있다) */
    static final long RETRY_NS = 2_000_000_000L;
    /** linux/input-event-codes.h: 놓고 잡는 단축키 Ctrl+Alt+Shift+K */
    private static final int KEY_K = 37, LEFT_CTRL = 29, RIGHT_CTRL = 97, LEFT_SHIFT = 42, RIGHT_SHIFT = 54, LEFT_ALT = 56, RIGHT_ALT = 100;

    /** 열린 장치 하나 */
    interface Device {
        /** 독점한다. 못 하면 false */
        boolean grab();
        /** 와 있는 사건을 기다리지 않고 읽는다 (커널의 기록 그대로). 읽은 바이트 수, 없으면 0, 장치가 사라졌으면 -1 */
        int read(byte[] buf);
        /** 커널이 아는 지금 눌린 키. 모르면 null */
        BitSet keysDown();
        /** 닫는다. 독점했으면 풀린다 */
        void close();
    }

    /** 장치를 찾고 여는 곳 */
    interface Devices {
        /** 지금 열 만한 장치들 ({@link DeviceCatalog}) */
        ExternalDevices.Scan scan(long now);
        /** 독점하지 않은 채 연다. 못 열면 null */
        Device open(ExternalDevices.Identity id);
    }

    /** 붙은 앱 */
    interface Client {
        /** 기다리지 않고 보낸다. 다 보냈으면 true, 앱이 읽지 않아 밀렸거나 끊겼으면 false */
        boolean send(byte[] b, int len);
        void close();
    }

    private static final class Slot {
        final ExternalDevices.Identity id;
        final Device dev;
        /** 눌린 키: 열 때 커널에서 읽고 그 뒤로는 사건으로 따라간다 */
        final BitSet down;
        boolean grabbed;
        /** 앱에 알린 장치 번호 (독점한 동안만) */
        int index;

        Slot(ExternalDevices.Identity id, Device dev, BitSet down) { this.id = id; this.dev = dev; this.down = down; }
    }

    private final Devices devices;
    /** 커널이 주는 사건 하나의 크기: 64비트 프로세스 24, 32비트 16. 끝의 8바이트가 type·code·value 다 */
    private final int record;
    private final byte[] buf;
    private final InputWire.Out out = new InputWire.Out();
    private final Map<String, Slot> slots = new LinkedHashMap<>();
    /** 열거나 독점하지 못한 장치와 다시 해 볼 때 */
    private final Map<String, Long> refused = new HashMap<>();
    private final BitSet usedIndex = new BitSet();
    private Client client;
    private int mode = InputWire.IDLE;
    private long now, lastHeard, lastScan;
    private int sentMode = -1, sentOpen = -1, sentGrabbed = -1;
    private boolean listUnreadable;
    private boolean quit;

    InputRelay(Devices devices, int recordBytes) {
        this.devices = devices;
        record = recordBytes;
        buf = new byte[recordBytes * 64];
    }

    /** 앱이 끝내라고 했다: 고리가 프로세스를 끝낸다 */
    boolean quit() { return quit; }

    /** 장치를 쥐고 있는가. 그동안은 고리가 {@link #tick} 을 0.5초 안쪽으로 불러야 한다 */
    boolean holdingDevices() { return mode != InputWire.IDLE; }

    // ================= 앱 =================
    /** 서로 확인을 마친 연결이 왔다. 옛 연결은 끊는다: 앱은 하나이고, 다시 뜬 앱의 옛 소켓이 남아 있을 수 있다 */
    void attach(Client c, long now) {
        this.now = now;
        if (client != null) dropClient("새 연결이 옴");
        client = c;
        lastHeard = now;
        sentMode = -1;
        Log.i(TAG, "앱이 붙음");
        announce();
    }

    /** 앱이 보낸 명령 바이트들 */
    void command(byte[] b, int n, long now) {
        if (client == null) return;
        this.now = now;
        lastHeard = now;
        for (int i = 0; i < n; i++) {
            switch (b[i]) {
                case InputWire.ALIVE: break;
                case InputWire.HOLD: hold(); break;
                case InputWire.RELEASE: release("앱이 놓으라고 함"); break;
                case InputWire.QUIT:
                    quit = true;
                    dropClient("앱이 끝내라고 함");
                    return;
                default:
                    dropClient("모르는 명령");
                    return;
            }
        }
        announce();
    }

    /** 앱과의 연결이 끊겼다 (앱이 죽었다) */
    void clientGone() { if (client != null) dropClient("앱과의 연결이 끊김"); }

    /** 고리가 때때로: 멈춘 앱을 가리고, 꽂히고 빠진 장치를 보고, 키를 다 뗀 장치를 독점한다 */
    void tick(long now) {
        if (client == null) return;
        this.now = now;
        if (mode != InputWire.IDLE && now - lastHeard > SILENCE_NS) {
            dropClient("앱이 " + SILENCE_NS / 1_000_000_000L + "초 동안 말이 없음");
            return;
        }
        if (mode != InputWire.IDLE && now - lastScan >= RESCAN_NS) rescan();
        if (mode == InputWire.HOLDING) {
            for (Slot s : new ArrayList<>(slots.values())) if (!s.grabbed && s.down.isEmpty()) tryGrab(s);
        }
        announce();
    }

    // ================= 장치 =================
    /** 장치가 생기거나 없어졌을 수 있다: 쥐거나 지켜보는 중이면 지금 다시 본다 ({@link #tick} 이 {@link #RESCAN_NS} 마다 하는 일) */
    void devicesChanged(long now) {
        if (mode == InputWire.IDLE) return;
        this.now = now;
        rescan();
        announce();
    }

    /** 그 장치에 읽을 것이 있다 */
    void readable(String node, long now) {
        Slot s = slots.get(node);
        if (s == null) return;
        this.now = now;
        int n = s.dev.read(buf);
        if (n < 0) lose(s, "장치가 사라짐");
        else process(s, n, now);
        announce();
    }

    private void process(Slot s, int n, long now) {
        for (int at = 0; at + record <= n; at += record) {
            int type = u16(at + record - 8), code = u16(at + record - 6), value = i32(at + record - 4);
            if (type == InputWire.EV_SYN && code == InputWire.SYN_DROPPED) {
                // 커널이 밀린 사건을 버렸다: 눌린 키를 더는 모른다. 닫았다 열어 새로 읽는다 (앱에는 빠졌다 붙은 장치로 보인다)
                reopen(s, "커널이 사건을 버림", true);
                return;
            }
            if (type == InputWire.EV_KEY) {
                s.down.set(code, value != 0);
                if (code == KEY_K && value == 1 && chord()) {
                    toggle();
                    return;
                }
            }
            boolean sent = type == InputWire.EV_KEY || type == InputWire.EV_REL || (type == InputWire.EV_SYN && code == InputWire.SYN_REPORT);
            if (s.grabbed && sent) out.event(s.index, type, code, value, now);
        }
        if (!s.grabbed && mode == InputWire.HOLDING && s.down.isEmpty()) tryGrab(s);
    }

    /** 단축키의 수식키가 눌려 있나. 키보드가 여럿이면 합쳐 본다 (안드로이드도 수식키를 합친다) */
    private boolean chord() {
        boolean ctrl = false, alt = false, shift = false;
        for (Slot s : slots.values()) {
            ctrl |= s.down.get(LEFT_CTRL) || s.down.get(RIGHT_CTRL);
            alt |= s.down.get(LEFT_ALT) || s.down.get(RIGHT_ALT);
            shift |= s.down.get(LEFT_SHIFT) || s.down.get(RIGHT_SHIFT);
        }
        return ctrl && alt && shift;
    }

    /** 단축키: 쥐고 있었으면 놓고 지켜보고, 지켜보고 있었으면 다시 쥔다. 이 묶음의 남은 사건은 버린다 (앱이 눌린 키를 모두 뗀다) */
    private void toggle() {
        out.clear();
        if (mode == InputWire.HOLDING) {
            Log.i(TAG, "단축키: 놓음. 키보드만 열어 같은 단축키를 지켜봄");
            mode = InputWire.WATCHING;
            closeAll();
        } else {
            Log.i(TAG, "단축키: 다시 쥠. 키를 다 뗀 장치부터 독점");
            mode = InputWire.HOLDING;
        }
        rescan();
    }

    private void hold() {
        if (mode == InputWire.HOLDING) return;
        if (mode == InputWire.WATCHING) {
            // 사용자가 단축키로 놓았다: 같은 말을 되풀이하는 앱이 그것을 뒤집지 못한다. 앱이 놓으라고 한 뒤에 다시 하면 따른다
            Log.i(TAG, "단축키로 놓은 상태라 쥐라는 말을 따르지 않음");
            return;
        }
        Log.i(TAG, "앱이 쥐라고 함");
        mode = InputWire.HOLDING;
        refused.clear();
        rescan();
    }

    private void release(String why) {
        if (mode == InputWire.IDLE) return;
        Log.i(TAG, "놓음 (" + why + ")");
        mode = InputWire.IDLE;
        closeAll();
    }

    /** 있는 장치에 맞춘다: 새로 생긴 것을 열고, 사라진 것을 닫고, 쥐는 중이면 키를 다 뗀 것을 독점한다 */
    private void rescan() {
        lastScan = now;
        ExternalDevices.Scan scan = devices.scan(now);
        if (scan.readable() == listUnreadable) {
            listUnreadable = !scan.readable();
            if (listUnreadable) Log.w(TAG, "장치 목록(dumpsys input)을 읽지 못함: 아무 장치도 열지 않는다. 키보드와 마우스는 지금처럼 안드로이드로 간다");
            else Log.i(TAG, "장치 목록을 다시 읽음");
        }
        Set<String> present = new HashSet<>();
        for (ExternalDevices.Identity id : scan.wanted()) {
            present.add(id.node());
            Slot s = slots.get(id.node());
            if (s != null && !s.id.equals(id)) {
                lose(s, "같은 자리에 다른 장치가 옴");
                s = null;
            }
            // 지켜볼 때는 키보드만: 마우스의 사건은 단축키와 무관하다
            boolean wanted = mode == InputWire.HOLDING || (mode == InputWire.WATCHING && id.keyboard());
            Long retry = refused.get(id.node());
            if (s == null && wanted && (retry == null || now - retry >= 0)) s = open(id);
            if (s != null && mode == InputWire.HOLDING && !s.grabbed && s.down.isEmpty()) tryGrab(s);
        }
        for (Slot s : new ArrayList<>(slots.values())) if (!present.contains(s.id.node())) lose(s, "장치가 사라짐");
        refused.keySet().retainAll(present);
    }

    private Slot open(ExternalDevices.Identity id) {
        Device d = devices.open(id);
        refused.remove(id.node());
        if (d == null) {
            refused.put(id.node(), now + RETRY_NS);
            Log.w(TAG, "열지 못함: " + label(id));
            return null;
        }
        BitSet down = d.keysDown();
        if (down == null) {
            Log.w(TAG, "눌린 키를 읽지 못함: 없는 것으로 보고 사건으로만 따라감 — " + label(id));
            down = new BitSet();
        }
        Slot s = new Slot(id, d, down);
        slots.put(id.node(), s);
        Log.i(TAG, "엶: " + label(id) + (down.isEmpty() ? "" : " (눌린 키 " + down.cardinality() + "개: 뗄 때까지 독점을 미룸)"));
        return s;
    }

    private void tryGrab(Slot s) {
        if (!s.dev.grab()) {
            Log.w(TAG, "독점하지 못함: " + label(s.id));
            refused.put(s.id.node(), now + RETRY_NS);
            forget(s);
            return;
        }
        // 독점하기 직전에 와 있던 사건은 안드로이드도 받았다. 그중에 누름이 있으면 안드로이드는 그 뗌을 못 받게 된다: 닫고 뗄 때까지 미룬다
        int n;
        while ((n = s.dev.read(buf)) > 0) {
            for (int at = 0; at + record <= n; at += record) {
                if (u16(at + record - 8) == InputWire.EV_KEY && i32(at + record - 4) != 0) {
                    reopen(s, "독점하는 틈에 키가 눌림", false);
                    return;
                }
            }
        }
        if (n < 0) {
            lose(s, "장치가 사라짐");
            return;
        }
        s.grabbed = true;
        s.index = usedIndex.nextClearBit(0);
        usedIndex.set(s.index);
        out.device(s.index, s.id.kind(), true);
        Log.i(TAG, "독점: " + label(s.id));
    }

    /** 닫았다 다시 연다: 눌린 키를 커널에서 새로 읽는다. grabNow 면 눌린 키가 없을 때 바로 독점한다 (아니면 다음 {@link #tick}) */
    private void reopen(Slot s, String why, boolean grabNow) {
        lose(s, why);
        Slot again = open(s.id);
        if (again != null && grabNow && mode == InputWire.HOLDING && again.down.isEmpty()) tryGrab(again);
    }

    private void lose(Slot s, String why) {
        Log.i(TAG, why + ": " + label(s.id));
        forget(s);
    }

    private void forget(Slot s) {
        s.dev.close();
        slots.remove(s.id.node());
        if (!s.grabbed) return;
        out.device(s.index, s.id.kind(), false);
        usedIndex.clear(s.index);
    }

    private void closeAll() {
        for (Slot s : new ArrayList<>(slots.values())) forget(s);
        refused.clear();
    }

    // ================= 보내기 =================
    private void dropClient(String why) {
        Log.i(TAG, "연결을 끊음 (" + why + ")");
        release(why);
        out.clear();
        client.close();
        client = null;
    }

    /** 모아 둔 것과, 바뀌었으면 상태를 보낸다. 밖에서 부르는 메서드는 모두 이것으로 끝난다 */
    private void announce() {
        if (client == null) {
            out.clear();
            return;
        }
        int grabbed = 0;
        for (Slot s : slots.values()) if (s.grabbed) grabbed++;
        if (mode != sentMode || slots.size() != sentOpen || grabbed != sentGrabbed) {
            sentMode = mode;
            sentOpen = slots.size();
            sentGrabbed = grabbed;
            out.state(mode, sentOpen, grabbed);
            Log.i(TAG, "상태 " + (mode == InputWire.IDLE ? "쉼" : mode == InputWire.HOLDING ? "쥠" : "지켜봄") + ", 열린 장치 " + sentOpen + ", 독점 " + grabbed);
        }
        if (out.length() == 0) return;
        boolean ok = client.send(out.bytes(), out.length());
        out.clear();
        if (!ok) dropClient("앱이 받지 않음");
    }

    private static String label(ExternalDevices.Identity id) {
        return id.node() + " '" + id.name() + "'" + (id.keyboard() ? " 키보드" : "") + (id.mouse() ? " 마우스" : "");
    }

    /** 커널의 기록은 이 기계의 바이트 순서다 (arm·x86 모두 little-endian) */
    private int u16(int i) { return (buf[i] & 0xff) | (buf[i + 1] & 0xff) << 8; }
    private int i32(int i) { return u16(i) | u16(i + 2) << 16; }
}
