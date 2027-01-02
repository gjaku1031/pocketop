package io.github.gjaku1031.pocketop.gui;

import android.util.Log;

import io.github.gjaku1031.pocketop.phoneoutput.PhoneOutputLayout;
import io.github.gjaku1031.pocketop.relay.InputRecord;
import io.github.gjaku1031.pocketop.relay.Relay;
import io.github.gjaku1031.pocketop.relay.RelayDialer;
import io.github.gjaku1031.pocketop.relay.RelayLink;

import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;

/**
 * 마우스와 키보드를 게스트에 보낸다 (docs/avf/PROTOCOL.md "입력", 7002). 부르는 쪽은 줄에 넣기만 하고 막히지 않는다. 보내는 스레드는 하나다.
 * <p>
 * 게스트가 늦으면 이어진 움직임은 마지막 자리 하나로 줄인다. 그래도 줄이 차면 모두 버리고 "눌린 것을 모두 뗌" 하나만 보낸다: 뗀 것만 잃어
 * 키가 눌린 채 남는 것보다 낫다. 붙어 있지 않을 때 온 것도 버린다. 늦게 들어가면 엉뚱한 곳을 누른다. 끊긴 것은 읽는 스레드가 바로 안다:
 * 써 보고서야 알면 relay 만 다시 뜬 뒤의 첫 키나 클릭이 사라진다
 * <p>
 * 무엇을 언제 넣을지는 {@link InputOrder} 가 정한다. 다른 길로 가는 글자({@link ImeLine})는 앞의 키를 게스트의 커널이 받았는지 여기서 묻는다
 * ({@link #ask})
 */
final class GuestInput implements AutoCloseable {
    /** 줄에 두는 가장 많은 수 */
    static final int LIMIT = 4096;
    /** 붙지 못했거나 끊긴 뒤 다시 걸기까지 (ms). 그동안 친 것은 사라지므로 짧게 */
    private static final int AGAIN_MS = 200;
    /** 붙은 뒤 게스트의 첫 기록을 기다리는 한도 (ms) */
    private static final int GREET_MS = 5000;

    private final RelayDialer dialer;

    // 아래는 모두 this 를 쥐고. 줄의 한 칸은 {op, code, x, y} 다
    private final int[][] queue = new int[LIMIT][4];
    private int queued;
    private boolean up, closed;
    /** 지금 이음. 없거나 끊겼으면 null */
    private RelayLink link;
    /** 게스트가 마지막으로 알아야 할 마우스의 자리. 모르면 null: 새로 붙은 게스트의 마우스는 딴 데 있어 버튼보다 먼저 옮긴다 */
    private int[] pointer;
    /** 그 자리의 {폰이면 1, 가로 픽셀, 세로 픽셀}. 화면의 배치가 바뀌면 다시 센다 */
    private int[] spot;
    private ScreenFit fit;
    private PhoneOutputLayout layout;
    private int phoneW, phoneH;
    /** 위의 넷으로 만든다. fit 이 없으면 null */
    private PointerMap map;
    /** 물은 수와 마지막으로 답이 온 물음. 이음이 바뀌어도 이어 센다 */
    private int asked, answered;

    /** @param dialer 게스트에 거는 길 */
    GuestInput(RelayDialer dialer) {
        this.dialer = dialer;
        start(this::run, "pocketop-input");
    }

    private static void start(Runnable body, String name) {
        Thread t = new Thread(body, name);
        t.setDaemon(true);
        t.start();
    }

    /** 게스트가 받을 수 있나 */
    synchronized void machine(boolean up) {
        this.up = up;
        notifyAll();
    }

    /** 창의 픽셀을 게스트의 자리로 옮기는 셈. 정해지기 전의 움직임은 버린다 */
    synchronized void fit(ScreenFit fit) {
        this.fit = fit;
        map = new PointerMap(fit, layout, phoneW, phoneH);
    }

