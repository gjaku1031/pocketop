package io.github.gjaku1031.pocketop.extension;

import android.net.LocalSocket;
import android.util.Log;

import io.github.gjaku1031.pocketop.guest.GuestCaller;
import io.github.gjaku1031.pocketop.guest.GuestSocket;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 확장의 부탁이 들어오는 문: 게스트의 {@code /run/deck/ext.sock} (ADR-0048). MCP 와 다른 소켓이다 (결정 33).
 * 연결 하나가 부탁 하나다: JSON 한 줄을 받고, 끝 코드 한 줄과 (비밀값을 받았으면) 그 값의 바이트를 보내고 닫는다.
 */
public final class AskSocket {
    private static final String TAG = "DeckExtension";
    /** 부탁 한 줄의 상한. 가장 긴 것은 공유하는 글이고, JSON 이 글자를 늘여 적어도 들어간다 */
    private static final int MAX_LINE = Asks.SHARED * 12 + 4096;
    private static final int READ_MS = 10_000;

    private final Asks asks;
    private final GuestSocket socket;

    public AskSocket(Asks asks, File path) {
        this.asks = asks;
        socket = new GuestSocket(TAG, path, this::connection);
    }

    public void start() { socket.start(); }

    private void connection(LocalSocket s) throws IOException {
        // 부른 프로그램이 답을 기다리며 살아 있는 동안에 먼저 본다
        List<String> callers = GuestCaller.extensions(new File("/proc"), s.getPeerCredentials().getPid(), android.os.Process.myPid());
        String who = callers.stream().map(Installed::word).collect(Collectors.joining(", "));
        InputStream in = s.getInputStream();
        s.setSoTimeout(READ_MS);
        String request = line(in);
        s.setSoTimeout(0);
        Asks.Reply r;
        try (Waiter w = new Waiter(s, in)) {
            r = asks.answer(callers, request);
        } catch (InterruptedException e) {
            Log.i(TAG, who + " 의 부탁: 부른 쪽이 그만둠");
            return;
        }
        Log.i(TAG, who + " 의 부탁 → " + r.code());
        OutputStream out = s.getOutputStream();
        out.write((r.code() + "\n").getBytes(StandardCharsets.US_ASCII));
        if (r.secret() != null) {
            ByteBuffer b = StandardCharsets.UTF_8.encode(CharBuffer.wrap(r.secret()));
            Arrays.fill(r.secret(), '\0');
            try { out.write(b.array(), 0, b.limit()); } finally { Arrays.fill(b.array(), (byte) 0); }
        }
        out.flush();
    }

    /** 사람의 답을 기다리는 동안 부른 쪽이 끝나면 (소켓이 닫히면) 기다리는 스레드를 멈춘다 */
    private static final class Waiter implements AutoCloseable {
        private final LocalSocket socket;
        private final Thread asking = Thread.currentThread();
        private boolean done;

        Waiter(LocalSocket socket, InputStream in) {
            this.socket = socket;
            Thread t = new Thread(() -> {
                try {
                    while (in.read() >= 0) { }
                } catch (IOException e) {
                    Log.i(TAG, "부른 쪽과 끊김");
                }
                synchronized (this) { if (!done) asking.interrupt(); }
            }, "ext.sock-watch");
            t.setDaemon(true);
            t.start();
        }

        @Override public void close() {
            synchronized (this) {
                done = true;
                Thread.interrupted();   // 답과 같은 때에 끊겼다: 답은 이미 났다
            }
            try {
                socket.shutdownInput();   // 지켜보던 스레드가 읽기에서 나온다
            } catch (IOException e) {
                Log.i(TAG, "부른 쪽과 이미 끊김");
            }
        }
    }

    private static String line(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        for (int c; (c = in.read()) >= 0 && c != '\n'; ) {
            b.write(c);
            if (b.size() > MAX_LINE) throw new IOException("부탁이 너무 김");
        }
        return new String(b.toByteArray(), StandardCharsets.UTF_8);
    }
}
