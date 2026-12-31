package io.github.gjaku1031.pocketop.pacesetter;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** 127.0.0.1 에서 무선 디버깅의 adbd 알아보기 (#101): 진짜 소켓에 가짜 adbd 와 다른 프로그램을 띄운다 */
class LocalAdbdTest {
    /** 실기에서 본 답: 24바이트 STLS (버전 0x01000000, 내용 없음) */
    private static final byte[] STLS = LocalAdbd.packet(0x534c5453, 0x01000000, 0, new byte[0]);
    /** 옛 방식(adb tcpip)의 adbd 는 AUTH 로 답한다 */
    private static final byte[] AUTH = LocalAdbd.packet(0x48545541, 1, 0, new byte[20]);

    private interface Talk { void with(Socket s, byte[] hello) throws IOException, InterruptedException; }

    private final List<ServerSocket> servers = new ArrayList<>();

    /** 폰의 adbd 처럼 모든 주소에서 듣는다 (포트는 커널이 고른다) */
    private int serve(Talk talk) throws IOException {
        ServerSocket l = new ServerSocket(0, 50, InetAddress.getByName("0.0.0.0"));
        servers.add(l);
        Thread t = new Thread(() -> {
            while (!l.isClosed()) {
                try (Socket s = l.accept()) {
                    talk.with(s, s.getInputStream().readNBytes(24 + 7));
                } catch (IOException | InterruptedException ignored) {
                    // 시험이 닫았거나 훑던 쪽이 먼저 끊었다
                }
            }
        });
        t.setDaemon(true);
        t.start();
        return l.getLocalPort();
    }

    @BeforeEach void forget() { OwnPorts.INSTANCE.forget(); }

    @AfterEach void close() throws IOException {
        for (ServerSocket s : servers) s.close();
        OwnPorts.INSTANCE.forget();
    }

    private static int closedPort() throws IOException {
        try (ServerSocket s = new ServerSocket(0)) { return s.getLocalPort(); }
    }

    @Test void adb_인사를_보내고_STLS_로_답하면_무선_디버깅() throws IOException {
        byte[][] got = new byte[1][];
        int port = serve((s, hello) -> { got[0] = hello; s.getOutputStream().write(STLS); });
        assertTrue(LocalAdbd.answers(port));
        assertEquals("CNXN", new String(got[0], 0, 4));
        assertArrayEquals("host::\0".getBytes(), Arrays.copyOfRange(got[0], 24, 31));
    }

    @Test void 우분투_대신_연_포트는_adbd_답게_답해도_아니다() throws IOException {
        int port = serve((s, hello) -> s.getOutputStream().write(STLS));
        assertTrue(OwnPorts.INSTANCE.open(port));
        assertFalse(LocalAdbd.answers(port));
        assertEquals(List.of(), LocalAdbd.scan(new LocalAdbd.Range(port, port)));
    }

    @Test void 답이_쪼개져_와도_읽는다() throws IOException {
        int port = serve((s, hello) -> {
            s.getOutputStream().write(STLS, 0, 5);
            s.getOutputStream().flush();
            Thread.sleep(50);
            s.getOutputStream().write(STLS, 5, STLS.length - 5);
        });
        assertTrue(LocalAdbd.answers(port));
    }

    @Test void 다른_프로그램은_무선_디버깅이_아니다() throws IOException {
        assertFalse(LocalAdbd.answers(serve((s, hello) -> s.getOutputStream().write("HTTP/1.1 400 Bad Request\r\n\r\n".getBytes()))), "HTTP");
        assertFalse(LocalAdbd.answers(serve((s, hello) -> s.getOutputStream().write(hello))), "그대로 되돌리는 서버");
        assertFalse(LocalAdbd.answers(serve((s, hello) -> s.getOutputStream().write(AUTH))), "옛 방식의 adbd: 페어링 키로 붙지 못한다");
        assertFalse(LocalAdbd.answers(serve((s, hello) -> { })), "받고 끊는 서버");
        assertFalse(LocalAdbd.answers(serve((s, hello) -> Thread.sleep(4_000))), "말이 없는 서버");
        assertFalse(LocalAdbd.answers(closedPort()), "닫힌 포트");
    }

    @Test void 훑으면_쓰는_포트_가운데_adbd_만() throws IOException {
        int adbd = serve((s, hello) -> s.getOutputStream().write(STLS));
        int http = serve((s, hello) -> s.getOutputStream().write("HTTP/1.1 400\r\n\r\n".getBytes()));
        int mute = serve((s, hello) -> Thread.sleep(2_000));
        int first = Math.min(adbd, Math.min(http, mute)), last = Math.max(adbd, Math.max(http, mute));
        assertEquals(List.of(adbd), LocalAdbd.scan(new LocalAdbd.Range(first, last)), "양 끝도 본다");
        assertEquals(List.of(), LocalAdbd.scan(new LocalAdbd.Range(http, http)));
    }

    @Test void 포트_범위를_못_읽으면_기본값() {
        assertEquals(new LocalAdbd.Range(32768, 60999), LocalAdbd.range("32768\t60999"));
        assertEquals(new LocalAdbd.Range(10000, 65535), LocalAdbd.range("10000 65535\n"));
        for (String bad : new String[]{null, "", "32768", "a b", "60999 32768", "0 99999"})
            assertEquals(LocalAdbd.DEFAULT_RANGE, LocalAdbd.range(bad), String.valueOf(bad));
    }

    @Test void 훑어도_없으면_점점_오래_쉬고_찾으면_처음부터() {
        LocalAdbd.Rest rest = new LocalAdbd.Rest();
        assertTrue(rest.over(0));
        long now = 0;
        for (long retry : PacesetterFlow.RETRY_MS) {
            rest.scanned(false, now);
            assertFalse(rest.over(now + 1));
            now += retry;
            assertTrue(rest.over(now), "모니터가 꽂힌 뒤의 다시 걸기(" + retry + ")는 쉬는 시간에 걸리지 않는다");
        }
        for (int i = 0; i < 20; i++) rest.scanned(false, now);
        assertFalse(rest.over(now + LocalAdbd.Rest.MAX_MS - 1));
        assertTrue(rest.over(now + LocalAdbd.Rest.MAX_MS), "아무리 늘어도 여기까지");
        rest.scanned(true, now);
        assertTrue(rest.over(now));
        rest.scanned(false, now);
        assertTrue(rest.over(now + LocalAdbd.Rest.FIRST_MS));
    }
}
