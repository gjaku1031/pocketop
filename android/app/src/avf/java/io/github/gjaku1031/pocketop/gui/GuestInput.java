package io.github.gjaku1031.pocketop.gui;

import android.util.Log;

import io.github.gjaku1031.pocketop.evdev.EvdevKeys;
import io.github.gjaku1031.pocketop.relay.InputRecord;
import io.github.gjaku1031.pocketop.relay.Relay;
import io.github.gjaku1031.pocketop.relay.RelayDialer;
import io.github.gjaku1031.pocketop.relay.RelayLink;

import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * 마우스와 키보드를 게스트에 보낸다 (docs/avf/PROTOCOL.md "입력", 7002). 부르는 쪽은 줄에 넣기만 하고 막히지 않는다. 보내는 스레드는 하나다.
 * <p>
 * 게스트가 늦으면 이어진 움직임은 마지막 자리 하나로 줄인다. 그래도 줄이 차면 모두 버리고 "눌린 것을 모두 뗌" 하나만 보낸다: 뗀 것만 잃어
 * 키가 눌린 채 남는 것보다 낫다. 붙어 있지 않을 때 온 것도 버린다. 늦게 들어가면 엉뚱한 곳을 누른다. 끊긴 것은 읽는 스레드가 바로 안다:
 * 써 보고서야 알면 relay 만 다시 뜬 뒤의 첫 키나 클릭이 사라진다
 * <p>
 * 다른 길로 가는 글자({@link DesktopText})도 이 줄에 선다 ({@link #after}). 차례는 시간이 아니라 답으로 지킨다: 게스트가 앞의 누름을 커널에
 * 넣었다고 답한 뒤에야 글자의 일을 하고, 그 일이 끝나야 뒤의 것을 보낸다. 게스트가 늦으면 모두 밀릴 뿐 앞지르지 않는다. 뗌만 다르다: 누름만
 * 가고 뗌이 밀리면 프로그램은 누르고 있는 줄 알고 그 글자를 되풀이하므로, 누름 뒤의 할 일을 앞지른다. 수식키의 뗌은 뒤의 키의 뜻을 바꾸므로 차례를
 * 지킨다
 */
final class GuestInput implements AutoCloseable {
    /** 줄에 두는 가장 많은 수. 게스트가 {@link #STUCK_MS} 동안 멎고 그동안 쉬지 않고 쳐도 차지 않는다 */
    static final int LIMIT = 4096;
    /** 이만큼 답이 없으면 그 이음은 못 쓰는 것으로 보고 버린다 (ms) */
    static final int STUCK_MS = 10_000;
    /** 붙지 못했거나 끊긴 뒤 다시 걸기까지 (ms). 그동안 친 것은 사라지므로 짧게 */
    private static final int AGAIN_MS = 200;
    /** 붙은 뒤 게스트의 첫 기록을 기다리는 한도 (ms) */
    private static final int GREET_MS = 5000;

    private final RelayDialer dialer;

    // 아래는 모두 this 를 쥐고. 줄의 한 칸은 {op, code, x, y} 이거나, 앞의 것을 다 보낸 뒤에 할 일이다
    private final int[][] queue = new int[LIMIT][4];
    private final Runnable[] tasks = new Runnable[LIMIT];
    private int queued;
    private boolean up, closed;
    /** 지금 이음. 없거나 끊겼으면 null */
    private RelayLink link;
    /** 게스트가 마지막으로 알아야 할 마우스의 자리. 모르면 null: 새로 붙은 게스트의 마우스는 딴 데 있어 버튼보다 먼저 옮긴다 */
    private int[] pointer;
    private ScreenFit fit;
    /** 이 이음에 물은 수와 마지막으로 답이 온 물음 */
    private int asked, answered;
    /** 마지막으로 물은 때 ({@link System#nanoTime}) */
    private long askedAt;
    /** 하고 있는 일. 끝날 때까지 줄의 다음 것은 가지 않는다 */
    private Runnable running;
    /** 누름을 보냈고 뗌은 아직인 키 */
    private final BitSet held = new BitSet();
    /** 줄을 앞질러 뗄 키 */
    private final List<Integer> early = new ArrayList<>();

    /** @param dialer 게스트에 거는 길 */
    GuestInput(RelayDialer dialer) {
        this.dialer = dialer;
        start(this::run, "pocketop-input");
        start(this::work, "pocketop-in-txt");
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
    synchronized void fit(ScreenFit fit) { this.fit = fit; }

    synchronized void move(int px, int py) {
        if (fit == null) return;
        pointer = new int[] {fit.x(px), fit.y(py)};
        if (queued > 0 && tasks[queued - 1] == null && queue[queued - 1][0] == InputRecord.MOVE) queued--;
        put(InputRecord.MOVE, 0, pointer[0], pointer[1]);
    }

    /** evdev 버튼 번호와 1 누름 · 0 뗌 */
    void button(int button, int down) { put(InputRecord.BUTTON, button, down, 0); }

    /** 휠. 한 칸이 120, 양수는 아래·오른쪽. 게스트의 세로는 위가 양수다 */
    void axis(int vertical, int horizontal) { put(InputRecord.WHEEL, 0, horizontal, -vertical); }

    /** evdev 키 번호와 1 누름 · 0 뗌 */
    synchronized void key(int code, int down) {
        if (down == 1 || modifier(code)) put(InputRecord.KEY, code, down, 0);
        else lift(code);
    }

    /** 그것만으로는 글을 바꾸지 않는 키 (evdev 번호) */
    static boolean modifier(int code) { return EvdevKeys.modifier(EvdevKeys.keyCode(code)); }

    /** 뗌은 그 누름과, 누름 뒤의 첫 할 일 사이에 넣는다 */
    private void lift(int code) {
        if (!room()) return;
        int press = queued - 1;
        while (press >= 0 && (tasks[press] != null || queue[press][0] != InputRecord.KEY || queue[press][1] != code)) press--;
        if (press < 0 && running != null && held.get(code)) {
            held.clear(code);
            early.add(code);
        } else {
            int at = press + 1;
            while (at < queued && tasks[at] == null) at++;
            add(InputRecord.KEY, code, 0, 0);
            int[] last = queue[queued - 1];
            for (int i = queued - 1; i > at; i--) {
                queue[i] = queue[i - 1];
                tasks[i] = tasks[i - 1];
            }
            queue[at] = last;
            tasks[at] = null;
        }
        notifyAll();
    }

    /** 눌린 것을 모두 뗀다: 모니터가 없어지면 떼는 것이 오지 않을 수 있다 */
    void release() { put(InputRecord.RESET, 0, 0, 0); }

    /**
     * 앞의 누름을 게스트의 커널이 받은 뒤에 할 일을 줄에 넣는다. 한 스레드가 차례로 하고, 끝날 때까지 뒤의 것은 기다린다.
     *
     * @param task 다른 길로 보내는 것 ({@link DesktopText})
     */
    synchronized void after(Runnable task) {
        if (!room()) return;
        tasks[queued++] = task;
        notifyAll();
    }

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
        }
        return true;
    }

    private void add(int op, int code, int x, int y) {
        tasks[queued] = null;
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
            queued = asked = answered = 0;
            held.clear();
            early.clear();
            link = l;
            if (pointer != null) add(InputRecord.MOVE, 0, pointer[0], pointer[1]);
        }
        start(() -> watch(l), "pocketop-in-end");
        byte[] out = new byte[(LIMIT * 2 + 1) * InputRecord.SIZE];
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
        if (link == l) link = null;
        notifyAll();
    }

    /**
     * 보낼 것을 다음 할 일까지 꺼낸다. 하나마다 묶음의 끝을 붙인다: 게스트는 그때 데스크탑에 넘긴다. 글을 바꾸는 누름이 있으면 끝에 물음을 붙인다.
     *
     * @param out 보낼 바이트
     * @return 바이트의 수. 그만 보낼 때면 -1
     * @throws IOException 게스트가 물음에 답하지 않음
     */
    private synchronized int take(RelayLink l, byte[] out) throws IOException {
        try {
            while (true) {
                if (!up || closed || link != l) return -1;
                if (!early.isEmpty()) return takeEarly(out);
                if (running != null || queued == 0) {
                    wait();
                } else if (tasks[0] == null) {
                    break;
                } else if (answered == asked) {
                    running = tasks[0];
                    drop(1);
                    notifyAll();
                } else {
                    long left = askedAt + TimeUnit.MILLISECONDS.toNanos(STUCK_MS) - System.nanoTime();
                    if (left <= 0) throw new IOException("the guest took no input for " + STUCK_MS + " ms");
                    TimeUnit.NANOSECONDS.timedWait(this, left);
                }
            }
        } catch (InterruptedException e) {
            return -1;
        }
        int at = 0, i = 0;
        boolean pressed = false;
        for (; i < queued && tasks[i] == null; i++) {
            int[] e = queue[i];
            at = event(out, at, e[0], e[1], e[2], e[3]);
            if (e[0] == InputRecord.KEY) held.set(e[1], e[2] == 1);
            else if (e[0] == InputRecord.RESET) held.clear();
            pressed |= e[2] == 1 && (e[0] == InputRecord.KEY && !modifier(e[1]) || e[0] == InputRecord.BUTTON);
        }
        drop(i);
        if (pressed) {
            InputRecord.put(out, at, InputRecord.PING, 0, 0, ++asked, 0);
            askedAt = System.nanoTime();
            at += InputRecord.SIZE;
        }
        return at;
    }

    private int takeEarly(byte[] out) {
        int at = 0;
        for (int code : early) at = event(out, at, InputRecord.KEY, code, 0, 0);
        early.clear();
        return at;
    }

    private static int event(byte[] out, int at, int op, int code, int x, int y) {
        InputRecord.put(out, at, op, 0, code, x, y);
        InputRecord.put(out, at + InputRecord.SIZE, InputRecord.SYN, 0, 0, 0, 0);
        return at + 2 * InputRecord.SIZE;
    }

    /** 줄의 앞을 비운다 */
    private void drop(int n) {
        queued -= n;
        for (int to = 0; to < queued; to++) {
            tasks[to] = tasks[to + n];
            System.arraycopy(queue[to + n], 0, queue[to], 0, 4);
        }
    }

    /** 줄의 일을 하는 스레드. 보내는 스레드가 하면 일이 막힌 동안 뗌도 가지 못한다 */
    private void work() {
        while (true) {
            Runnable task;
            synchronized (this) {
                try {
                    while (running == null && !closed) wait();
                } catch (InterruptedException e) {
                    return;
                }
                if (running == null) return;
                task = running;
            }
            try {
                task.run();
            } finally {
                synchronized (this) {
                    running = null;
                    notifyAll();
                }
            }
        }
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
