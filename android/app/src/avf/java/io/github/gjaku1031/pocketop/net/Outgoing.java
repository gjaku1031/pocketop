package io.github.gjaku1031.pocketop.net;

import android.util.Log;

import io.github.gjaku1031.pocketop.relay.RelayCalls;
import io.github.gjaku1031.pocketop.relay.RelayLink;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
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

    private final Phone phone;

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
        Socket s = new Socket();
        try {
            s.setTcpNoDelay(true);
            s.connect(new InetSocketAddress(target(want.optString("to")), want.optInt("port")), CONNECT_MS);
        } catch (IOException | IllegalArgumentException e) {
            Pipe.shut(s);
            Log.i(PhonePorts.TAG, "우분투 대신 걸지 못함: " + e.getClass().getSimpleName());   // 어디로 거는지는 적지 않는다
            link.output().write("{\"ok\":false,\"error\":\"unreachable\"}\n".getBytes(StandardCharsets.US_ASCII));
            link.output().close();
            return;
        }
        link.output().write("{\"ok\":true}\n".getBytes(StandardCharsets.US_ASCII));
        Pipe.join(s, link, new byte[0]);
    }

    private InetAddress target(String to) throws IOException {
        if (!ADDRESS.matcher(to).matches()) throw new IOException("not an address");
        InetAddress a = InetAddress.getByName(to);
        if (a.isLoopbackAddress() || a.isAnyLocalAddress() || a.isMulticastAddress() || phone.mine(a)) throw new IOException("the phone itself");
        return a;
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
