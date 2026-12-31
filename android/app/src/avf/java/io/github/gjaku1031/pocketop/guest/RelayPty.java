package io.github.gjaku1031.pocketop.guest;

import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.FailureText;
import io.github.gjaku1031.pocketop.relay.Relay;
import io.github.gjaku1031.pocketop.relay.RelayCommand;
import io.github.gjaku1031.pocketop.relay.RelayException;
import io.github.gjaku1031.pocketop.relay.RelayProcess;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.vt.PtyProcess;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Queue;

/**
 * 가상 머신의 터미널에서 도는 프로그램. 만들면 바로 돌아오고, 붙는 것은 제 스레드가 한다: 가상 머신이 꺼져 있으면 켜며, 그동안 하는 말을 터미널에 찍는다.
 * <p>
 * 앱은 뜨자마자 터미널을 하나 만들어 둔다. 설정만 보러 앱을 연 사람에게 가상 머신을 켜지 않게, 켜는 것은 터미널이 화면에 놓여 크기를 받은 때다.
 * <p>
 * 이 앱이 도는 동안 켜져 있던 가상 머신이 꺼졌으면 스스로 켜지 않고 아무 키나 기다린다. 가상 머신이 꺼지면 셸도 끝나고 앱은 끝난 셸을 곧 다시
 * 띄우므로({@code Session.shellEnded}), 그러지 않으면 사람이 끈 가상 머신이 곧바로 다시 켜진다. 다른 길로 켜지면 키 없이 붙는다.
 */
final class RelayPty extends PtyProcess {
    private static final String TAG = "PocketopGuest";
    /** 켜져 있는데 붙지 못하면 다시 해 보는 수와 틈: 게스트의 relay 는 죽으면 1초 뒤 다시 뜬다 */
    private static final int TRIES = 10;
    private static final long AGAIN_MS = 500;
    /** 붙기 전에 친 글자를 쥐는 한도 (바이트). 넘는 것은 버린다 */
    private static final int TYPED = 4096;
    /** 줄 앞으로 가서 그 줄을 지운다 */
    private static final String FRESH_LINE = "\r\033[K";

    private final GuestLine line;
    private final RelayCommand command;
    private final In in = new In();
    private final Out out = new Out();
    /** 크기를 보내는 스레드가 둘이어도 나중 것이 나중에 가게 */
    private final Object sending = new Object();

    // ---- 아래는 this 를 쥐고 만진다 ----
    private int[] size;
    private boolean resized;
    private final Queue<Integer> signals = new ArrayDeque<>();
    private final ByteArrayOutputStream typed = new ByteArrayOutputStream();
    /** 터미널에 찍을, 아직 읽히지 않은 말 */
    private byte[] said = {};
    /** 키를 기다리는 중 */
    private boolean asking;
    /** 기다리던 키를 눌렀거나 가상 머신이 다른 길로 켜졌다 */
    private boolean answered;
    /** 켜지기를 기다리는 중 */
    private boolean starting;
    private RelayProcess program;
    private boolean gone;

    /**
     * 붙기 시작한다.
     *
     * @param line    가상 머신에 닿는 길
     * @param command 띄울 것. 크기는 여기서 정한다
     * @param cols    칸 수
     * @param rows    줄 수
     * @param xpixel  가로 전체 (픽셀)
     * @param ypixel  세로 전체 (픽셀)
     */
    RelayPty(GuestLine line, RelayCommand command, int cols, int rows, int xpixel, int ypixel) {
        this.line = line;
        this.command = command;
        size = new int[] {cols, rows, xpixel, ypixel};
        Thread t = new Thread(this::run, "pocketop-pty");
        t.setDaemon(true);
        t.start();
    }

    private void run() {
        Runnable changed = this::lineChanged;
        try {
            line.observe(changed);
            RelayProcess p = Texts.inTerminal(this::open);
            if (p != null) pass(p);
        } catch (IOException | InterruptedException e) {
            Log.w(TAG, "터미널을 열다 그만둠", e);
        } finally {
            line.forget(changed);
            end();
        }
    }

