package io.github.gjaku1031.pocketop.connectrace;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** 앞 판(HMAC 토큰) 상주 끝내기 (ADR-0074 올라오는 폰) */
class LegacyResidentTest {
    private static final String HELLO = "POCKETOPWORK1", BIND = "worker";
    private static final LegacyResident.Quit QUIT = out -> DoorAuth.writeLine(out, "quit");

    /** 옛 상주 한 연결: 토큰이 맞으면 받은 줄을, 아니면 "거절" */
    private static CompletableFuture<String> oldResident(ServerSocket ss, String token, String hello) {
        return CompletableFuture.supplyAsync(() -> {
            try (Socket c = ss.accept()) {
                c.setSoTimeout(3000);
                if (TestDoorKeys.serveLegacy(c.getInputStream(), c.getOutputStream(), token, hello, BIND) != null) return "거절";
                return DoorAuth.readLine(c.getInputStream());
            } catch (IOException e) { return "끊김"; }
        });
    }

    @Test void 옛_토큰이_맞으면_끝내라고_보내고_토큰을_지운다() throws Exception {
        String token = TestDoorKeys.legacyToken();
        try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            CompletableFuture<String> old = oldResident(ss, token, HELLO);
            LegacyResident.Outcome o = LegacyResident.retire(ss.getLocalPort(), token, HELLO, BIND, QUIT);
            assertEquals(LegacyResident.Outcome.QUIT, o);
            assertEquals("quit", old.get(5, TimeUnit.SECONDS));
            assertTrue(o.forget());
        }
    }

    @Test void 새_판_상주가_떠_있으면_할_일이_없다() throws Exception {
        try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            CompletableFuture<String> now = oldResident(ss, "x", "POCKETOPWORK2");
            LegacyResident.Outcome o = LegacyResident.retire(ss.getLocalPort(), TestDoorKeys.legacyToken(), HELLO, BIND, QUIT);
            assertEquals(LegacyResident.Outcome.NOT_LEGACY, o);
            assertTrue(o.forget(), "옛 상주는 이미 갈아 끼워졌다");
            now.get(5, TimeUnit.SECONDS);
        }
    }

    @Test void 듣는_것이_없으면_토큰을_지운다() throws Exception {
        assertEquals(LegacyResident.Outcome.NOBODY, LegacyResident.retire(-1, "t", HELLO, BIND, QUIT));
        int closed;
        try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) { closed = ss.getLocalPort(); }
        LegacyResident.Outcome o = LegacyResident.retire(closed, "t", HELLO, BIND, QUIT);
        assertEquals(LegacyResident.Outcome.NOBODY, o);
        assertTrue(o.forget());
    }

    @Test void 옛_토큰이_다르면_남겨_다음에_다시_해_본다() throws Exception {
        try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            CompletableFuture<String> old = oldResident(ss, TestDoorKeys.legacyToken(), HELLO);
            LegacyResident.Outcome o = LegacyResident.retire(ss.getLocalPort(), TestDoorKeys.legacyToken(), HELLO, BIND, QUIT);
            assertEquals("거절", old.get(5, TimeUnit.SECONDS));
            assertFalse(o.forget(), o.toString());
        }
    }
}
