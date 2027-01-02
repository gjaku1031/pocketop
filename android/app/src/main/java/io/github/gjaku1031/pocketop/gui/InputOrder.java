package io.github.gjaku1031.pocketop.gui;

import android.util.Log;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.ListIterator;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * 데스크탑으로 가는 키·마우스와 조합한 글자를 친 차례대로 넣는다. 둘은 KWin 에 다른 길로 닿는다: 키와 마우스는 컴포지터가, 글자는 게스트의
 * {@code pocketop-ime} 가 넣는다 (ADR-0008). 그래서 앞의 것이 들어갔다는 답을 받고서야 뒤의 것을 보낸다. 폰이 바쁘면 모두 밀릴 뿐 앞지르지 않는다 (F-55).
 * <ul>
 * <li>완성된 글자({@code 'C'}) 뒤의 누름은 KWin 이 그 글자를 처리했다는 답을 기다린다.
 * <li>누름 뒤의 글자는 KWin 이 거기까지 왔다는 답(빈 {@code 'C'})과 프로그램이 그 키를 처리할 틈({@link #GAP_MS})을 기다린다.
 * <li>기다리는 글자가 없으면 줄을 거치지 않고 부른 스레드에서 바로 보낸다: 영문만 치면 늦어질 것이 없다.
 * </ul>
 * 키의 뗌, 마우스의 움직임과 휠은 기다리는 글자를 앞지른다. 뗌이 막히면 프로그램이 그 키를 되풀이하고, 움직임이 막히면 커서가 멈춘다.
 * 수식키의 뗌은 앞지르지 않는다: 줄에 있는 키가 그 수식키를 잃는다. 줄에 마우스의 누름이 있으면 움직임과 뗌도 그 뒤에 선다: 누른 자리와 끌기가 그대로다
 */
final class InputOrder {
    /**
     * 답을 기다리는 한도 (ms). 넘으면 입력기가 멎은 것으로 보고, 답이 다시 올 때까지 기다리지 않는다: 입력기만 영영 멎었을 때 키보드가 막히는 것은
     * 이만큼 한 번이다. KWin 이 2초 멎는 것까지는 차례를 지켜야 한다
     */
    static final int STUCK_MS = 3000;
    /**
     * 누름이 KWin 을 지난 뒤 글자를 넣기까지 (ms). Qt 는 받은 키를 제 줄에 세우고 입력기의 글자는 바로 넣어서, 둘을 한꺼번에 받으면 글자가 먼저
     * 들어간다. 사람의 손은 이보다 느려 밀린 것을 몰아 보낼 때만 기다린다 (F-194, UPSTREAM.md U-71)
     */
    static final int GAP_MS = 30;
    /** 글자를 넣은 지 이 안이면 누름마다 미리 묻는다 (ms): 다음 글자가 기다리지 않는다. 넘으면 다음 글자가 왔을 때 묻는다 */
    static final int RECENT_MS = 10_000;
    /** 줄에 두는 가장 많은 수. 넘으면 모두 버리고 눌린 것을 뗀다. 한도만큼 막힌 동안 쉬지 않고 쳐도 차지 않는다 (움직임은 하나로 줄인다) */
    static final int LIMIT = 4096;
    /** 멎은 입력기에 답 없이 더 보내는 줄의 수. 소켓이 차면 쓰는 것이 막혀 키보드도 막힌다. 넘은 글자는 버리고, 넘은 물음은 다음 글자가 묻는다 */
    static final int UNREAD = 100;

    /** 줄에 모아 두는 휠의 한도 (한 칸 = 120) */
    static final int WHEEL = 3 * 120;

    /** 게스트 {@code pocketop-ime} 의 제어 소켓에 붙은 것 */
    interface Ime extends Closeable {
        /** @return 답이 오는 쪽 */
        InputStream input() throws IOException;
        /** @return 글자를 쓰는 쪽 */
        OutputStream output() throws IOException;
    }

    /** {@link Ime} 에 붙는 법 */
    interface Dialer {
        /** @return 새 이음 */
        Ime dial() throws IOException;
    }

    /** 컴포지터에 넣는 쪽 */
    interface Desktop {
        /**
         * 키나 마우스 하나를 넣는다. 막히지 않아야 한다.
         *
         * @param code {@link DesktopCodes#T_KEY} 같은 종류
         * @param a    그 종류의 첫 값
         * @param b    그 종류의 둘째 값
         */
        void input(int code, int a, int b);
    }

    /** 리눅스 키 번호: Shift·Ctrl·Alt·Super 의 양쪽과 Caps Lock */
    private static final Set<Integer> MODIFIERS = Set.of(42, 54, 29, 97, 56, 100, 125, 126, 58);
    /** {@link #held} 에서 폰 화면의 손가락. 키와 버튼의 번호는 양수다 */
    private static final int FINGER = -1;

    /** 줄의 한 칸. text 가 있으면 글자이고 code 는 pocketop-ime 의 줄 종류다 */
    private record Step(int code, int a, int b, String text) { }

    private final Desktop desktop;
    private final Dialer dialer;
    private final int stuckMs, gapMs;

    // 아래는 모두 this 를 쥐고
    private final LinkedList<Step> queue = new LinkedList<>();
    /** 누름은 보냈고 뗌은 아직인 키·버튼·손가락 */
    private final Set<Integer> held = new LinkedHashSet<>();
    private int fingerX, fingerY;
    private Thread worker;
    /** 일하는 스레드가 글자 하나를 넣는 중이다 (기다리는 것도) */
    private boolean writing;
    private Ime ime;
    /** 청하고 아직 받지 못한 답의 수 */
    private int owed;
    /** 그 가운데 누름을 물은 것이 있다 */
    private boolean confirming;
    /** 아직 묻지 않은 누름이 있다 */
    private boolean unasked;
    /** 한도만큼 답이 없었다. 밀린 답이 다 올 때까지 기다리지 않는다 */
    private boolean stuck;
    /** 마지막 답 뒤로 보낸 줄의 수 */
    private int unread;
    /** 입력기에 마지막으로 보낸 것이 조합 중인 글자다 */
    private boolean composing;
    /** 이때까지는 글자를 보내지 않는다. 아래와 함께 {@link System#nanoTime} */
    private long go = System.nanoTime();
    private long lastText = go - TimeUnit.MILLISECONDS.toNanos(RECENT_MS);
    /** 붙지 못한 것을 이미 남겼다 */
    private boolean told;

    /**
     * @param desktop 키와 마우스를 넣는 쪽
     * @param dialer  글자를 넣는 {@code pocketop-ime} 에 붙는 법
     */
    InputOrder(Desktop desktop, Dialer dialer) { this(desktop, dialer, STUCK_MS, GAP_MS); }

    /**
     * 시험에서 시간을 바꾸는 것.
     *
     * @param desktop 키와 마우스를 넣는 쪽
     * @param dialer  글자를 넣는 {@code pocketop-ime} 에 붙는 법
     * @param stuckMs {@link #STUCK_MS} 대신 쓸 값 (ms)
     * @param gapMs   {@link #GAP_MS} 대신 쓸 값 (ms)
     */
    InputOrder(Desktop desktop, Dialer dialer, int stuckMs, int gapMs) {
        this.desktop = desktop;
        this.dialer = dialer;
        this.stuckMs = stuckMs;
        this.gapMs = gapMs;
    }

    /**
     * 키나 마우스 하나. 기다리는 글자가 없으면 바로 간다.
     *
     * @param code {@link DesktopCodes#T_KEY}·{@code T_MOVE}·{@code T_BUTTON}·{@code T_AXIS}·{@code T_PHONE_DOWN}·{@code T_PHONE_UP}·{@code T_PHONE_MOVE}
     * @param a    그 종류의 첫 값
     * @param b    그 종류의 둘째 값
     */
    synchronized void input(int code, int a, int b) {
        Step s = new Step(code, a, b, null);
        if (up(s) && !held.contains(id(s)) && !queued(id(s))) return;   // 이미 뗐다 (reset)
        if (idle() || overtakes(s)) pass(s);
        else if (!lift(s)) add(s);
    }

    /**
     * 조합한 글자 하나. 부른 스레드는 막히지 않는다.
     *
     * @param kind {@code 'P'} 조합 중, {@code 'C'} 완성, {@code 'F'} 앱 메뉴의 검색칸 기다리기
     * @param text 글자. {@code 'P'} 의 빈 글은 조합이 없어졌다
     */
    synchronized void text(char kind, String text) { add(new Step(kind, 0, 0, text.replace('\n', ' '))); }

    /** 줄을 비우고 눌린 것을 모두 뗀다: 모니터나 데스크탑이 없어지면 떼는 것이 오지 않을 수 있다 */
    synchronized void reset() {
        queue.clear();
        for (int id : held) {
            if (id == FINGER) desktop.input(DesktopCodes.T_PHONE_UP, fingerX, fingerY);
            else desktop.input(id >= BUTTONS && id < BUTTONS_END ? DesktopCodes.T_BUTTON : DesktopCodes.T_KEY, id, 0);
        }
        held.clear();
        unasked = false;
    }

    /** evdev 의 마우스 버튼 번호 (BTN_LEFT 부터 BTN_TASK 까지). 키의 번호와 겹치지 않는다 */
    private static final int BUTTONS = 0x110, BUTTONS_END = 0x118;

    // ================= 차례 =================
    private static boolean down(Step s) {
        return s.text == null && (s.code == DesktopCodes.T_PHONE_DOWN || (s.code == DesktopCodes.T_KEY || s.code == DesktopCodes.T_BUTTON) && s.b != 0);
    }

    private static boolean up(Step s) {
        return s.text == null && (s.code == DesktopCodes.T_PHONE_UP || (s.code == DesktopCodes.T_KEY || s.code == DesktopCodes.T_BUTTON) && s.b == 0);
    }

    private static boolean move(Step s) { return s.text == null && (s.code == DesktopCodes.T_MOVE || s.code == DesktopCodes.T_PHONE_MOVE); }

    private static boolean pointer(Step s) { return s.text == null && s.code != DesktopCodes.T_KEY; }

    private static int id(Step s) { return s.code == DesktopCodes.T_PHONE_DOWN || s.code == DesktopCodes.T_PHONE_UP ? FINGER : s.a; }

    /** 그 키나 버튼의 누름이나 뗌이 줄에 있나 */
    private boolean queued(int id) {
        for (Step s : queue) if ((down(s) || up(s)) && id(s) == id) return true;
        return false;
    }

    private boolean idle() { return queue.isEmpty() && !writing; }

    /** 줄에 있는 것과 상관이 없어 먼저 가도 되나 */
    private boolean overtakes(Step s) {
        if (s.code == DesktopCodes.T_KEY) return up(s) && !MODIFIERS.contains(s.a) && !queued(s.a);
        if (down(s)) return false;
        for (Step q : queue) {
            if (pointer(q)) return false;   // 줄의 누름은 누른 자리로 가야 한다
            if (s.code == DesktopCodes.T_AXIS && q.text == null && MODIFIERS.contains(q.a)) return false;   // Ctrl+휠은 확대다
        }
        return true;
    }

    /**
     * 누름이 아직 줄에 있는 키의 뗌은 그 누름 뒤의 첫 글자 앞에 세운다. 맨 뒤에 세우면 누름이 나간 뒤 그 글자의 답을 기다리는 동안 프로그램이 키를 되풀이한다
     *
     * @return 세웠으면 true. 수식키이거나 누름 뒤에 글자가 없으면 false (차례대로 선다)
     */
    private boolean lift(Step s) {
        if (s.code != DesktopCodes.T_KEY || !up(s) || MODIFIERS.contains(s.a)) return false;
        int text = -1;
        for (ListIterator<Step> it = queue.listIterator(queue.size()); it.hasPrevious(); ) {
            Step q = it.previous();
            if (q.text != null) text = it.nextIndex();
            else if (q.code == DesktopCodes.T_KEY && q.a == s.a) {
                if (text >= 0) queue.add(text, s);
                return text >= 0;
            }
        }
        return false;
    }

    private void add(Step s) {
        if (queue.size() >= LIMIT) {
            Log.w(DesktopCodes.TAG, "데스크탑이 입력을 받지 않아 밀린 " + queue.size() + "개를 버림");
            reset();
        }
        Step last = queue.peekLast();
        if (last != null && last.text == null && last.code == s.code) {
            if (move(s)) queue.removeLast();
            if (s.code == DesktopCodes.T_AXIS) {
                queue.removeLast();
                s = new Step(s.code, wheel(last.a + s.a), wheel(last.b + s.b), null);
            }
        }
        queue.add(s);
        if (worker == null) {
            worker = new Thread(this::work, "pocketop-input");
            worker.setDaemon(true);
            worker.start();
        }
        notifyAll();
    }

    /** 줄에서 모인 휠은 이만큼까지만: 막혔다 풀릴 때 화면이 멀리 튀지 않는다 */
    private static int wheel(int v120) { return Math.max(-WHEEL, Math.min(WHEEL, v120)); }

    private synchronized void work() {
        try {
            while (true) {
                while (queue.isEmpty()) wait();
                Step s = queue.remove();
                if (s.text == null) {
                    pass(s);
                    continue;
                }
                writing = true;
                try { write((char) s.code, s.text); } finally { writing = false; }
            }
        } catch (InterruptedException e) {
            worker = null;   // 다음 것이 새로 띄운다
        }
    }

    private void pass(Step s) {
        if (down(s)) held.add(id(s));
        else if (up(s)) held.remove(id(s));
        if (s.code == DesktopCodes.T_PHONE_DOWN || s.code == DesktopCodes.T_PHONE_MOVE) {
            fingerX = s.a;
            fingerY = s.b;
        }
        desktop.input(s.code, s.a, s.b);
        if (!down(s) || MODIFIERS.contains(id(s))) return;   // 수식키는 글을 바꾸지 않는다
        if (ime != null && System.nanoTime() - lastText < TimeUnit.MILLISECONDS.toNanos(RECENT_MS)) ask();
        else unasked = true;
    }

    // ================= 글자 =================
    /** 글자 하나를 넣고, 뒤의 누름이 앞지르면 안 되는 것이면 KWin 이 처리할 때까지 기다린다 */
    private void write(char kind, String text) throws InterruptedException {
        settle();
        if (unasked) {
            ask();
            settle();
        }
        // 조합하던 것을 지웠으면 그것도 기다린다: 바로 뒤의 백스페이스가 먼저 닿으면 아직 보이는 조합 글자를 지운다
        boolean erased = kind == 'P' && text.isEmpty() && composing;
        composing = kind == 'P' && !text.isEmpty();
        lastText = System.nanoTime();
        if (!say(kind + text + (erased ? "\nC\n" : "\n")) || !erased && kind != 'C') return;
        owed++;
        settle();
    }

    /** 앞의 누름이 KWin 을 지났는지 묻는다. 답은 글자를 보낼 때 기다린다: 이어지는 키끼리는 기다릴 것이 없다 */
    private void ask() {
        unasked = owed >= UNREAD;
        if (unasked) return;
        if (stuck || !say("C\n")) return;
        owed++;
        confirming = true;
    }

    /** 청한 답이 다 오고, 누름을 물은 것이면 프로그램이 그 키를 처리할 틈까지 기다린다 */
    private void settle() throws InterruptedException {
        long until = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(stuckMs);
        while (owed > 0 && !stuck) {
            long left = until - System.nanoTime();
            if (left > 0) TimeUnit.NANOSECONDS.timedWait(this, left);
            else {
                stuck = true;
                Log.w(DesktopCodes.TAG, "입력기가 " + stuckMs + "ms 동안 답하지 않음: 답이 다시 올 때까지 기다리지 않는다 (키와 글자의 차례가 바뀔 수 있다)");
            }
        }
        for (long left; owed == 0 && (left = go - System.nanoTime()) > 0; ) TimeUnit.NANOSECONDS.timedWait(this, left);
    }

    /** 입력기에 쓴다. 이음이 끊겼으면 한 번 다시 붙는다 (데스크탑이 다시 뜨면 입력기도 새것이다) */
    private boolean say(String lines) {
        if (stuck && unread >= UNREAD) return false;
        byte[] b = lines.getBytes(StandardCharsets.UTF_8);
        for (int attempt = 0; ; attempt++) {
            try {
                if (ime == null) connect();
                ime.output().write(b);
                ime.output().flush();
                unread++;
                told = false;
                return true;
            } catch (IOException e) {
                if (ime != null) lost(ime);
                if (attempt == 0) continue;
                if (!told) Log.w(DesktopCodes.TAG, "pocketop-ime: " + e);
                told = true;
                return false;
            }
        }
    }

    private void connect() throws IOException {
        Ime line = dialer.dial();
        ime = line;
        Thread t = new Thread(() -> listen(line), "pocketop-ime-answers");
        t.setDaemon(true);
        t.start();
    }

    /** 끊길 때까지 답을 센다. 입력기는 줄 하나로만 답한다 */
    private void listen(Ime line) {
        try {
            InputStream in = line.input();
            byte[] b = new byte[64];
            for (int n; (n = in.read(b)) >= 0; ) for (int i = 0; i < n; i++) if (b[i] == '\n') answered(line);
        } catch (IOException e) {
            // 끊긴 것이다. 붙지 못한 까닭은 다음 글자가 남긴다
        }
        lost(line);
    }

    private synchronized void answered(Ime line) {
        if (ime != line || owed == 0) return;
        unread = 0;
        if (--owed == 0) {
            stuck = false;
            if (confirming) go = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(gapMs);
            confirming = false;
        }
        notifyAll();
    }

    /** 이음이 끊겼다: 답할 것이 없으니 기다리던 것을 바로 놓는다 */
    private synchronized void lost(Ime line) {
        try { line.close(); } catch (IOException ignored) { }
        if (ime != line) return;
        ime = null;
        owed = unread = 0;
        confirming = stuck = composing = false;
        notifyAll();
    }
}
