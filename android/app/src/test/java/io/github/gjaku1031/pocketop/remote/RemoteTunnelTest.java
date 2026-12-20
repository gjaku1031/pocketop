package io.github.gjaku1031.pocketop.remote;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** 원격 통로: 사람이 열 때만, 통로 토큰은 그 통로에만, 닫거나 시간이 지나면 버린다 */
class RemoteTunnelTest {
    long now = 1_000;
    boolean alive = true;
    String token;
    IOException fail;
    Runnable whileStarting;
    final List<String> did = new ArrayList<>();
    final RemoteTunnel tunnel = new RemoteTunnel(new RemoteTunnel.Port() {
        @Override public RemoteTunnel.Running start(String host, String t, long seconds) throws IOException {
            did.add("start " + host + " " + seconds);
            if (whileStarting != null) whileStarting.run();
            if (fail != null) throw fail;
            token = t;
            return new RemoteTunnel.Running() {
                @Override public boolean alive() { return alive; }
                @Override public void stop() { did.add("stop " + host); }
            };
        }
        @Override public long now() { return now; }
        @Override public long wall() { return now; }
    }, new RemoteTunnel.Display() {
        @Override public void shown(String host, long until) { did.add("shown " + host); }
        @Override public void hidden() { did.add("hidden"); }
    });

    @Test void 열면_통로_토큰으로만_그_서버의_부름이_되고_닫으면_버린다() throws IOException {
        assertNull(tunnel.server("pocketop-remote 1 " + "0".repeat(64)), "열기 전에는 아무 토큰도 받지 않는다");
        tunnel.open("dev", 30);
        assertEquals(List.of("start dev 1800", "shown dev"), did);
        assertTrue(token.matches("[0-9a-f]{64}"), token);
        assertEquals("dev", tunnel.server(RemoteTunnel.HELLO + token));
        assertNull(tunnel.server(RemoteTunnel.HELLO + token.substring(1) + "0"));
        assertNull(tunnel.server("pocketop 1 " + token), "게스트의 첫 줄 꼴은 통로가 아니다");
        assertNull(tunnel.server(null));
        assertEquals("dev", tunnel.host());
        tunnel.close();
        assertEquals(List.of("start dev 1800", "shown dev", "stop dev", "hidden"), did);
        assertNull(tunnel.server(RemoteTunnel.HELLO + token), "닫으면 그 토큰은 못 쓴다");
        assertNull(tunnel.host());
    }

    @Test void 열_때마다_토큰이_바뀐다() throws IOException {
        tunnel.open("dev", 5);
        String first = token;
        tunnel.close();
        tunnel.open("dev", 5);
        assertFalse(first.equals(token));
        assertNull(tunnel.server(RemoteTunnel.HELLO + first));
    }

    @Test void 시간이_지나면_토큰을_받지_않고_check_가_닫는다() throws IOException {
        tunnel.open("dev", 1);
        now += 59_000;
        assertEquals("dev", tunnel.server(RemoteTunnel.HELLO + token));
        assertFalse(tunnel.check());
        now += 1_000;
        assertNull(tunnel.server(RemoteTunnel.HELLO + token), "check 를 기다리지 않고 바로");
        assertTrue(tunnel.check());
        assertTrue(did.contains("stop dev") && did.contains("hidden"));
        assertNull(tunnel.host());
    }

    @Test void 통로_프로그램이_끝나면_닫는다_다시_열지_않는다() throws IOException {
        tunnel.open("dev", 10);
        alive = false;
        assertTrue(tunnel.check());
        assertFalse(tunnel.check());
        assertEquals(1, did.stream().filter(d -> d.startsWith("start")).count(), "다시 붙지 않는다");
    }

    @Test void 한_번에_하나만() throws IOException {
        tunnel.open("dev", 10);
        IOException e = assertThrows(IOException.class, () -> tunnel.open("other", 10));
        assertTrue(e.getMessage().contains("dev"), e.getMessage());
        assertThrows(IOException.class, () -> tunnel.open("dev", 10));
    }

    @Test void 이름과_시간은_좁게_받는다() {
        for (String bad : new String[]{"-oProxyCommand=x", "-p", "a b", "a%h", "", "a;b", "user@host", "x".repeat(65), null})
            assertThrows(IOException.class, () -> tunnel.open(bad, 10), String.valueOf(bad));
        assertThrows(IOException.class, () -> tunnel.open("dev", 0));
        assertThrows(IOException.class, () -> tunnel.open("dev", RemoteTunnel.MAX_MINUTES + 1));
        assertTrue(did.isEmpty(), "우분투에 닿지 않는다");
        assertTrue(RemoteTunnel.validHost("my-server.example_1"));
    }

    @Test void 열지_못하면_아무것도_남지_않는다() {
        fail = new IOException("서버의 호스트 키를 아직 모름");
        IOException e = assertThrows(IOException.class, () -> tunnel.open("dev", 10));
        assertEquals("서버의 호스트 키를 아직 모름", e.getMessage());
        assertNull(tunnel.host());
        assertFalse(did.contains("shown dev"));
    }

    @Test void 여는_동안_닫으라고_하면_열린_뒤_바로_닫는다() {
        whileStarting = tunnel::close;
        assertThrows(IOException.class, () -> tunnel.open("dev", 10));
        assertTrue(did.contains("stop dev"));
        assertNull(tunnel.host());
        assertNull(tunnel.server(RemoteTunnel.HELLO + token));
    }
}
