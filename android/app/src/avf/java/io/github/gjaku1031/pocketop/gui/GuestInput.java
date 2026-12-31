package io.github.gjaku1031.pocketop.gui;

import android.util.Log;

import io.github.gjaku1031.pocketop.relay.InputRecord;
import io.github.gjaku1031.pocketop.relay.Relay;
import io.github.gjaku1031.pocketop.relay.RelayDialer;
import io.github.gjaku1031.pocketop.relay.RelayLink;

import java.io.DataInputStream;
import java.io.IOException;

/**
 * 마우스와 키보드를 게스트에 보낸다 (docs/avf/PROTOCOL.md "입력", 7002). 부르는 쪽은 줄에 넣기만 하고 막히지 않는다. 보내는 스레드는 하나다.
 * <p>
 * 게스트가 늦으면 이어진 움직임은 마지막 자리 하나로 줄인다. 그래도 줄이 차면 모두 버리고 "눌린 것을 모두 뗌" 하나만 보낸다: 뗀 것만 잃어
 * 키가 눌린 채 남는 것보다 낫다. 붙어 있지 않을 때 온 것도 버린다. 늦게 들어가면 엉뚱한 곳을 누른다
 */
final class GuestInput implements AutoCloseable {
    /** 줄에 두는 가장 많은 수. 사람의 손으로는 게스트가 몇 초를 멎어야 찬다 */
    static final int LIMIT = 512;
    /** 붙지 못했을 때 다시 걸기까지 (ms) */
    private static final int AGAIN_MS = 500;
    /** 붙은 뒤 게스트의 첫 기록을 기다리는 한도 (ms) */
    private static final int GREET_MS = 5000;

    private final RelayDialer dialer;
    private final Thread thread;

    // 아래는 모두 this 를 쥐고. 줄의 한 칸은 {op, code, x, y}
    private final int[][] queue = new int[LIMIT][4];
    private int queued;
    private boolean up, linked, closed;
    /** 게스트가 마지막으로 알아야 할 마우스의 자리. 모르면 null: 새로 붙은 게스트의 마우스는 딴 데 있어 버튼보다 먼저 옮긴다 */
    private int[] pointer;
    private ScreenFit fit;

    /** @param dialer 게스트에 거는 길 */
    GuestInput(RelayDialer dialer) {
        this.dialer = dialer;
        thread = new Thread(this::run, "pocketop-input");
        thread.setDaemon(true);
        thread.start();
    }

    /** 게스트가 받을 수 있나 */
    synchronized void machine(boolean up) {
        this.up = up;
        notifyAll();
    }

    /** 창의 픽셀을 게스트의 자리로 옮기는 셈. 정해지기 전의 움직임은 버린다 */
    synchronized void fit(ScreenFit fit) { this.fit = fit; }

    synchronized void move(int px, int py) {
        if (fit == null) return;
        pointer = new int[] {fit.x(px), fit.y(py)};
        if (queued > 0 && queue[queued - 1][0] == InputRecord.MOVE) queued--;
        put(InputRecord.MOVE, 0, pointer[0], pointer[1]);
    }

    /** evdev 버튼 번호와 1 누름 · 0 뗌 */
    void button(int button, int down) { put(InputRecord.BUTTON, button, down, 0); }

    /** 휠. 한 칸이 120, 양수는 아래·오른쪽. 게스트의 세로는 위가 양수다 */
    void axis(int vertical, int horizontal) { put(InputRecord.WHEEL, 0, horizontal, -vertical); }

    /** evdev 키 번호와 1 누름 · 0 뗌 */
    void key(int code, int down) { put(InputRecord.KEY, code, down, 0); }

    /** 눌린 것을 모두 뗀다: 모니터가 없어지면 떼는 것이 오지 않을 수 있다 */
    void release() { put(InputRecord.RESET, 0, 0, 0); }

    private synchronized void put(int op, int code, int x, int y) {
        if (!linked) return;
        if (queued == LIMIT) {
            Log.w(DesktopCodes.TAG, "게스트가 입력을 받지 않아 밀린 " + queued + "개를 버림");
            queued = 0;
            add(InputRecord.RESET, 0, 0, 0);
            if (pointer != null) add(InputRecord.MOVE, 0, pointer[0], pointer[1]);
        }
        add(op, code, x, y);
        notifyAll();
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
        boolean told = false;   // 게스트가 뜨는 동안 0.5초마다 같은 줄을 남기지 않는다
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
        byte[] out = new byte[LIMIT * 2 * InputRecord.SIZE];
        synchronized (this) {
            queued = 0;
            linked = true;
            if (pointer != null) add(InputRecord.MOVE, 0, pointer[0], pointer[1]);
        }
        try {
            for (int n; (n = take(out)) > 0; ) l.output().write(out, 0, n);
        } finally {
            synchronized (this) { linked = false; }
        }
    }

    /** 줄에 있는 것을 모두 꺼낸다. 하나마다 묶음의 끝을 붙인다: 게스트는 그때 데스크탑에 넘긴다. 그만 보낼 때면 0 */
    private synchronized int take(byte[] out) {
        try {
            while (up && !closed && queued == 0) wait();
        } catch (InterruptedException e) {
            return 0;
        }
        if (!up || closed) return 0;
        int at = 0;
        for (int i = 0; i < queued; i++, at += 2 * InputRecord.SIZE) {
            InputRecord.put(out, at, queue[i][0], 0, queue[i][1], queue[i][2], queue[i][3]);
            InputRecord.put(out, at + InputRecord.SIZE, InputRecord.SYN, 0, 0, 0, 0);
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
