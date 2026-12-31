package io.github.gjaku1031.pocketop.net;

import android.util.Log;

import io.github.gjaku1031.pocketop.relay.RelayCalls;
import io.github.gjaku1031.pocketop.relay.RelayLink;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.PortUnreachableException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * 우분투가 밖으로 거는 연결을 앱이 대신 연다 (docs/avf/PROTOCOL.md "대신 열기"). 앱의 소켓이라 폰의 VPN 이 우리 앱에 걸린 대로 걸린다.
 * 폰 자신에게 거는 것은 열지 않는다: 앱의 이름으로 폰의 다른 앱에 닿는 길이 된다.
 */
final class Outgoing implements RelayCalls.Handler {
    /** 게스트가 부르는 이름 */
    static final String NAME = "net";
    /** 답이 없는 주소를 기다리는 한도 (ms) */
    private static final int CONNECT_MS = 30_000;
    private static final int MAX_LINE = 1024, MAX_QUERY = 65_535;
    /** 이름이 아니라 주소다. 이름이면 여기서 풀게 되어 물은 적 없는 것을 묻는다 */
    private static final Pattern ADDRESS = Pattern.compile("[0-9.]+|[0-9a-fA-F:.]*:[0-9a-fA-F:.]*");

    /** 이 폰에서 하는 일 */
    interface Phone {
        /**
         * DNS 의 물음을 안드로이드의 해석기에 묻는다. 우리 앱에 걸린 VPN 의 이름 서버가 쓰인다.
         *
         * @param query 물음의 바이트 그대로
         * @return 답의 바이트 그대로
         * @throws IOException 답이 없다
         */
        byte[] resolve(byte[] query) throws IOException;

        /**
         * 이 폰의 주소인지.
         *
         * @param a 거는 곳
         * @return 폰의 어느 인터페이스에든 있는 주소면 true
         * @throws IOException 알 수 없다
         */
        boolean mine(InetAddress a) throws IOException;
    }

    private static final byte[] OK = "{\"ok\":true}\n".getBytes(StandardCharsets.US_ASCII);

    private final Phone phone;
    private final Set<Closeable> open = ConcurrentHashMap.newKeySet();

    Outgoing(Phone phone) { this.phone = phone; }

    @Override public void handle(RelayLink link, int uid) throws IOException {
        JSONObject want;
        try {
            want = new JSONObject(line(link));
        } catch (JSONException e) {
            throw new IOException(e);
        }
        int size = want.optInt("dns");
        if (size > 0) {
            if (size > MAX_QUERY) throw new IOException("query too long");
            byte[] query = new byte[size];
            new DataInputStream(link.input()).readFully(query);
            link.output().write(phone.resolve(query));
            link.output().close();
            return;
        }
        if (want.optBoolean("udp")) udp(link, want);
        else tcp(link, want);
    }

    private void tcp(RelayLink link, JSONObject want) throws IOException {
        Socket s = new Socket();
        open.add(s);
        try {
            try {
                s.setTcpNoDelay(true);
                s.connect(target(want), CONNECT_MS);
            } catch (IOException | IllegalArgumentException e) {
                refuse(link, e);
                return;
            }
            link.output().write(OK);
            Pipe.join(s, link, new byte[0]);
        } finally {
            Pipe.shut(s);
            open.remove(s);
        }
    }

    /** UDP 의 짝 하나. 묶음마다 앞에 길이 2바이트를 붙여 주고받는다 */
    private void udp(RelayLink link, JSONObject want) throws IOException {
        try (DatagramSocket s = new DatagramSocket()) {
            open.add(s);
            try {
                s.connect(target(want));
            } catch (IOException | IllegalArgumentException e) {
                refuse(link, e);
                return;
            }
            link.output().write(OK);
            Thread down = new Thread(() -> receive(s, link), "pocketop-net-udp");
            down.setDaemon(true);
            down.start();
            DataInputStream in = new DataInputStream(new BufferedInputStream(link.input(), MAX_QUERY + 2));
            byte[] b = new byte[MAX_QUERY];
            while (true) {
                int n = in.readUnsignedShort();
                in.readFully(b, 0, n);
                try {
                    s.send(new DatagramPacket(b, n));
                } catch (IOException e) {
                    if (s.isClosed()) return;   // 그 밖의 것은 이 묶음을 잃은 것뿐이다: 받는 이가 없음, 너무 큼
                }
            }
        } finally {
            open.removeIf(c -> c instanceof DatagramSocket && ((DatagramSocket) c).isClosed());
        }
    }

    private static void receive(DatagramSocket s, RelayLink link) {
        byte[] b = new byte[2 + MAX_QUERY];
        while (true) {
            DatagramPacket p = new DatagramPacket(b, 2, MAX_QUERY);
            try {
                s.receive(p);
            } catch (PortUnreachableException e) {
                continue;
            } catch (IOException e) {
                break;
            }
            b[0] = (byte) (p.getLength() >> 8);
            b[1] = (byte) p.getLength();
            try {
                link.output().write(b, 0, 2 + p.getLength());
            } catch (IOException e) {
                break;
            }
        }
        s.close();
        Pipe.shut(link);
    }

    /** 열려 있는 것을 모두 끊는다. 우리 앱의 네트워크가 바뀌었다: 옛 네트워크의 소켓은 옛 주소로 남아, 보내는 것이 엉뚱한 데로 가거나 사라진다 */
    void cut() { for (Closeable c : open) Pipe.shut(c); }

    private static void refuse(RelayLink link, Exception e) throws IOException {
        Log.i(PhonePorts.TAG, "우분투 대신 걸지 못함: " + e.getClass().getSimpleName());   // 어디로 거는지는 적지 않는다
        link.output().write("{\"ok\":false,\"error\":\"unreachable\"}\n".getBytes(StandardCharsets.US_ASCII));
        link.output().close();
    }

    private InetSocketAddress target(JSONObject want) throws IOException {
        String to = want.optString("to");
        if (!ADDRESS.matcher(to).matches()) throw new IOException("not an address");
        InetAddress a = InetAddress.getByName(to);
        if (a.isLoopbackAddress() || a.isAnyLocalAddress() || a.isMulticastAddress() || phone.mine(a)) throw new IOException("the phone itself");
        return new InetSocketAddress(a, want.optInt("port"));
    }

    private static String line(RelayLink link) throws IOException {
        ByteArrayOutputStream l = new ByteArrayOutputStream();
        for (int c; (c = link.input().read()) != '\n'; ) {
            if (c < 0 || l.size() > MAX_LINE) throw new IOException("no request");
            l.write(c);
        }
        return new String(l.toByteArray(), StandardCharsets.UTF_8);
    }
}