    /**
     * KWin 이 놓은 배치와 둘째 화면의 크기. 배치가 바뀐 뒤에 부른다: 마우스가 보이던 자리에 그대로 있게 다시 알린다.
     *
     * @param layout 배치. 둘째가 없으면 null
     * @param w      둘째 화면의 너비 (px)
     * @param h      높이
     */
    synchronized void screens(PhoneOutputLayout layout, int w, int h) {
        this.layout = layout;
        phoneW = w;
        phoneH = h;
        if (fit == null) return;
        map = new PointerMap(fit, layout, w, h);
        if (spot != null && !move(spot[0], spot[1], spot[2])) spot = pointer = null;   // 폰에 있었는데 폰이 없어졌다
    }

    /**
     * 키나 마우스 하나를 줄에 넣는다 ({@link InputOrder.Desktop}).
     *
     * @param code {@link DesktopCodes#T_MOVE} 창의 자리 · {@link DesktopCodes#T_BUTTON}·{@link DesktopCodes#T_KEY} evdev 번호와 1 누름 0 뗌 ·
     *             {@link DesktopCodes#T_AXIS} 세로와 가로. 한 칸이 120 이고 양수는 아래·오른쪽이다 ·
     *             {@link DesktopCodes#T_PHONE_MOVE}·{@link DesktopCodes#T_PHONE_DOWN}·{@link DesktopCodes#T_PHONE_UP} 둘째 화면의 자리.
     *             손가락은 그 자리의 왼쪽 버튼이다
     * @param a    그 종류의 첫 값
     * @param b    그 종류의 둘째 값
     */
    void input(int code, int a, int b) {
        switch (code) {
            case DesktopCodes.T_MOVE: move(0, a, b); break;
            case DesktopCodes.T_PHONE_MOVE: move(1, a, b); break;
            case DesktopCodes.T_PHONE_DOWN: finger(a, b); break;
            case DesktopCodes.T_PHONE_UP: put(InputRecord.BUTTON, GuiClient.BTN_LEFT, 0, 0); break;
            case DesktopCodes.T_BUTTON: put(InputRecord.BUTTON, a, b, 0); break;
            case DesktopCodes.T_AXIS: put(InputRecord.WHEEL, 0, b, -a); break;   // 게스트의 세로는 위가 양수다
            case DesktopCodes.T_KEY: put(InputRecord.KEY, a, b, 0); break;
            default: throw new IllegalArgumentException("input " + code);
        }
    }

    private synchronized void finger(int px, int py) {
        if (!move(1, px, py)) return;   // 둘째 화면이 어디에 놓였는지 아직 모른다: 모니터의 마우스 자리를 누르면 안 된다
        put(InputRecord.BUTTON, GuiClient.BTN_LEFT, 1, 0);
    }

    private synchronized boolean move(int phone, int px, int py) {
        int[] to = map == null ? null : phone == 0 ? map.monitor(px, py) : map.phone(px, py);
        if (to == null) return false;
        spot = new int[] {phone, px, py};
        pointer = to;
        if (queued > 0 && queue[queued - 1][0] == InputRecord.MOVE) queued--;
        put(InputRecord.MOVE, 0, pointer[0], pointer[1]);
        return true;
    }

    /**
     * 지금까지 넣은 것을 게스트의 커널이 받았는지 묻는다. 막히지 않는다.
     *
     * @return {@link #passed} 에 줄 번호
     */
    synchronized int ask() {
        if (!room()) return answered;   // 넣은 것이 이미 사라졌다
        add(InputRecord.PING, 0, ++asked, 0);
        notifyAll();
        return asked;
    }

    /** 그 물음의 답이 오거나 이음이 끊길 때까지 막힌다 */
    synchronized void passed(int ask) throws InterruptedException { while (answered - ask < 0 && !closed) wait(); }

    private synchronized void put(int op, int code, int x, int y) {
        if (!room()) return;
        add(op, code, x, y);
        notifyAll();
    }

    /** 한 칸을 비운다. 붙어 있지 않으면 거짓 */
    private boolean room() {
        if (link == null) return false;
        if (queued == LIMIT) {
            Log.w(DesktopCodes.TAG, "게스트가 입력을 받지 않아 밀린 " + queued + "개를 버림");
            queued = 0;
            add(InputRecord.RESET, 0, 0, 0);
            if (pointer != null) add(InputRecord.MOVE, 0, pointer[0], pointer[1]);
            if (answered != asked) add(InputRecord.PING, 0, asked, 0);   // 버린 물음에 막힌 글자를 놓는다
        }
        return true;
    }

