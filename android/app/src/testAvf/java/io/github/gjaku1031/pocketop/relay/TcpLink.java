package io.github.gjaku1031.pocketop.relay;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;

/** 폰 없는 시험대의 연결: 시험용으로 지은 relay 가 vsock 대신 TCP 로 듣는다. 제품에서는 쓰지 않는다. */
public final class TcpLink implements RelayLink {
    private static final int CONNECT_MS = 5000;

    private final Socket socket;
    private final InputStream in;
    private final OutputStream out;

    private TcpLink(Socket socket) throws IOException {
        this.socket = socket;
        in = socket.getInputStream();
        out = socket.getOutputStream();
    }

    /**
     * 시험대의 relay 에 붙는 길.
     *
     * @param host 듣는 주소
     * @param base 7000 을 대신하는 TCP 포트. 나머지는 그 뒤로 이어진다 ({@code -tcp-base})
     * @return 붙는 길
     */
    public static RelayDialer dialer(String host, int base) {
        return port -> {
            Socket s = new Socket();
            try {
                s.setTcpNoDelay(true);
                s.connect(new InetSocketAddress(host, base + port - Relay.CONTROL), CONNECT_MS);
                return new TcpLink(s);
            } catch (IOException e) {
                s.close();
                throw e;
            }
        };
    }

    @Override public InputStream input() { return in; }

    @Override public OutputStream output() { return out; }

    @Override public void readTimeout(int ms) throws IOException { socket.setSoTimeout(ms); }

    @Override public void close() throws IOException { socket.close(); }
}
