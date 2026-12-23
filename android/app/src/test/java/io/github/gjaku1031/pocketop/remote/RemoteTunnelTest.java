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
    boolean alive = true, lost;
    String token;
    IOException fail;
    Runnable whileStarting;
    boolean canShow = true;
    String to;
    final List<String> did = new ArrayList<>();
    long shownUntil = -1;
    /** 허용 창에 보였다고 치는 닿을 곳 */
    static final String D = "me@192.0.2.10:22";
    final RemoteTunnel tunnel = new RemoteTunnel(new RemoteTunnel.Port() {
        @Override public RemoteTunnel.Running start(String host, String destination, String t, long seconds) throws IOException {
            did.add("start " + host + " " + seconds);
            to = destination;
            if (whileStarting != null) whileStarting.run();
            if (fail != null) throw fail;
            token = t;
            return new RemoteTunnel.Running() {
                @Override public boolean alive() { return alive; }
                @Override public boolean lost() { return lost; }
                @Override public void stop() { did.add("stop " + host); }
            };
        }
        @Override public String resolve(String host) { return "me@192.0.2.10:22"; }
        @Override public long now() { return now; }
        @Override public long wall() { return now; }
    }, new RemoteTunnel.Display() {
        @Override public boolean canShow() { return canShow; }
        @Override public void shown(String host, long until) { did.add("shown " + host); shownUntil = until; }
        @Override public void hidden() { did.add("hidden"); }
        @Override public void lost(String host) { did.add("lost " + host); }
    });

    @Test void 열면_통로_토큰으로만_그_서버의_부름이_되고_닫으면_버린다() throws IOException {
        assertNull(tunnel.server("pocketop-remote 1 " + "0".repeat(64)), "열기 전에는 아무 토큰도 받지 않는다");
        tunnel.open("dev", 30, D);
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
        tunnel.open("dev", 5, D);
        String first = token;
        tunnel.close();
        tunnel.open("dev", 5, D);
        assertFalse(first.equals(token));
        assertNull(tunnel.server(RemoteTunnel.HELLO + first));
    }

    @Test void 한도_없이_열면_닫을_때까지_열려_있고_알림은_닫을_때까지로_보인다() throws IOException {
        now = 1_000;
        tunnel.open("dev", RemoteTunnel.NO_LIMIT, D);
        assertEquals(List.of("start dev 0", "shown dev"), did, "통로 프로그램에도 한도 없음(0)");
        assertEquals(0, shownUntil, "알림에는 닫힐 때가 없다");
        assertTrue(tunnel.status().contains("한도 없음"), tunnel.status());
        now += 30L * 24 * 3600_000;   // 한 달 뒤에도
        assertFalse(tunnel.check());
        assertEquals("dev", tunnel.server(RemoteTunnel.HELLO + token));
        RemoteTunnel.Peer peer = tunnel.peer(RemoteTunnel.HELLO + token);
        assertTrue(peer.open());
        tunnel.close();
        assertFalse(peer.open());
        assertNull(tunnel.server(RemoteTunnel.HELLO + token));
        assertTrue(did.contains("hidden"));
    }

    @Test void 시간이_지나면_토큰을_받지_않고_check_가_닫는다() throws IOException {
        tunnel.open("dev", 1, D);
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
        tunnel.open("dev", 10, D);
        alive = false;
        assertTrue(tunnel.check());
        assertFalse(tunnel.check());
        assertEquals(1, did.stream().filter(d -> d.startsWith("start")).count(), "다시 붙지 않는다");
    }

    @Test void 끊겨서_닫히면_한_번_알리고_다시_열지_않는다() throws IOException {
        tunnel.open("dev", RemoteTunnel.NO_LIMIT, D);
        alive = false;
        lost = true;
        assertTrue(tunnel.check());
        assertFalse(tunnel.check());
        assertEquals(List.of("start dev 0", "shown dev", "stop dev", "hidden", "lost dev"), did, "열려 있음 알림을 걷은 뒤 끊김 알림 하나");
        alive = true;
        tunnel.open("dev", RemoteTunnel.NO_LIMIT, D);
        assertEquals("shown dev", did.get(did.size() - 1), "다시 열면 열려 있음이 끊김을 갈음한다 (AndroidRemote.shown 이 지운다)");
    }

    @Test void 사람이_닫거나_시간이_다_됐거나_우분투가_꺼진_것은_끊김으로_알리지_않는다() throws IOException {
        tunnel.open("dev", 10, D);
        lost = true;   // 닫느라 연결이 끊긴 것까지
        tunnel.close();
        assertFalse(tunnel.check());
        tunnel.open("dev", 1, D);
        now += 60_000;
        alive = false;
        assertTrue(tunnel.check(), "시간 한도");
        alive = true;
        tunnel.open("dev", 10, D);
        alive = false;
        lost = false;   // 통로 프로그램이 끊겼다고 하지 않고 끝났다 (앱 종료·우분투 다시 설치가 죽임)
        assertTrue(tunnel.check());
        assertTrue(did.stream().noneMatch(d -> d.startsWith("lost")), did.toString());
    }

    @Test void 한_번에_하나만() throws IOException {
        tunnel.open("dev", 10, D);
        IOException e = assertThrows(IOException.class, () -> tunnel.open("other", 10, D));
        assertTrue(e.getMessage().contains("dev"), e.getMessage());
        assertThrows(IOException.class, () -> tunnel.open("dev", 10, D));
    }

    @Test void 이름과_시간은_좁게_받는다() {
        for (String bad : new String[]{"-oProxyCommand=x", "-p", "a b", "a%h", "", "a;b", "user@host", "x".repeat(65), null})
            assertThrows(IOException.class, () -> tunnel.open(bad, 10, D), String.valueOf(bad));
        assertThrows(IOException.class, () -> tunnel.open("dev", -1, D));
        assertThrows(IOException.class, () -> tunnel.open("dev", RemoteTunnel.MAX_MINUTES + 1, D));
        assertTrue(did.isEmpty(), "우분투에 닿지 않는다");
        assertTrue(RemoteTunnel.validHost("my-server.example_1"));
    }

    @Test void 열지_못하면_아무것도_남지_않는다() {
        fail = new IOException("서버의 호스트 키를 아직 모름");
        IOException e = assertThrows(IOException.class, () -> tunnel.open("dev", 10, D));
        assertEquals("서버의 호스트 키를 아직 모름", e.getMessage());
        assertNull(tunnel.host());
        assertFalse(did.contains("shown dev"));
    }

    @Test void 여는_동안_닫으라고_하면_열린_뒤_바로_닫는다() {
        whileStarting = tunnel::close;
        assertThrows(IOException.class, () -> tunnel.open("dev", 10, D));
        assertTrue(did.contains("stop dev"));
        assertNull(tunnel.host());
        assertNull(tunnel.server(RemoteTunnel.HELLO + token));
    }

    @Test void 허용_창에_보인_닿을_곳을_통로_프로그램에_준다() throws IOException {
        assertEquals(D, tunnel.destination("dev"));
        tunnel.open("dev", 10, D);
        assertEquals(D, to, "프로그램이 다시 읽어 다르면 열지 않는다 (pocketop-remote-test)");
        assertThrows(IOException.class, () -> tunnel.destination("-oProxyCommand=x"));
    }

    @Test void 열려_있음을_보일_수_없으면_열지_않는다() {
        canShow = false;
        IOException e = assertThrows(IOException.class, () -> tunnel.open("dev", 10, D));
        assertTrue(e.getMessage().contains("알림"), e.getMessage());
        assertTrue(did.isEmpty(), "우분투에 닿지 않는다");
    }

    @Test void 붙은_쪽은_그_통로가_닫히면_열려_있지_않다_다시_열어도_다른_통로다() throws IOException {
        tunnel.open("dev", 10, D);
        RemoteTunnel.Peer peer = tunnel.peer(RemoteTunnel.HELLO + token);
        assertEquals("dev", peer.host());
        assertTrue(peer.open());
        tunnel.close();
        assertFalse(peer.open());
        tunnel.open("dev", 10, D);
        assertFalse(peer.open(), "닫혔다 다시 연 통로는 다른 통로");
        assertNull(tunnel.peer(RemoteTunnel.HELLO + "0".repeat(64)));
        now += 11 * 60_000;
        assertFalse(tunnel.peer(RemoteTunnel.HELLO + token) != null && tunnel.peer(RemoteTunnel.HELLO + token).open(), "시간이 지나면");
    }
}
