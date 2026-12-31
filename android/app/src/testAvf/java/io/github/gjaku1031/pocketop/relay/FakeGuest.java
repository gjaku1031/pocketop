package io.github.gjaku1031.pocketop.relay;

import org.json.JSONObject;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** 시험에서 relay 노릇을 한다: 앱이 건 연결을 차례로 내준다. */
public final class FakeGuest implements RelayDialer, AutoCloseable {
    private final ServerSocket server;
    private final BlockingQueue<RelayLink> accepted = new LinkedBlockingQueue<>();
    volatile int lastPort;

    public FakeGuest() throws IOException {
        server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
    }

    @Override public synchronized RelayLink dial(int port) throws IOException {
        lastPort = port;
        RelayLink app = TcpLink.dialer(server.getInetAddress().getHostAddress(), server.getLocalPort()).dial(Relay.CONTROL);
        java.net.Socket s = server.accept();
        accepted.add(new RelayLink() {
            @Override public java.io.InputStream input() {
                try { return s.getInputStream(); } catch (IOException e) { throw new java.io.UncheckedIOException(e); }
            }
            @Override public java.io.OutputStream output() {
                try { return s.getOutputStream(); } catch (IOException e) { throw new java.io.UncheckedIOException(e); }
            }
            @Override public void readTimeout(int ms) throws IOException { s.setSoTimeout(ms); }
            @Override public void close() throws IOException { s.close(); }
        });
        return app;
    }

    /** 앱이 건 다음 연결의 게스트 쪽 끝 */
    public RelayLink next() throws InterruptedException {
        RelayLink l = accepted.poll(10, TimeUnit.SECONDS);
        if (l == null) throw new AssertionError("앱이 걸지 않았다");
        return l;
    }

    public static JSONObject line(RelayLink guest) throws IOException { return Lines.read(guest.input()); }

    public static void say(RelayLink guest, Object... pairs) throws IOException { Lines.write(guest.output(), Lines.object(pairs)); }

    @Override public void close() throws IOException { server.close(); }
}
