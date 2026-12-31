package io.github.gjaku1031.pocketop.net;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.text.TestTexts;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** 우분투의 포트가 폰에서 언제 열리고 닫히는지. 진짜 소켓과 가짜 relay 로 */
class PhonePortsTest {
    private static final PortGuest.Server ECHO = (in, out) -> {
        byte[] all = in.readAllBytes();   // 앱이 "다 보냈다" 를 알려야 끝난다
        out.write(all);
    };
    private static final PortGuest.Server SSH = (in, out) -> {
        out.write("SSH-2.0-test\r\n".getBytes(StandardCharsets.US_ASCII));
        for (int b; (b = in.read()) >= 0; ) out.write(b);
    };

    private final class Phone implements PhonePorts.Phone {
        volatile boolean canShow = true, lets = true;
        final List<String> shown = new CopyOnWriteArrayList<>();
        volatile Map<Integer, Integer> kept;

        @Override public boolean canShow() { return canShow; }
        @Override public void shown(List<PhonePorts.Outside> open) {
            shown.add(open.stream().map(o -> o.phone() + (o.password() ? "+password" : "")).collect(Collectors.joining(",")));
        }
        @Override public boolean lets(InetAddress mine) { return lets; }
        @Override public List<String> addresses() { return List.of(); }
        @Override public void keep(Map<Integer, Integer> chosen) { kept = chosen; }
    }

    private final Phone phone = new Phone();
    private PortGuest guest;
    private PhonePorts ports;

    @BeforeEach void on() throws IOException {
        TestTexts.use("en");
        guest = new PortGuest();
        ports = new PhonePorts(guest, phone, Map.of(), 50);
    }

    @AfterEach void off() throws IOException {
        ports.close();
        guest.close();
    }

    private static int free() throws IOException {
        try (ServerSocket s = new ServerSocket(0)) {
            return s.getLocalPort();
        }
    }

    private static void await(String what, BooleanSupplier done) throws InterruptedException {
        for (int i = 0; !done.getAsBoolean(); i++) {
            assertTrue(i < 1000, what);
            Thread.sleep(10);
        }
    }

    private static String event(int... ports) {
        return "{\"ports\":[" + java.util.Arrays.stream(ports).mapToObj(p -> "{\"port\":" + p + ",\"addr\":\"0.0.0.0\",\"uid\":0}").collect(Collectors.joining(",")) + "]}";
    }

