package io.github.gjaku1031.pocketop.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.gjaku1031.pocketop.relay.InputRecord;
import io.github.gjaku1031.pocketop.relay.Relay;
import io.github.gjaku1031.pocketop.relay.RelayDialer;
import io.github.gjaku1031.pocketop.relay.RelayLink;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** 시험에서 relay 와 그 뒤의 세션 데몬 노릇을 한다: 입력(7002)과 열기(7003)를 따로 받는다 */
final class SessionGuest implements AutoCloseable {
    private final Door input = new Door(), open = new Door();
    private final BlockingQueue<String> keys = new LinkedBlockingQueue<>();
    final RelayDialer dialer = port -> (port == Relay.INPUT ? input : open).dial();

    /**
     * 앱이 거는 문 하나. 루프백에서 듣는 포트에는 시험과 상관없는 프로그램도 가끔 걸어 온다 (누구인지는 찾지 못했다). 앱이 건 것을 거는 쪽의
     * 포트로 알아보고 나머지는 버린다. 말없이 끊긴 것을 버리는 것으로는 앱이 걸고 바로 끊는 잘못까지 가려진다
     */
    static final class Door implements AutoCloseable {
        private final ServerSocket server;
        /** 앱이 걸었고 아직 받지 않은 것의 포트 */
        private final Set<Integer> dialed = ConcurrentHashMap.newKeySet();

        Door() {
            try {
                server = new ServerSocket(0, 5, InetAddress.getLoopbackAddress());
            } catch (IOException e) {
                throw new AssertionError(e);
            }
        }

        /** 앱 쪽: 건다 */
        RelayLink dial() throws IOException {
            Socket s = new Socket();
            try {
                s.setTcpNoDelay(true);
                s.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
                dialed.add(s.getLocalPort());   // 걸기 전에 적는다: 받는 쪽이 먼저 볼 수 있다
                s.connect(server.getLocalSocketAddress(), 5000);
            } catch (IOException e) {
                dialed.remove(s.getLocalPort());
                s.close();
                throw e;
            }
            InputStream in = s.getInputStream();
            OutputStream out = s.getOutputStream();
            return new RelayLink() {
                @Override public InputStream input() { return in; }
                @Override public OutputStream output() { return out; }
                @Override public void readTimeout(int ms) throws IOException { s.setSoTimeout(ms); }
                @Override public void close() throws IOException { s.close(); }
            };
        }

        /** 앱이 건 다음 것. 이 동안 걸지 않으면 {@link SocketTimeoutException} */
        Socket accept(int ms) throws IOException {
            long by = System.nanoTime() + ms * 1_000_000L;
            while (true) {
                long left = (by - System.nanoTime()) / 1_000_000L;
                if (left <= 0) throw new SocketTimeoutException();
                server.setSoTimeout((int) left);
                Socket s = server.accept();
                if (!dialed.remove(s.getPort())) {
                    s.close();
                    continue;
                }
                s.setTcpNoDelay(true);
                s.setSoTimeout(5000);
                return s;
            }
        }

        int port() { return server.getLocalPort(); }

        @Override public void close() throws IOException { server.close(); }
    }

    /** 앱의 입력을 받아 첫 기록을 보낸다 */
    Socket input() throws IOException {
        Socket s = input.accept(5000);
        byte[] hello = new byte[InputRecord.SIZE];
        InputRecord.put(hello, 0, InputRecord.PING, 0, InputRecord.FORMAT, 0, 0);
        s.getOutputStream().write(hello);
        return s;
    }

    /** 받은 열기 하나와 그 머리 */
    record Opened(String head, Socket socket) { }

    /** 앱이 건 다음 열기를 받아 된다고 답한다 */
    Opened opened() throws IOException, JSONException {
        Socket s = open.accept(5000);
        String head = line(s).replace("\\/", "/");
        s.getOutputStream().write((new JSONObject().put("ok", true).put("pid", 7) + "\n").getBytes(StandardCharsets.UTF_8));
        return new Opened(head, s);
    }

    /** 앱이 건 다음 열기를 받는다. want 는 머리에 있어야 할 글 */
    Socket opened(String want) throws IOException, JSONException {
        Opened o = opened();
        assertEquals(true, o.head().contains(want), o.head());
        return o.socket();
    }

    /** 앱이 건 다음 열기의 머리. 받고 끊는다 */
    static String head(SessionGuest g) throws IOException {
        try (Socket s = g.open.accept(5000)) { return line(s); }
    }

    /** 앱이 이 동안 걸지 않는다 */
    boolean quiet(int ms) throws IOException {
        try {
            open.accept(ms).close();
            return false;
        } catch (SocketTimeoutException e) {
            return true;
        }
    }

    /** 열기를 듣는 포트 */
    int port() { return open.port(); }

    static String line(Socket s) throws IOException { return SessionLink.line(s.getInputStream()); }

    static void say(Socket s, String text) throws IOException { s.getOutputStream().write(text.getBytes(StandardCharsets.UTF_8)); }

    /** 이 이음의 입력을 받으며 물음에 바로 답한다. 키는 {@link #key} 로 꺼낸다 */
    void take(Socket s) {
        Thread t = new Thread(() -> {
            try {
                s.setSoTimeout(0);
                for (byte[] raw; (raw = s.getInputStream().readNBytes(InputRecord.SIZE)).length == InputRecord.SIZE; ) {
                    ByteBuffer b = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
                    if (b.get(0) == InputRecord.KEY) keys.add(b.getShort(2) + " " + b.getInt(4));
                    if (b.get(0) == InputRecord.PING) s.getOutputStream().write(raw);
                }
            } catch (IOException e) {
                // 끊겼다
            }
        });
        t.setDaemon(true);
        t.start();
    }

    /** 다음 키 하나: "번호 눌림". 이 동안 없으면 null */
    String key(int ms) throws InterruptedException { return keys.poll(ms, TimeUnit.MILLISECONDS); }

    /** 띄운 프로그램이 표준 출력에 쓴다. 앱이 이미 끊었으면 사라진다 */
    static void out(Socket s, String text) {
        byte[] b = text.getBytes(StandardCharsets.UTF_8);
        try {
            s.getOutputStream().write(ByteBuffer.allocate(5 + b.length).order(ByteOrder.LITTLE_ENDIAN).put((byte) 1).putInt(b.length).put(b).array());
        } catch (IOException e) {
            // 끊겼다
        }
    }

    /** 띄운 프로그램이 끝났다 */
    static void exit(Socket s, int code) throws IOException {
        s.getOutputStream().write(ByteBuffer.allocate(10).order(ByteOrder.LITTLE_ENDIAN).put((byte) 5).putInt(5).putInt(code).put((byte) 0).array());
        s.close();
    }

    @Override public void close() throws IOException {
        input.close();
        open.close();
    }
}
