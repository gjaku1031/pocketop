package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.net.UnknownHostException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** 게스트 훅이 이름을 묻는 nscd 프로토콜의 답 (GuestNames, 훅의 guest_dns.h 가 읽는 꼴) */
class GuestNameProtocolTest {
    private static final byte[] V4 = {(byte) 192, 0, 2, 10};
    private static final byte[] V6 = new byte[16];
    static { V6[0] = 0x20; V6[1] = 0x01; V6[2] = 0x0d; V6[3] = (byte) 0xb8; V6[15] = 1; }

    private static byte[] request(int type, String name) {
        byte[] key = (name + "\0").getBytes(StandardCharsets.UTF_8);
        ByteBuffer b = ByteBuffer.allocate(12 + key.length).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(2).putInt(type).putInt(key.length).put(key);
        return b.array();
    }

    private static ByteBuffer ask(int type, String name, GuestNameProtocol.Lookup lookup) throws IOException {
        byte[] reply = GuestNameProtocol.respond(new DataInputStream(new ByteArrayInputStream(request(type, name))), lookup);
        return reply == null ? null : ByteBuffer.wrap(reply).order(ByteOrder.LITTLE_ENDIAN);
    }

    /** 훅(guest_dns.h)이 읽는 GETAI 답: 머리 6칸, 주소들, 갈래들 */
    @Test void addrinfoReply() throws IOException {
        ByteBuffer r = ask(14, "example.com", (n, size) -> Arrays.asList(V4, V6));
        assertEquals(2, r.getInt());
        assertEquals(1, r.getInt());   // found
        assertEquals(2, r.getInt());   // 주소 수
        assertEquals(20, r.getInt());  // 주소 바이트
        assertEquals(0, r.getInt());   // 정식 이름 없음
        assertEquals(0, r.getInt());   // h_errno
        byte[] a = new byte[4], b = new byte[16];
        r.get(a).get(b);
        assertArrayEquals(V4, a);
        assertArrayEquals(V6, b);
        assertEquals(2, r.get());      // AF_INET
        assertEquals(10, r.get());     // AF_INET6
        assertFalse(r.hasRemaining());
    }

    @Test void definiteMissAndTryAgain() throws IOException {
        ByteBuffer miss = ask(14, "nothing.example", (n, size) -> Collections.emptyList());
        miss.position(4);
        assertEquals(0, miss.getInt());
        miss.position(20);
        assertEquals(1, miss.getInt());   // HOST_NOT_FOUND: 훅이 EAI_NONAME 으로
        ByteBuffer later = ask(14, "example.com", (n, size) -> null);
        later.position(20);
        assertEquals(2, later.getInt());  // TRY_AGAIN: 훅이 EAI_AGAIN 으로
    }

    /** gethostbyname 계열(HOST4)은 그 크기의 주소만 */
    @Test void host4KeepsOnlyV4() throws IOException {
        List<Integer> sizes = new ArrayList<>();
        ByteBuffer r = ask(4, "example.com", (n, size) -> { sizes.add(size); return Arrays.asList(V6, V4); });
        assertEquals(Collections.singletonList(4), sizes);
        r.position(24);
        assertEquals(1, r.getInt());   // 주소 수
    }

    /** 이상한 이름(빈칸·제어 문자)은 묻지 않고 없다고 답한다, 모르는 물음은 답하지 않는다 */
    @Test void refusesBadKeys() throws IOException {
        ByteBuffer r = ask(14, "a b", (n, size) -> { throw new AssertionError("물으면 안 됨"); });
        r.position(20);
        assertEquals(1, r.getInt());
        assertNull(ask(99, "example.com", (n, size) -> Collections.emptyList()));
    }

    /** 32개를 넘으면 자르되, 두 갈래가 섞였으면 다른 갈래 하나를 남긴다 */
    @Test void capsAt32KeepingBothFamilies() {
        List<byte[]> many = new ArrayList<>();
        for (int i = 0; i < 40; i++) many.add(new byte[]{10, 0, 0, (byte) i});
        many.add(V6);
        List<byte[]> got = GuestNameProtocol.addressesForReply(many, 0);
        assertEquals(32, got.size());
        assertArrayEquals(V6, got.get(31));
    }

    @Test void hostsFile() {
        List<String> lines = Arrays.asList("127.0.0.1 localhost", "::1 localhost ip6-localhost # 주석", "192.0.2.5 Box.example box",
                "# 192.0.2.9 hidden", "not-an-address name");
        List<byte[]> local = GuestNameProtocol.localAddresses(lines, "localhost", 0);
        assertEquals(2, local.size());
        assertEquals(4, local.get(0).length);
        assertEquals(16, local.get(1).length);
        assertArrayEquals(new byte[]{(byte) 192, 0, 2, 5}, GuestNameProtocol.localAddresses(lines, "box.example.", 0).get(0));
        assertNull(GuestNameProtocol.localAddresses(lines, "hidden", 0));
        assertNull(GuestNameProtocol.localAddresses(lines, "name", 0));
        assertNull(GuestNameProtocol.localAddresses(lines, "example.com", 0));
    }

    /** 안드로이드의 실패 글: 확실히 없는 것만 "없음", 나머지는 다시 물을 일 */
    @Test void androidMisses() {
        UnknownHostException noName = new UnknownHostException("Unable to resolve host \"x.example\": No address associated with hostname");
        noName.initCause(new RuntimeException("android_getaddrinfo failed: EAI_NODATA (No address associated with hostname)"));
        assertTrue(GuestNameProtocol.definitiveMiss(noName));
        UnknownHostException offline = new UnknownHostException("Unable to resolve host \"x.example\": No address associated with hostname");
        offline.initCause(new RuntimeException("android_getaddrinfo failed: EAI_AGAIN (Try again)"));
        assertFalse(GuestNameProtocol.definitiveMiss(offline));
        assertTrue(GuestNameProtocol.definitiveMiss(new UnknownHostException("Unable to resolve host \"x.example\": Name or service not known")));
        assertFalse(GuestNameProtocol.definitiveMiss(new UnknownHostException("timeout")));
    }
}
