package io.github.gjaku1031.pocketop.gui;

import android.util.Log;

import io.github.gjaku1031.pocketop.relay.Relay;
import io.github.gjaku1031.pocketop.relay.RelayDialer;
import io.github.gjaku1031.pocketop.relay.RelayLink;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * 데스크탑 세션의 데몬 하나와 이어 둔다 (docs/avf/PROTOCOL.md "세션의 데몬"). 데스크탑이 떠 있는 동안에는 끊길 때마다 다시 붙는다: 데몬은 KWin 이나
 * systemd 가 다시 띄우고, relay 만 다시 뜰 때도 있다. 붙고 읽는 스레드가 하나 있고, 보내는 것은 부른 스레드가 한다
 */
final class SessionLink implements AutoCloseable {
    /** 붙은 뒤의 말 */
    interface Daemon {
        /**
         * 붙었다. 끊길 때까지 읽는다. 이 안에서도 {@link #write} 로 보낸다.
         *
         * @param in 데몬이 보내는 것. 버퍼가 없다
         */
        void talk(InputStream in) throws IOException;

        /** 끊겼다. {@link #talk} 가 돌아온 뒤 같은 스레드에서 */
        void lost();
    }

    /** 한 번에 이어서 보낼 것 */
    interface Message {
        void to(OutputStream out) throws IOException;
    }

    /** 붙지 못했거나 끊긴 뒤 다시 걸기까지 (ms) */
    private static final int AGAIN_MS = 500;
    /** 게스트의 데스크탑 사용자(uid 1000)의 XDG_RUNTIME_DIR */
    private static final String RUNTIME = "/run/user/1000/";
    /** 데몬이 보내는 한 줄의 상한. 넘으면 다른 것이 붙은 것이다 */
    private static final int LINE = 256;

    private final Relay relay;
    private final String socket;
    private final Daemon daemon;
    /** 여러 스레드가 보내도 한 덩이씩 가게. {@code this} 와 따로여야 오래 걸리는 쓰기가 끄기를 막지 않는다 */
    private final Object writing = new Object();

    // 아래는 모두 this 를 쥐고
    private boolean up, closed;
    private RelayLink link;

    /**
     * 아직 붙지 않는다.
     *
     * @param dialer 게스트에 거는 길
     * @param socket 데몬의 소켓 이름
     * @param thread 붙고 읽는 스레드의 이름
     * @param daemon 붙은 뒤의 말
     */
    SessionLink(RelayDialer dialer, String socket, String thread, Daemon daemon) {
        relay = new Relay(dialer);
        this.socket = socket;
        this.daemon = daemon;
        Thread t = new Thread(this::run, thread);
        t.setDaemon(true);
        t.start();
    }

    /** 데스크탑이 떠 있나. 내려가면 바로 끊는다 */
    void up(boolean up) {
        synchronized (this) {
            this.up = up;
            notifyAll();
        }
        if (!up) drop();
    }

    /**
     * 보낸다. 다 보냈거나 끊긴 것을 알 때까지 막힌다.
     *
     * @return 다 보냈으면 참. 붙어 있지 않거나 끊기면 거짓이고, 다시 붙어도 이어 보내지 않는다
     */
    boolean write(Message m) {
        synchronized (writing) {
            RelayLink to;
            synchronized (this) { to = link; }
            if (to == null) return false;
            try {
                m.to(to.output());
                return true;
            } catch (IOException e) {
                Log.w(DesktopCodes.TAG, socket + " 에 보내다 끊김", e);
                close(to);
                return false;
            }
        }
    }

    /** 한 줄을 읽는다. 줄 뒤의 바이트는 건드리지 않는다 */
    static String line(InputStream in) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream(32);
        for (int b; (b = in.read()) != '\n'; ) {
            if (b < 0) throw new EOFException("the daemon closed the connection");
            if (line.size() == LINE) throw new IOException("the line is too long");
            line.write(b);
        }
        return new String(line.toByteArray(), StandardCharsets.UTF_8);
    }

    @Override public void close() {
        synchronized (this) {
            closed = true;
            notifyAll();
        }
        drop();
    }

    /** 지금 이음을 버린다. 데스크탑이 떠 있으면 곧 다시 붙는다 */
    void drop() {
        RelayLink l;
        synchronized (this) { l = link; }
        if (l != null) close(l);
    }

    /** 읽던 스레드가 깨어 나머지를 한다 */
    private static void close(RelayLink l) {
        try {
            l.close();
        } catch (IOException ignored) {
            // 닫기 실패로 바뀌는 것이 없다
        }
    }

    private void run() {
        boolean told = false;   // 데몬이 뜨는 동안 0.5초마다 같은 줄을 남기지 않는다
        while (awaitUp()) {
            try (RelayLink l = relay.socket(RUNTIME + socket, null)) {
                if (!take(l)) continue;
                Log.i(DesktopCodes.TAG, socket + " 에 붙음");
                told = false;
                try {
                    daemon.talk(l.input());
                } finally {
                    synchronized (this) { link = null; }
                    daemon.lost();
                }
            } catch (IOException e) {
                if (!told) Log.w(DesktopCodes.TAG, socket + " 에 붙지 못했거나 끊김", e);
                told = true;
            }
            rest();
        }
    }

    private synchronized boolean take(RelayLink l) {
        if (!up || closed) return false;   // 거는 사이에 데스크탑이 내려갔다
        link = l;
        return true;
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
