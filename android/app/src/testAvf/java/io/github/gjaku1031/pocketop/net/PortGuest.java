package io.github.gjaku1031.pocketop.net;

import io.github.gjaku1031.pocketop.relay.Relay;
import io.github.gjaku1031.pocketop.relay.RelayDialer;
import io.github.gjaku1031.pocketop.relay.RelayLink;
import io.github.gjaku1031.pocketop.relay.TcpLink;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/** 시험에서 relay 와 그 뒤의 서버들 노릇을 한다. 서버의 포트는 이름뿐이라 폰 노릇을 하는 이 기계의 포트와 부딪히지 않는다 */
final class PortGuest implements RelayDialer, AutoCloseable {
    /** 게스트의 서버 하나. 돌아오면 다 보낸 것이다 */
    interface Server {
        void serve(InputStream in, OutputStream out) throws IOException;
    }

    private static final int STDIN = 0, STDOUT = 1, EXIT = 5, END = 6, MAX = 64 << 10;

    final Map<Integer, Server> servers = new ConcurrentHashMap<>();
    /** 서버에 보인 상대의 주소들. 없으면 "-" */
    final List<String> seen = new CopyOnWriteArrayList<>();
    /** {@code pocketop-ssh-look} 이 찍을 낱말 */
    volatile String login = "KEY";
    /** 그것을 부른 수 */
    final AtomicInteger looks = new AtomicInteger();
    /** {@code ::1} 에서만 듣는 서버들 */
    final Set<Integer> six = ConcurrentHashMap.newKeySet();
    private final ServerSocket relay = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());

    PortGuest() throws IOException {
        Thread t = new Thread(() -> {
            try {
                while (true) {
                    Socket s = relay.accept();
                    Thread one = new Thread(() -> {
                        try (s) {
                            answer(s);
                        } catch (IOException | org.json.JSONException e) {
                            // 앱이 끊었다
                        }
                    });
                    one.setDaemon(true);
                    one.start();
                }
            } catch (IOException e) {
                // 닫혔다
            }
        });
        t.setDaemon(true);
        t.start();
    }

    @Override public RelayLink dial(int port) throws IOException {
        return TcpLink.dialer(relay.getInetAddress().getHostAddress(), relay.getLocalPort() - port + Relay.CONTROL).dial(port);
    }

    private void answer(Socket s) throws IOException, org.json.JSONException {
        InputStream in = s.getInputStream();
        OutputStream out = s.getOutputStream();
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        for (int b; (b = in.read()) != '\n'; ) {
            if (b < 0) return;
            line.write(b);
        }
        JSONObject head = new JSONObject(line.toString(StandardCharsets.UTF_8));
        if (head.getString("open").equals("run")) {
            say(out, "{\"ok\":true,\"pid\":1}");
            looks.incrementAndGet();
            frame(out, STDOUT, (login + "\n").getBytes(StandardCharsets.UTF_8));
            frame(out, EXIT, ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(0).array());
            return;
        }
        Server server = servers.get(head.getInt("port"));
        if (server == null || six.contains(head.getInt("port")) != head.optString("host").equals("::1") && head.has("host")) {
            say(out, "{\"ok\":false,\"error\":\"refused\"}");
            return;
        }
        seen.add(head.optString("from", "-"));
        say(out, "{\"ok\":true}");
        server.serve(new Unframed(in), new OutputStream() {
            @Override public void write(int b) throws IOException { write(new byte[] {(byte) b}, 0, 1); }
            @Override public void write(byte[] b, int off, int len) throws IOException {
                for (int end = off + len; off < end; off += MAX) frame(out, STDOUT, Arrays.copyOfRange(b, off, Math.min(end, off + MAX)));
            }
        });
        frame(out, END, new byte[0]);
        while (in.read() >= 0) { }   // 앱도 다 보낼 때까지 연결은 남는다
    }

    private static void say(OutputStream out, String json) throws IOException { out.write((json + "\n").getBytes(StandardCharsets.UTF_8)); }

    private static void frame(OutputStream out, int kind, byte[] body) throws IOException {
        out.write(ByteBuffer.allocate(5 + body.length).order(ByteOrder.LITTLE_ENDIAN).put((byte) kind).putInt(body.length).put(body).array());
    }

    /** 앱이 보낸 틀에서 입력만 */
    private static final class Unframed extends InputStream {
        private final DataInputStream in;
        private int left;
        private boolean end;

        Unframed(InputStream in) { this.in = new DataInputStream(in); }

        @Override public int read() throws IOException {
            while (left == 0) {
                if (end) return -1;
                int kind = in.read();
                if (kind < 0) throw new IOException("앱이 끊음");
                left = Integer.reverseBytes(in.readInt());
                if (kind == END) end = true;
                else if (kind != STDIN) throw new IOException("틀 " + kind);
            }
            left--;
            return in.read();
        }
    }

    @Override public void close() throws IOException { relay.close(); }
}
