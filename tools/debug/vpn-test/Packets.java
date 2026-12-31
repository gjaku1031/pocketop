package com.example.vpntest;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * 시험용 VPN 안의 컴퓨터들. IPv4 패킷 하나를 보고 답 하나를 만든다. 아무것도 기억하지 않는다.
 * <ul>
 * <li>ping 에 답하고, UDP 는 온 것을 돌려준다
 * <li>TCP 는 어느 포트든 웹 서버다: 무엇을 보내든 한 줄로 답하고 끊는다
 * <li>198.51.100.53 의 DNS 는 vpn.example.com 을 198.51.100.7 이라고 한다
 * </ul>
 */
public final class Packets {
    private static final int ICMP = 1, TCP = 6, UDP = 17, FIN = 1, SYN = 2, RST = 4, PSH = 8, ACK = 16;
    private static final int START = 1000;
    private static final byte[] NAME = "\3vpn\7example\3com\0".getBytes(StandardCharsets.US_ASCII);

    private Packets() { }

    private static int u16(byte[] p, int at) { return (p[at] & 255) << 8 | p[at + 1] & 255; }

    private static int head(byte[] p) { return (p[0] & 15) * 4; }

    private static boolean whole(byte[] p) {
        if (p.length < 28 || p[0] >> 4 != 4 || (u16(p, 6) & 0x3fff) != 0) return false;   // IPv6 와 조각은 다루지 않는다
        return p.length >= head(p) + (p[9] == TCP ? 20 : 8) && p.length >= u16(p, 2);
    }

    private static boolean isName(byte[] p) { return whole(p) && p[9] == UDP && u16(p, head(p) + 2) == 53 && (p[19] & 255) == 53 && p.length > head(p) + 8 + 12; }

    /** 우리가 모르는 이름을 물었으면 그 물음 */
    public static byte[] otherName(byte[] p) {
        if (!isName(p)) return null;
        byte[] q = Arrays.copyOfRange(p, head(p) + 8, p.length);
        return asksOurs(q) ? null : q;
    }

    private static boolean asksOurs(byte[] q) {
        if (q.length < 12 + NAME.length + 4) return false;
        String s = new String(q, 12, NAME.length, StandardCharsets.ISO_8859_1);
        return s.equalsIgnoreCase(new String(NAME, StandardCharsets.ISO_8859_1));   // 대소문자를 섞어 묻는 해석기가 있다
    }

    /** 로그에 적을 한 줄 */
    public static String name(byte[] p) {
        if (!whole(p)) return "other packet, " + p.length + " bytes";
        String to = (p[16] & 255) + "." + (p[17] & 255) + "." + (p[18] & 255) + "." + (p[19] & 255);
        return p[9] == ICMP ? "ping " + to : (p[9] == TCP ? "tcp " : p[9] == UDP ? "udp " : "protocol " + p[9] + " ") + to + ":" + u16(p, head(p) + 2);
    }

    /** 답할 패킷. 없으면 null */
    public static byte[] answer(byte[] p) {
        if (!whole(p)) return null;
        int h = head(p);
        byte[] body = Arrays.copyOfRange(p, h, u16(p, 2));
        switch (p[9]) {
            case ICMP:
                if (body[0] != 8) return null;
                body[0] = 0;
                return back(p, body, 2);
            case UDP:
                byte[] said = Arrays.copyOfRange(body, 8, body.length);
                return udpAnswer(p, isName(p) ? ourAddress(said) : said);
            case TCP:
                return tcp(p, body);
            default:
                return null;
        }
    }

    /** {@code p} 가 물은 UDP 의 답 */
    public static byte[] udpAnswer(byte[] p, byte[] said) {
        int h = head(p);
        ByteBuffer b = ByteBuffer.allocate(8 + said.length);
        b.putShort((short) u16(p, h + 2)).putShort((short) u16(p, h)).putShort((short) (8 + said.length)).putShort((short) 0).put(said);
        return back(p, b.array(), 6);
    }

    private static byte[] ourAddress(byte[] q) {
        int end = 12 + NAME.length + 4;
        boolean a = u16(q, end - 4) == 1;
        ByteBuffer b = ByteBuffer.allocate(end + (a ? 16 : 0));
        b.put(q, 0, end);
        b.putShort(2, (short) 0x8180).putShort(6, (short) (a ? 1 : 0)).putInt(8, 0);
        if (a) b.putShort((short) 0xc00c).putShort((short) 1).putShort((short) 1).putInt(5).putShort((short) 4).put(new byte[] {(byte) 198, 51, 100, 7});
        return b.array();
    }

    private static byte[] tcp(byte[] p, byte[] t) {
        ByteBuffer in = ByteBuffer.wrap(t);
        int seq = in.getInt(4), ack = in.getInt(8), flags = t[13], data = t.length - (t[12] >> 4 & 15) * 4;
        if ((flags & RST) != 0) return null;
        if ((flags & SYN) != 0) return segment(p, START, seq + 1, SYN | ACK, new byte[0]);
        if (data > 0) {
            byte[] page = ("through the test VPN: " + name(p) + "\n").getBytes(StandardCharsets.US_ASCII);
            byte[] all = ("HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: " + page.length + "\r\nConnection: close\r\n\r\n"
                    + new String(page, StandardCharsets.US_ASCII)).getBytes(StandardCharsets.US_ASCII);
            return segment(p, START + 1, seq + data, ACK | PSH | FIN, all);
        }
        return (flags & FIN) != 0 ? segment(p, ack, seq + 1, ack == START + 1 ? ACK | FIN : ACK, new byte[0]) : null;
    }

    private static byte[] segment(byte[] p, int seq, int ack, int flags, byte[] data) {
        int h = head(p);
        ByteBuffer b = ByteBuffer.allocate(20 + data.length);
        b.putShort((short) u16(p, h + 2)).putShort((short) u16(p, h)).putInt(seq).putInt(ack);
        b.put((byte) (5 << 4)).put((byte) flags).putShort((short) 65535).putInt(0).put(data);
        return back(p, b.array(), 16);
    }

    /** 온 곳으로 돌려보내는 패킷. 검사합은 {@code body} 의 {@code sumAt} 에 넣는다 */
    private static byte[] back(byte[] p, byte[] body, int sumAt) {
        ByteBuffer b = ByteBuffer.allocate(20 + body.length);
        b.put((byte) 0x45).put((byte) 0).putShort((short) (20 + body.length)).putInt(0).put((byte) 64).put(p[9]).putShort((short) 0);
        b.put(p, 16, 4).put(p, 12, 4).put(body);
        byte[] r = b.array();
        b.putShort(10, (short) ~fold(sum(r, 0, 20)));
        b.putShort(20 + sumAt, (short) 0);
        long s = sum(r, 20, r.length);
        if (p[9] != ICMP) s += sum(r, 12, 20) + p[9] + body.length;
        b.putShort(20 + sumAt, (short) ~fold(s));
        return r;
    }

    private static long sum(byte[] b, int from, int to) {
        long s = 0;
        for (int i = from; i < to; i++) s += (i - from & 1) == 0 ? (b[i] & 255) << 8 : b[i] & 255;
        return s;
    }

    private static int fold(long s) {
        while (s >> 16 != 0) s = (s & 0xffff) + (s >> 16);
        return (int) s;
    }
}