    // ================= 붙기 =================
    /** @return 띄운 것. 그사이 터미널을 닫았으면 null */
    private RelayProcess open() throws InterruptedException {
        boolean asked = false;
        while (true) {
            if (closed()) return null;
            boolean up = line.up();
            if (!up && !asked && !line.checking()) {
                if (!ask(Texts.get(R.string.terminal_off), line.boots() == 0)) return null;
                asked = true;
                up = line.up();
            }
            try {
                if (!up) {
                    turnOn();
                }
                RelayProcess p = connect();
                say("");
                return p;
            } catch (IOException e) {
                Log.w(TAG, "터미널을 열지 못함", e);
                synchronized (this) { answered = false; }   // 켜는 동안 켜졌다고 들은 것은 이 물음의 답이 아니다
                if (!ask(Texts.get(R.string.terminal_failed, FailureText.text(e)), false)) return null;
                asked = true;
            }
        }
    }

    /** 켜지는 동안 무엇을 하는 중인지 보인다. 바뀌는 것은 {@link #lineChanged} 가 듣는다 */
    private void turnOn() throws IOException {
        synchronized (this) {
            starting = true;
            say(Texts.get(line.checking() ? R.string.terminal_checking : R.string.terminal_starting));
        }
        try {
            line.turnOn();
        } finally {
            synchronized (this) { starting = false; }
        }
    }

    private RelayProcess connect() throws IOException, InterruptedException {
        for (int left = TRIES; ; left--) {
            int[] s;
            synchronized (this) {
                s = size;
                resized = false;
            }
            try {
                return new Relay(line).start(command.terminal(s[0], s[1], s[2], s[3]));
            } catch (RelayException e) {
                throw e;   // 게스트가 안 된다고 답했다. 다시 해도 같다
            } catch (IOException e) {
                if (left == 0 || closed() || !line.up()) throw e;
            }
            Thread.sleep(AGAIN_MS);
        }
    }

    private synchronized boolean closed() { return gone; }

    private synchronized void say(String text) {
        byte[] more = (FRESH_LINE + text).getBytes(StandardCharsets.UTF_8);
        byte[] all = java.util.Arrays.copyOf(said, said.length + more.length);
        System.arraycopy(more, 0, all, said.length, more.length);
        said = all;
        notifyAll();
    }

    /** 말하고 아무 키나(orSized 면 화면에 놓이기도) 기다린다. 그 키는 프로그램에 가지 않는다. 그사이 터미널을 닫았으면 false */
    private synchronized boolean ask(String text, boolean orSized) throws InterruptedException {
        if (orSized && resized) return !gone;
        say(text);
        asking = true;
        while (!answered && !gone && !(orSized && resized)) wait();
        asking = false;
        answered = false;   // 이 물음의 답이다. 부른 쪽은 이 뒤에 켜졌는지를 다시 본다
        return !gone;
    }

    /** 메인 스레드 */
    private void lineChanged() {
        boolean checking = line.checking();
        if (!checking && !line.up()) return;
        synchronized (this) {
            if (starting && checking) Texts.inTerminal(() -> {
                say(Texts.get(R.string.terminal_checking));
                return null;
            });
            answered = true;
            notifyAll();
        }
    }

    // ================= 붙은 뒤 =================
    /** 크기와 신호를 보낸다. 부르는 쪽이 메인 스레드라 여기서 대신한다 */
    private void pass(RelayProcess p) throws IOException, InterruptedException {
        if (!handOver(p)) return;
        while (true) {
            Integer signal;
            synchronized (this) {
                while (!resized && signals.isEmpty() && !gone) wait();
                if (gone) return;
                signal = signals.poll();
            }
            sendSize(p);
            if (signal != null) p.signal(signal);
        }
    }