    private static Socket connect(int port) throws IOException {
        Socket s = new Socket();
        s.setSoTimeout(10_000);
        s.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 5000);
        return s;
    }

    private static String talk(int port, String say) throws IOException {
        try (Socket s = connect(port)) {
            s.getOutputStream().write(say.getBytes(StandardCharsets.UTF_8));
            s.shutdownOutput();
            return new String(s.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static boolean closed(int port) {
        try (Socket s = connect(port)) {
            return false;
        } catch (IOException e) {
            return true;
        }
    }

    private PhonePorts.State state() { return ports.outside().get(0).state(); }

    @Test void 우분투의_포트가_폰의_같은_번호로_열리고_꺼지면_닫힌다() throws Exception {
        int p = free();
        guest.servers.put(p, ECHO);
        ports.heard(event(p, 22));
        assertEquals(List.of(p), ports.inside(), "1024 아래는 앱이 열 수 없다");
        String much = "가".repeat(200_000);
        assertEquals(much, talk(p, much));
        assertEquals("-", guest.seen.get(0));
        ports.heard(null);
        assertTrue(closed(p));
        ports.heard(event(p));
        assertEquals("다시", talk(p, "다시"));
    }

    @Test void localhost_로_닿지_않는_것은_열지_않는다() {
        assertEquals(Set.of(1, 2, 3, 4), PhonePorts.reachable("""
                {"ports":[{"port":1,"addr":"0.0.0.0"},{"port":2,"addr":"::"},{"port":3,"addr":"127.0.0.1"},{"port":4,"addr":"::1"},
                          {"port":53,"addr":"127.0.0.53"},{"port":80,"addr":"192.0.2.7"}]}"""));
        assertEquals(Set.of(), PhonePorts.reachable("{}"));
    }

    @Test void 폰의_다른_앱이_쓰던_번호는_비면_연다() throws Exception {
        int p;
        try (ServerSocket other = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            p = other.getLocalPort();
            guest.servers.put(p, ECHO);
            ports.heard(event(p));
            assertEquals(List.of(p), ports.taken());
        }
        await("빈 번호", () -> ports.inside().contains(p));
        assertEquals(List.of(), ports.taken());
    }

    @Test void 문은_정한_수까지만_연다() {
        ports.heard(event(java.util.stream.IntStream.range(20_000, 20_000 + 2 * PhonePorts.MAX_DOORS).toArray()));
        assertTrue(ports.inside().size() + ports.taken().size() <= PhonePorts.MAX_DOORS);
    }

    @Test void SSH_만_바깥에_열고_닫으면_들어온_연결도_끊는다() throws Exception {
        int web = free(), ssh = free(), out = free();
        guest.servers.put(web, ECHO);
        guest.servers.put(ssh, SSH);
        ports.heard(event(web, ssh));
        assertThrows(ShownFailure.class, () -> ports.look(web, web), "인사를 기다리는 서버는 SSH 가 아니다");
        assertEquals("Nothing listens on port 9 in Ubuntu", assertThrows(ShownFailure.class, () -> ports.look(9, 8009)).text());
        assertFalse(ports.look(ssh, out));
        ports.open(ssh, out, false);
        assertEquals(PhonePorts.State.OPEN, state());
        assertEquals(Map.of(ssh, out), phone.kept);
        assertEquals("SSH-2.0-test\r\nhi", talk(out, "hi"));
        try (Socket s = connect(out)) {
            assertEquals('S', s.getInputStream().read());
            assertEquals(List.of(ssh), ports.shut(0));
            while (true) if (s.getInputStream().read() < 0) break;
        } catch (IOException e) {
            // RST 로 끊겨도 된다
        }
        assertTrue(closed(out));
        assertEquals(Map.of(), phone.kept);
        assertEquals(List.of(Integer.toString(out), ""), phone.shown);
    }

    @Test void 같은_번호로_바깥에_열고_닫으면_폰_안의_문으로_돌아온다() throws Exception {
        int p = free();
        guest.servers.put(p, SSH);
        ports.heard(event(p));
        ports.open(p, p, false);
        assertEquals(List.of(), ports.inside());
        ports.shut(p);
        assertEquals(List.of(p), ports.inside());
    }

    @Test void 받지_않는_네트워크로_온_연결은_한_글자도_주지_않고_끊는다() throws Exception {
        int ssh = free(), out = free();
        guest.servers.put(ssh, SSH);
        ports.heard(event(ssh));
        ports.open(ssh, out, false);
        int before = guest.seen.size();
        phone.lets = false;
        try (Socket s = connect(out)) {
            assertEquals(-1, s.getInputStream().read());
        }
        assertEquals(before, guest.seen.size(), "우분투에 닿지 않았다");
    }

    @Test void 연_뒤에_다른_프로그램이_그_번호를_쓰면_넘기지_않는다() throws Exception {
        int ssh = free(), out = free();
        guest.servers.put(ssh, SSH);
        ports.heard(event(ssh));
        ports.open(ssh, out, false);
        guest.servers.put(ssh, (in, o) -> o.write("HTTP/1.1 200 OK\r\n".getBytes(StandardCharsets.US_ASCII)));
        assertEquals("", talk(out, "GET /"));
    }

    @Test void 비밀번호를_받는_서버는_허용했을_때만_열고_알린다() throws Exception {
        int ssh = free(), out = free();
        guest.servers.put(ssh, SSH);
        guest.said = "ubuntu@localhost: Permission denied (publickey,password).\r\n";
        ports.heard(event(ssh));
        assertTrue(ports.look(ssh, out));
        assertThrows(ShownFailure.class, () -> ports.open(ssh, out, false));
        assertEquals(List.of(), ports.outside());
        ports.open(ssh, out, true);
        assertEquals(List.of(out + "+password"), phone.shown);
    }

    @Test void 자격_없이_들이거나_알_수_없는_서버는_열지_않는다() throws Exception {
        int ssh = free();
        guest.servers.put(ssh, SSH);
        ports.heard(event(ssh));
        guest.code = 0;
        assertThrows(ShownFailure.class, () -> ports.look(ssh, ssh));
        guest.code = 255;
        guest.said = "Connection reset by peer";
        assertThrows(ShownFailure.class, () -> ports.look(ssh, ssh));
        guest.said = "Permission denied (publickey)";
        phone.canShow = false;
        assertThrows(ShownFailure.class, () -> ports.look(ssh, ssh), "보일 수 없으면 열지 않는다");
    }

    @Test void 다시_켜면_허용한_것을_확인하고_다시_연다() throws Exception {
        int ssh = free(), out = free();
        ports.close();
        ports = new PhonePorts(guest, phone, PhonePorts.read(ssh + ":" + out + ",x,5:80,"), 50);
        assertEquals(PhonePorts.State.WAITING, state());
        guest.servers.put(ssh, SSH);
        guest.code = 0;   // 그사이 아무나 들이게 바뀌었다
        ports.heard(event(ssh));
        await("거절", () -> state() == PhonePorts.State.REFUSED);
        assertTrue(closed(out));
        guest.code = 255;
        await("고친 뒤", () -> state() == PhonePorts.State.OPEN);
        ports.heard(event());
        assertEquals(PhonePorts.State.WAITING, state());
        assertEquals("", phone.shown.get(phone.shown.size() - 1));
        ports.heard(event(ssh));
        await("서버가 다시 뜸", () -> state() == PhonePorts.State.OPEN);
    }

    @Test void 서버가_다시_떠도_이어진_연결은_그대로다() throws Exception {
        int ssh = free(), out = free();
        guest.servers.put(ssh, SSH);
        ports.heard(event(ssh));
        ports.open(ssh, out, false);
        try (Socket s = connect(out)) {
            s.getInputStream().readNBytes(14);
            ports.heard(event());
            assertTrue(closed(out));
            s.getOutputStream().write('x');
            assertEquals('x', s.getInputStream().read());
        }
    }

    @Test void 바깥의_번호가_겹치면_열지_않고_전의_것을_둔다() throws Exception {
        int ssh = free(), two = free(), out = free();
        guest.servers.put(ssh, SSH);
        guest.servers.put(two, SSH);
        ports.heard(event(ssh, two));
        ports.open(ssh, out, false);
        assertThrows(ShownFailure.class, () -> ports.open(two, out, false));
        try (ServerSocket other = new ServerSocket(0)) {
            assertThrows(ShownFailure.class, () -> ports.open(ssh, other.getLocalPort(), false));
        }
        assertEquals(Map.of(ssh, out), phone.kept);
        assertEquals(PhonePorts.State.OPEN, state());
    }

    @Test void 밖의_기계마다_다른_주소를_대신_쓴다() throws Exception {
        String a = PhonePorts.stand(InetAddress.getByName("192.0.2.1")), b = PhonePorts.stand(InetAddress.getByName("192.0.2.2"));
        assertFalse(a.equals(b));
        assertEquals(a, PhonePorts.stand(InetAddress.getByName("192.0.2.1")));
        assertTrue(Stream.of(a, b).allMatch(s -> s.startsWith("127.") && !s.startsWith("127.0.")));
        assertEquals(PhonePorts.stand(InetAddress.getByName("2001:db8::1")), PhonePorts.stand(InetAddress.getByName("2001:db8::2")), "같은 /64");
        assertNull(PhonePorts.stand(InetAddress.getLoopbackAddress()));
    }

    @Test void 와이파이와_VPN_과_핫스팟은_받고_모바일은_받지_않는다() throws Exception {
        InetAddress wifi = InetAddress.getByName("192.0.2.1"), mobile = InetAddress.getByName("2001:db8::1"), vpn = InetAddress.getByName("198.51.100.1"),
                other = InetAddress.getByName("203.0.113.1");
        List<Reach.Net> nets = List.of(new Reach.Net(List.of(wifi), false, false), new Reach.Net(List.of(mobile), true, false), new Reach.Net(List.of(vpn), true, true));
        assertTrue(Reach.lets(wifi, nets, "wlan0"));
        assertTrue(Reach.lets(vpn, nets, "tun0"), "모바일 위의 VPN");
        assertFalse(Reach.lets(mobile, nets, "rmnet_data0"));
        assertTrue(Reach.lets(InetAddress.getLoopbackAddress(), nets, "lo"));
        for (String ok : List.of("swlan0", "wlan1", "ap0", "rndis0", "bt-pan", "tun1")) assertTrue(Reach.lets(other, nets, ok), ok);
        for (String no : List.of("rmnet_data1", "v4-rmnet_data0", "ccmni0", "avf_tap_pocketop", "dummy0")) assertFalse(Reach.lets(other, nets, no), no);
        assertFalse(Reach.lets(other, nets, null));
    }

    @Test void ssh_의_답을_읽는다() {
        assertEquals(SshCheck.Login.KEY, SshCheck.read("x: Permission denied (publickey).", 255));
        assertEquals(SshCheck.Login.PASSWORD, SshCheck.read("x: Permission denied (publickey,keyboard-interactive).", 255));
        assertEquals(SshCheck.Login.UNKNOWN, SshCheck.read("timeout: failed to run command 'ssh'", 127));
        assertEquals(SshCheck.Login.UNKNOWN, SshCheck.read("", -1));
        assertEquals(SshCheck.Login.NONE, SshCheck.read("", 0));
        assertEquals(SshCheck.Login.NONE, SshCheck.read("This account is not available", 1));
    }

    @Test void 적어_둔_것을_다시_읽는다() {
        Map<Integer, Integer> m = Map.of(22, 8022, 2222, 2222);
        assertEquals(m, PhonePorts.read(PhonePorts.write(new java.util.TreeMap<>(m))));
        assertEquals(Map.of(), PhonePorts.read(""));
        assertEquals(8022, PhonePorts.numberFor(22));
        assertEquals(2222, PhonePorts.numberFor(2222));
    }
}