    private void add(int op, int code, int x, int y) {
        int[] e = queue[queued++];
        e[0] = op;
        e[1] = code;
        e[2] = x;
        e[3] = y;
    }

    @Override public synchronized void close() {
        closed = true;
        notifyAll();
    }

    private void run() {
        boolean told = false;   // 게스트가 뜨는 동안 같은 줄을 거듭 남기지 않는다
        while (awaitUp()) {
            try (RelayLink l = dialer.dial(Relay.INPUT)) {
                greet(l);
                Log.i(DesktopCodes.TAG, "입력이 게스트에 붙음");
                told = false;
                send(l);
            } catch (IOException e) {
                if (!told) Log.w(DesktopCodes.TAG, "입력이 게스트에 붙지 못했거나 끊김", e);
                told = true;
            }
            rest();
        }
    }

    /** 게스트가 먼저 보내는 기록 하나를 읽는다: 이것이 와야 받을 장치가 다 만들어진 것이다 */
    private static void greet(RelayLink l) throws IOException {
        l.readTimeout(GREET_MS);
        byte[] b = new byte[InputRecord.SIZE];
        new DataInputStream(l.input()).readFully(b);
        if (b[0] != InputRecord.PING || b[2] != InputRecord.FORMAT) throw new IOException("unknown input format " + b[0] + "/" + b[2]);
    }

    /** 끊기거나 멈출 때까지 보낸다 */
    private void send(RelayLink l) throws IOException {
        l.readTimeout(0);
        synchronized (this) {
            queued = 0;
            link = l;
            if (pointer != null) add(InputRecord.MOVE, 0, pointer[0], pointer[1]);
        }
        start(() -> watch(l), "pocketop-in-end");
        byte[] out = new byte[LIMIT * 2 * InputRecord.SIZE];
        try {
            for (int n; (n = take(l, out)) >= 0; ) l.output().write(out, 0, n);
        } finally {
            gone(l);
        }
    }

    /** 끊길 때까지 읽는다. 게스트는 물음의 답만 보낸다 */
    private void watch(RelayLink l) {
        try {
            DataInputStream in = new DataInputStream(l.input());
            for (byte[] b = new byte[InputRecord.SIZE]; ; ) {
                in.readFully(b);
                if (b[0] == InputRecord.PING) answered(l, InputRecord.x(b));
            }
        } catch (EOFException e) {
            Log.w(DesktopCodes.TAG, "게스트가 입력을 끊음");
        } catch (IOException e) {
            // 우리가 닫았거나 끊겼다. 끊긴 까닭은 보내는 쪽이 남긴다
        }
        gone(l);
    }

    private synchronized void answered(RelayLink l, int number) {
        if (link != l) return;
        answered = number;
        notifyAll();
    }

    private synchronized void gone(RelayLink l) {
        if (link == l) {
            link = null;
            answered = asked;   // 답할 쪽이 없다
        }
        notifyAll();
    }

    /**
     * 줄에 있는 것을 모두 꺼낸다. 하나마다 묶음의 끝을 붙인다: 게스트는 그때 데스크탑에 넘긴다.
     *
     * @param out 보낼 바이트
     * @return 바이트의 수. 그만 보낼 때면 -1
     */
    private synchronized int take(RelayLink l, byte[] out) {
        try {
            while (queued == 0 && up && !closed && link == l) wait();
        } catch (InterruptedException e) {
            return -1;
        }
        if (!up || closed || link != l) return -1;
        int at = 0;
        for (int i = 0; i < queued; i++) {
            int[] e = queue[i];
            InputRecord.put(out, at, e[0], 0, e[1], e[2], e[3]);
            at += InputRecord.SIZE;
            if (e[0] == InputRecord.PING) continue;
            InputRecord.put(out, at, InputRecord.SYN, 0, 0, 0, 0);
            at += InputRecord.SIZE;
        }
        queued = 0;
        return at;
    }

    private synchronized boolean awaitUp() {
        try {
            while (!up && !closed) wait();
        } catch (InterruptedException e) {
            return false;
        }
        return !closed;
    }

    private synchronized void rest() {
        try {
            if (up && !closed) wait(AGAIN_MS);
        } catch (InterruptedException e) {
            closed = true;
        }
    }
}