    /** 붙기 전에 친 것을 먼저 보내고, 이제부터는 바로 가게 한다 */
    private boolean handOver(RelayProcess p) throws IOException {
        while (true) {
            byte[] b;
            synchronized (this) {
                if (gone) {
                    p.hangUp();
                    return false;
                }
                if (typed.size() == 0) {
                    program = p;
                    notifyAll();
                    return true;
                }
                b = typed.toByteArray();
                typed.reset();
            }
            p.getOutputStream().write(b);
        }
    }

    private void sendSize(RelayProcess p) {
        synchronized (sending) {
            int[] s;
            synchronized (this) {
                if (!resized) return;
                resized = false;
                s = size;
            }
            p.resize(s[0], s[1], s[2], s[3]);
        }
    }

    private synchronized void end() {
        gone = true;
        notifyAll();
    }

    // ================= PtyProcess =================
    @Override public synchronized void resize(int cols, int rows, int xpixel, int ypixel) {
        size = new int[] {cols, rows, xpixel, ypixel};
        resized = true;
        notifyAll();
    }

    @Override public synchronized void signal(int number) {
        if (program == null) return;
        signals.add(number);
        notifyAll();
    }

    @Override public OutputStream getOutputStream() { return out; }
    @Override public InputStream getInputStream() { return in; }
    @Override public InputStream getErrorStream() { return new ByteArrayInputStream(new byte[0]); }

    /** 창을 닫은 것과 같다: 연결을 끊으면 게스트가 터미널을 닫고, 거기서 돌던 것이 SIGHUP 을 받는다 */
    @Override public void destroy() {
        RelayProcess p;
        synchronized (this) {
            p = program;
            end();
        }
        if (p != null) p.hangUp();
    }

    @Override public int waitFor() throws InterruptedException {
        RelayProcess p;
        synchronized (this) {
            while (program == null && !gone) wait();
            p = program;
        }
        return p == null ? RelayProcess.LOST : code(p, p.waitFor());
    }

    @Override public int exitValue() {
        RelayProcess p;
        synchronized (this) {
            if (program == null && !gone) throw new IllegalThreadStateException("still running");
            p = program;
        }
        return p == null ? RelayProcess.LOST : code(p, p.exitValue());
    }

    private static int code(RelayProcess p, int code) { return p.endedBy() == 0 ? code : -p.endedBy(); }

    private final class In extends InputStream {
        @Override public int read() throws IOException {
            byte[] one = new byte[1];
            return read(one, 0, 1) < 0 ? -1 : one[0] & 255;
        }

        @Override public int read(byte[] b, int off, int len) throws IOException {
            if (len == 0) return 0;
            RelayProcess p;
            synchronized (RelayPty.this) {
                try {
                    while (said.length == 0 && program == null && !gone) RelayPty.this.wait();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new InterruptedIOException();
                }
                if (said.length > 0) {
                    int n = Math.min(len, said.length);
                    System.arraycopy(said, 0, b, off, n);
                    said = java.util.Arrays.copyOfRange(said, n, said.length);
                    return n;
                }
                p = program;
            }
            int n = -1;
            try {
                if (p != null) n = p.getInputStream().read(b, off, len);
            } catch (IOException e) {
                Log.i(TAG, "터미널의 연결이 끊김: " + e.getMessage());   // 가상 머신이 꺼졌거나 창을 닫았다. 터미널로는 끝난 것이다
            }
            if (n < 0) end();
            return n;
        }
    }

    private final class Out extends OutputStream {
        @Override public void write(int b) throws IOException { write(new byte[] {(byte) b}, 0, 1); }

        @Override public void write(byte[] b, int off, int len) throws IOException {
            RelayProcess p;
            synchronized (RelayPty.this) {
                if (gone) throw new IOException("the terminal has ended");
                p = program;
                if (p == null) {
                    if (asking) {
                        answered = true;
                        RelayPty.this.notifyAll();
                    } else {
                        typed.write(b, off, Math.min(len, TYPED - typed.size()));
                    }
                    return;
                }
            }
            sendSize(p);   // 크기를 묻는 말에 엔진이 답하는 것이면 그 크기가 먼저 가 있어야 한다
            p.getOutputStream().write(b, off, len);
        }
    }
}
