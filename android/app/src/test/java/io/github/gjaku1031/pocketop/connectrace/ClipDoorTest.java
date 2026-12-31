package io.github.gjaku1031.pocketop.connectrace;

import io.github.gjaku1031.pocketop.door.DoorAuth;
import io.github.gjaku1031.pocketop.door.TestDoorKeys;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** 클립보드 문 (#407, ADR-0074): 앱의 키로 서명한 쪽만 글을 보내고, 상주는 받은 글을 넣기만 한다 */
class ClipDoorTest {
    private static final String APK = "/data/app/~~x==/io.example-y==/base.apk";
    private static final String ABOUT = ClipDoor.describe(120, 1000, 0, APK);
    private final List<String> put = new ArrayList<>();
    private final ClipDoor.Setter setter = (t, secret) -> { put.add(t + (secret ? " (비밀)" : "")); return null; };

    /** 127.0.0.1 에서 상주 한 연결과 Pocketop 한 번 보내기를 맞붙인다. [Pocketop 쪽 답, 상주 쪽 결과] */
    private String[] exchange(TestDoorKeys server, TestDoorKeys client, String text, ClipDoor.Setter s) throws Exception { return exchange(server, client, text, false, s); }

    private String[] exchange(TestDoorKeys serverKey, TestDoorKeys clientKey, String text, boolean secret, ClipDoor.Setter s) throws Exception {
        try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            CompletableFuture<String> server = CompletableFuture.supplyAsync(() -> {
                try (Socket c = ss.accept()) {
                    c.setSoTimeout(3000);
                    return ClipDoor.serve(c.getInputStream(), c.getOutputStream(), serverKey.door(), ss.getLocalPort(), ABOUT, s, () -> { });
                } catch (IOException e) { return "IOException " + e.getMessage(); }
            });
            String client;
            try (Socket c = new Socket(InetAddress.getLoopbackAddress(), ss.getLocalPort())) {
                c.setSoTimeout(3000);
                client = ClipDoor.send(c.getInputStream(), c.getOutputStream(), clientKey.app(), ss.getLocalPort(), text, secret);
            } catch (IOException e) { client = "IOException " + e.getMessage(); }
            return new String[]{client, server.get(5, TimeUnit.SECONDS)};
        }
    }

    @Test void 앱의_키로_서명하면_글이_그대로_간다() throws Exception {
        TestDoorKeys k = TestDoorKeys.make();
        String[] r = exchange(k, k, "한글 😀 line\nend", setter);
        assertNull(r[0]);
        assertEquals("넣음 " + "한글 😀 line\nend".getBytes("UTF-8").length + "바이트", r[1]);
        assertEquals(List.of("한글 😀 line\nend"), put);
    }

    @Test void 비밀이라는_표시도_간다() throws Exception {
        TestDoorKeys k = TestDoorKeys.make();
        String[] r = exchange(k, k, "암호", true, setter);
        assertNull(r[0]);
        assertEquals("넣음 (비밀)", r[1], "상주의 로그에는 길이도 남지 않는다");
        assertEquals(List.of("암호 (비밀)"), put);
    }

    @Test void 앱의_키가_아닌_것으로_서명하면_넣지_못한다() throws Exception {
        String[] r = exchange(TestDoorKeys.make(), TestDoorKeys.make(), "남의 글", setter);
        assertEquals("거절: 앱의 서명이 아님", r[1]);
        assertTrue(r[0].startsWith("IOException"), r[0]);   // 상주가 끊는다
        assertEquals(List.of(), put);
    }

    @Test void 상주가_넣지_못하면_까닭이_Pocketop_에_온다() throws Exception {
        TestDoorKeys k = TestDoorKeys.make();
        String[] r = exchange(k, k, "글", (t, secret) -> "setPrimaryClip 이 SecurityException 를 던짐");
        assertEquals("상주가 넣지 못함: setPrimaryClip 이 SecurityException 를 던짐", r[0]);
    }

    @Test void 상주를_흉내내는_것에는_글을_보내지_않는다() throws Exception {
        // 상주가 죽은 뒤 그 포트를 다른 앱이 잡았다: 문 토큰을 모르니 제 증명을 못 하고, Pocketop 은 길이·글을 보내지 않는다
        java.io.ByteArrayOutputStream sent = new java.io.ByteArrayOutputStream();
        InputStream fake = new java.io.ByteArrayInputStream(
                (ClipDoor.HELLO + " 00112233445566778899aabbccddeeff\n" + "0".repeat(64) + "\n").getBytes("UTF-8"));
        String r = ClipDoor.send(fake, sent, TestDoorKeys.make().app(), 40000, "비밀번호", true);
        assertTrue(r.startsWith("상주를 확인하지 못함"), r);
        assertEquals(1, sent.toString("UTF-8").split("\n").length, "nonce·서명 한 줄만 보냈다");
        assertTrue(!sent.toString("UTF-8").contains("비밀번호"));
    }

    @Test void 상주가_아닌_것이_답하면_멈춘다() throws IOException {
        OutputStream sink = new java.io.ByteArrayOutputStream();
        String r = ClipDoor.send(new java.io.ByteArrayInputStream("HTTP/1.1 400\n".getBytes("UTF-8")), sink, TestDoorKeys.make().app(), 1, "글", false);
        assertTrue(r.startsWith("상주가 아닌 것이 답함"), r);
    }

    /** 상주 한 연결에 손으로 짠 Pocketop 쪽을 붙인다: client 가 소켓 스트림으로 말하고, 상주 쪽 결과를 돌려준다 */
    private String serveAgainst(TestDoorKeys k, ClientScript client) throws Exception {
        try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            CompletableFuture<String> server = CompletableFuture.supplyAsync(() -> {
                try (Socket c = ss.accept()) {
                    DoorAuth.Deadline d = new DoorAuth.Deadline(c, 1000);
                    return ClipDoor.serve(d.in(), c.getOutputStream(), k.door(), ss.getLocalPort(), ABOUT, setter, () -> d.extend(1000));
                } catch (IOException e) { return "IOException " + e.getClass().getSimpleName(); }
            });
            try (Socket c = new Socket(InetAddress.getLoopbackAddress(), ss.getLocalPort())) {
                c.setSoTimeout(5000);
                client.talk(new java.io.BufferedReader(new java.io.InputStreamReader(c.getInputStream(), "UTF-8")), c.getOutputStream(), ss.getLocalPort());
            } catch (IOException e) {
                // 상주가 끊었다
            }
            return server.get(5, TimeUnit.SECONDS);
        }
    }

    interface ClientScript { void talk(java.io.BufferedReader in, OutputStream out, int port) throws Exception; }

    private static void line(OutputStream out, String s) throws IOException { out.write((s + "\n").getBytes("UTF-8")); out.flush(); }

    @Test void 예전_연결의_서명을_다시_보내도_받지_않는다() throws Exception {
        // 재생: 지난 연결에서 엿본 Pocketop 의 서명은 그 연결의 상주 nonce 에 묶여 있다
        TestDoorKeys k = TestDoorKeys.make();
        String app = "00112233445566778899aabbccddeeff";
        String r = serveAgainst(k, (in, out, port) -> {
            in.readLine();
            line(out, app + " " + k.signer().sign(DoorAuth.proofText("", "ffeeddccbbaa99887766554433221100", app, port)));
            in.readLine();
        });
        assertEquals("거절: 앱의 서명이 아님", r);
        assertEquals(List.of(), put);
    }

    @Test void 다른_포트의_문에_한_서명은_받지_않는다() throws Exception {
        // 중계: 옛 포트를 잡은 것이 앱과 새 문 사이에서 말을 나르면, 앱은 제가 붙은(옛) 포트로 서명해 새 문의 포트와 맞지 않는다
        TestDoorKeys k = TestDoorKeys.make();
        String app = "00112233445566778899aabbccddeeff";
        String r = serveAgainst(k, (in, out, port) -> {
            String nonce = in.readLine().split(" ")[1];
            line(out, app + " " + k.signer().sign(DoorAuth.proofText("", nonce, app, port + 1)));
            in.readLine();
        });
        assertEquals("거절: 앱의 서명이 아님", r);
        assertEquals(List.of(), put);
    }

    @Test void 다른_문의_이름으로_한_서명은_받지_않는다() throws Exception {
        TestDoorKeys k = TestDoorKeys.make();
        String app = "00112233445566778899aabbccddeeff";
        String r = serveAgainst(k, (in, out, port) -> {
            String nonce = in.readLine().split(" ")[1];
            line(out, app + " " + k.signer().sign(DoorAuth.proofText("worker", nonce, app, port)));
            in.readLine();
        });
        assertEquals("거절: 앱의 서명이 아님", r);
    }

    @Test void 인증_뒤_이상한_길이는_넣지_않는다() throws Exception {
        TestDoorKeys k = TestDoorKeys.make();
        for (String len : new String[]{"abc", "-5", String.valueOf(ClipDoor.MAX_BYTES + 1)}) {
            String r = serveAgainst(k, (in, out, port) -> {
                String nonce = in.readLine().split(" ")[1];
                String app = "00112233445566778899aabbccddeeff";
                line(out, app + " " + k.signer().sign(DoorAuth.proofText("", nonce, app, port)));
                in.readLine();
                line(out, len);
                in.readLine();
            });
            assertTrue(r.startsWith("거절: "), len + " → " + r);
        }
        assertEquals(List.of(), put);
    }

    @Test void 느리게_보내는_쪽은_인증_시한에_끊긴다() throws Exception {
        // 한 바이트씩 0.3초마다: 읽을 때마다의 시한(소켓 timeout)으로는 끊기지 않지만 전체 시한(1초)에 끊긴다
        long t0 = System.nanoTime();
        String r = serveAgainst(TestDoorKeys.make(), (in, out, port) -> {
            in.readLine();
            for (int i = 0; i < 20; i++) { out.write('0'); out.flush(); Thread.sleep(300); }
        });
        long ms = (System.nanoTime() - t0) / 1_000_000;
        assertEquals("IOException SocketTimeoutException", r);
        assertTrue(ms < 3000, ms + "ms");
        assertEquals(List.of(), put);
    }

    @Test void 커널_표에서_상대_쪽_소켓의_uid_를_찾는다() {
        // /proc/net/tcp6 모양: 상주(셸 2000)가 받은 쪽 줄과 Pocketop(10051)이 건 쪽 줄. 상주 포트 0x9C40=40000, Pocketop 포트 0xD431=54321
        String t = "  sl  local_address                         remote_address                        st tx_queue rx_queue tr tm->when retrnsmt   uid  timeout inode\n"
                + "   0: 0000000000000000FFFF00000100007F:9C40 00000000000000000000000000000000:0000 0A 00000000:00000000 00:00000000 00000000  2000        0 1 1\n"
                + "   1: 0000000000000000FFFF00000100007F:9C40 0000000000000000FFFF00000100007F:D431 01 00000000:00000000 00:00000000 00000000  2000        0 2 1\n"
                + "   2: 0000000000000000FFFF00000100007F:D431 0000000000000000FFFF00000100007F:9C40 01 00000000:00000000 00:00000000 00000000 10051        0 3 1\n";
        byte[] lo = {127, 0, 0, 1};
        assertEquals(10051, DoorAuth.peerUid(t, lo, 54321, lo, 40000));
        assertEquals(-1, DoorAuth.peerUid(t, lo, 11111, lo, 40000));
        assertEquals(-1, DoorAuth.peerUid("", lo, 54321, lo, 40000));
    }

    @Test void 포트_번호만_같은_다른_주소의_연결을_앱의_것으로_보지_않는다() {
        // 앱(10051)이 127.0.0.1:54321 로 붙어 있는 동안 다른 앱(10099)이 127.0.0.2 의 같은 포트 번호에서 붙었다.
        // 앱의 줄은 tcp6 표에, 다른 앱의 줄(AF_INET 소켓)은 tcp 표에 있다: 문은 tcp6 표를 먼저 본다
        String tcp6 = "   2: 0000000000000000FFFF00000100007F:D431 0000000000000000FFFF00000100007F:9C40 01 00000000:00000000 00:00000000 00000000 10051        0 3 1\n";
        String tcp = "   0: 0200007F:D431 0100007F:9C40 01 00000000:00000000 00:00000000 00000000 10099        0 4 1\n";
        byte[] lo = {127, 0, 0, 1}, other = {127, 0, 0, 2};
        assertEquals(-1, DoorAuth.peerUid(tcp6, other, 54321, lo, 40000), "앱의 줄을 고르지 않는다");
        assertEquals(10099, DoorAuth.peerUid(tcp, other, 54321, lo, 40000), "제 줄에서 제 uid 가 나온다: 앱이 아니라 거절된다");
        assertEquals(10051, DoorAuth.peerUid(tcp6 + tcp, lo, 54321, lo, 40000));
    }

    @Test void IPv6_루프백으로_붙은_연결도_찾는다() {
        String t = "   0: 00000000000000000000000001000000:D431 00000000000000000000000001000000:9C40 01 00000000:00000000 00:00000000 00000000 10051        0 3 1\n";
        byte[] lo6 = new byte[16];
        lo6[15] = 1;
        assertEquals(10051, DoorAuth.peerUid(t, lo6, 54321, lo6, 40000));
        assertEquals(-1, DoorAuth.peerUid(t, new byte[]{127, 0, 0, 1}, 54321, lo6, 40000));
    }

    @Test void 너무_큰_글은_문을_쓰지_않는다() throws IOException {
        String big = "a".repeat(ClipDoor.MAX_BYTES + 1);
        String r = ClipDoor.send(new java.io.ByteArrayInputStream(new byte[0]), new java.io.ByteArrayOutputStream(), TestDoorKeys.make().app(), 1, big, false);
        assertTrue(r.startsWith("글이 커서"), r);
    }

    // ================= 상주에게 묻기: 모니터를 꽂을 때 셸 대신 =================
    /** 127.0.0.1 에서 상주 한 연결(server 의 공개 키)에 Pocketop 이 묻는다 (client 의 키로 서명). [Pocketop 이 받은 답, 상주 쪽 결과] */
    private String[] askAgainst(TestDoorKeys serverKey, TestDoorKeys client) throws Exception {
        try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            CompletableFuture<String> server = CompletableFuture.supplyAsync(() -> {
                try (Socket c = ss.accept()) {
                    c.setSoTimeout(3000);
                    return ClipDoor.serve(c.getInputStream(), c.getOutputStream(), serverKey.door(), ss.getLocalPort(), ABOUT, setter, () -> { });
                } catch (IOException e) { return "IOException " + e.getMessage(); }
            });
            String about = ClipDoor.ask(ss.getLocalPort(), client.app());
            return new String[]{about, server.get(5, TimeUnit.SECONDS)};
        }
    }

    @Test void 상주의_문이_답하면_시작_인자를_알려_주고_글은_넣지_않는다() throws Exception {
        TestDoorKeys k = TestDoorKeys.make();
        String[] r = askAgainst(k, k);
        assertEquals(ABOUT, r[0]);
        assertEquals("물음에 답함", r[1]);
        assertEquals(List.of(), put);
        assertTrue(ClipDoor.same(r[0], 120, 1000, 0, APK), "같으면 셸에 붙지 않는다");
        assertFalse(ClipDoor.same(r[0], 120, 1000, 1, APK), "물러난 기억을 지웠으면 셸로 다시 띄운다");
        assertFalse(ClipDoor.same(r[0], 144, 1000, 0, APK), "목표가 바뀌었으면 셸로 다시 띄운다");
        assertFalse(ClipDoor.same(r[0], 120, 1000, 0, "/data/app/~~new==/base.apk"), "업데이트로 APK 가 바뀌었으면 셸로");
    }

    @Test void 공개_키가_다르면_답을_믿지_않는다() throws Exception {
        String[] r = askAgainst(TestDoorKeys.make(), TestDoorKeys.make());
        assertNull(r[0]);
        assertFalse(ClipDoor.same(r[0], 120, 1000, 0, APK));
    }

    @Test void 문이_답하지_않으면_셸_길로() throws Exception {
        assertNull(ClipDoor.ask(-1, TestDoorKeys.make().app()), "포트 파일이 없다");
        int closed;
        try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) { closed = ss.getLocalPort(); }
        assertNull(ClipDoor.ask(closed, TestDoorKeys.make().app()), "상주가 죽어 아무도 듣지 않는다");
    }

    @Test void 앞_판_HMAC_상주는_셸_길로() throws Exception {
        // 앞 판의 상주: 첫 줄 머리가 POCKETOPCLIP1 이다. 새 앱은 문이 아닌 것으로 보고 셸로 갈아 끼운다
        String token = TestDoorKeys.legacyToken();
        try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            CompletableFuture<Void> old = CompletableFuture.runAsync(() -> {
                try (Socket c = ss.accept()) {
                    c.setSoTimeout(3000);
                    TestDoorKeys.serveLegacy(c.getInputStream(), c.getOutputStream(), token, "POCKETOPCLIP1", "");
                } catch (IOException e) { /* 끊김 */ }
            });
            assertNull(ClipDoor.ask(ss.getLocalPort(), TestDoorKeys.make().app()));
            old.get(5, TimeUnit.SECONDS);
        }
    }

    // ================= 끝내기: 무선 디버깅이 꺼져 있어도 (ADR-0030 결정 2) =================
    /** 127.0.0.1 에서 상주 한 연결에 Pocketop 이 끝내라고 한다. [Pocketop 쪽 까닭, 상주 쪽 결과] */
    private String[] quitAgainst(TestDoorKeys serverKey, TestDoorKeys client) throws Exception {
        try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            CompletableFuture<String> server = CompletableFuture.supplyAsync(() -> {
                try (Socket c = ss.accept()) {
                    c.setSoTimeout(3000);
                    return ClipDoor.serve(c.getInputStream(), c.getOutputStream(), serverKey.door(), ss.getLocalPort(), ABOUT, setter, () -> { });
                } catch (IOException e) { return "IOException " + e.getMessage(); }
            });
            String why = ClipDoor.quit(ss.getLocalPort(), client.app());
            return new String[]{why, server.get(5, TimeUnit.SECONDS)};
        }
    }

    @Test void 끝내라고_하면_상주가_답한_뒤_끝난다() throws Exception {
        TestDoorKeys k = TestDoorKeys.make();
        String[] r = quitAgainst(k, k);
        assertNull(r[0], "답을 받은 뒤라 셸로 가지 않는다");
        assertEquals(ClipDoor.QUITTING, r[1]);
        assertEquals(List.of(), put);
    }

    @Test void 앱의_서명이_아니면_끝내지_않는다() throws Exception {
        String[] r = quitAgainst(TestDoorKeys.make(), TestDoorKeys.make());
        assertEquals("거절: 앱의 서명이 아님", r[1]);
        assertTrue(r[0] != null, "Pocketop 은 셸 길로 간다");
        // 서명 없이 말부터 보내는 쪽
        assertEquals("거절: 형식이 틀림", serveAgainst(TestDoorKeys.make(), (in, out, port) -> {
            in.readLine();
            line(out, ClipDoor.QUIT);
            in.readLine();
        }));
    }

    /**
     * 0.7.1 의 상주가 확인 뒤에 하던 말을 그대로 옮긴 것 (끝내라는 말을 모른다). 글을 넣으면 put 에 담긴다.
     *
     * @return 상주 쪽 결과
     */
    private String serve071(Socket s, TestDoorKeys k, int port) throws IOException {
        InputStream in = s.getInputStream();
        OutputStream out = s.getOutputStream();
        if (DoorAuth.serve(in, out, k.door(), "POCKETOPCLIP3", "", port) != null) return "거절";
        String size = DoorAuth.readLine(in);
        if (size.equals("who")) { DoorAuth.writeLine(out, "me " + ABOUT); return "물음에 답함"; }
        boolean secret = size.endsWith(" secret");
        int n;
        try { n = Integer.parseInt(secret ? size.substring(0, size.length() - 7) : size); }
        catch (NumberFormatException e) { DoorAuth.writeLine(out, "err 길이가 숫자가 아님"); return "거절: 길이가 숫자가 아님"; }
        put.add(new String(in.readNBytes(n), "UTF-8"));
        DoorAuth.writeLine(out, "ok");
        return "넣음";
    }

    @Test void 앱을_올린_뒤_옛_상주는_끝내라는_말에_그대로_남고_셸_길로_간다() throws Exception {
        TestDoorKeys k = TestDoorKeys.make();
        try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            CompletableFuture<List<String>> old = CompletableFuture.supplyAsync(() -> {
                List<String> did = new ArrayList<>();
                for (int i = 0; i < 3; i++) {
                    try (Socket s = ss.accept()) {
                        s.setSoTimeout(3000);
                        did.add(serve071(s, k, ss.getLocalPort()));
                    } catch (IOException e) { did.add("IOException " + e.getMessage()); }
                }
                return did;
            });
            String no = ClipDoor.quit(ss.getLocalPort(), k.app());
            assertTrue(no != null && no.contains("앞 판"), no);
            List<String> shell = new ArrayList<>();
            assertEquals("상주 1개를 내림 (문: " + no + ")", ConnectRace.takeDown(() -> no, () -> { shell.add("stop"); return "상주 1개를 내림"; }), "예전처럼 셸로 내린다");
            assertEquals(List.of("stop"), shell);
            // 셸에 닿지 못해 남았어도 하던 일은 그대로다: 물음에 답하고 글을 넣는다
            assertEquals(ABOUT, ClipDoor.ask(ss.getLocalPort(), k.app()));
            try (Socket c = new Socket(InetAddress.getLoopbackAddress(), ss.getLocalPort())) {
                c.setSoTimeout(3000);
                assertNull(ClipDoor.send(c.getInputStream(), c.getOutputStream(), k.app(), ss.getLocalPort(), "글", false));
            }
            assertEquals(List.of("거절: 길이가 숫자가 아님", "물음에 답함", "넣음"), old.get(5, TimeUnit.SECONDS));
            assertEquals(List.of("글"), put, "끝내라는 말을 글로 넣지 않는다");
        }
    }

    @Test void 앱을_내린_뒤_새_상주는_옛_앱의_말에_그대로_답한다() throws Exception {
        // 0.7.1 앱의 말: 첫 줄 머리, who, 바이트 수. 하나라도 달라지면 옛 앱이 새 상주를 문이 아닌 것으로 본다
        TestDoorKeys k = TestDoorKeys.make();
        String app = "00112233445566778899aabbccddeeff";
        List<String> heard = new ArrayList<>();
        ClientScript join = (in, out, port) -> {
            String[] hello = in.readLine().split(" ");
            heard.add(hello[0]);
            line(out, app + " " + k.signer().sign(DoorAuth.proofText("", hello[1], app, port)));
            in.readLine();
        };
        assertEquals("물음에 답함", serveAgainst(k, (in, out, port) -> { join.talk(in, out, port); line(out, "who"); heard.add(in.readLine()); }));
        assertEquals("넣음 3바이트", serveAgainst(k, (in, out, port) -> { join.talk(in, out, port); line(out, "3"); out.write("글".getBytes("UTF-8")); out.flush(); heard.add(in.readLine()); }));
        assertEquals(List.of("POCKETOPCLIP3", "me " + ABOUT, "POCKETOPCLIP3", "ok"), heard);
    }

    @Test void 내리기는_문이_먼저고_안_되면_셸이다() throws Exception {
        java.util.function.Supplier<String> never = () -> { throw new AssertionError("문이 끝냈으면 셸에 붙지 않는다"); };
        assertFalse(ConnectRace.takeDown(() -> null, never).startsWith("실패:"));
        assertTrue(ClipDoor.quit(-1, TestDoorKeys.make().app()) != null, "포트 파일이 없다");
        int closed;
        try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) { closed = ss.getLocalPort(); }
        String gone = ClipDoor.quit(closed, TestDoorKeys.make().app());
        assertEquals("듣는 상주 없음", gone);
        assertTrue(ConnectRace.takeDown(() -> gone, () -> "실패: 셸을 돌리지 못함").startsWith("실패:"), "기다리는 도구가 실패로 읽는다");
    }

    // ================= 폰 클립보드 지켜보기 (ADR-0079) =================
    /** 상주 쪽의 폰 클립보드 */
    private static final class FakePhone implements ClipWatch.Source {
        private ClipWatch.Got now = new ClipWatch.Got(ClipWatch.Kind.NONE, null);
        private volatile Runnable changed;
        String refuse;
        final CompletableFuture<Void> stopped = new CompletableFuture<>();

        void copy(ClipWatch.Kind kind, String text) {
            now = new ClipWatch.Got(kind, text);
            Runnable r = changed;
            if (r != null) r.run();
        }
        @Override public String listen(Runnable r) { if (refuse == null) changed = r; return refuse; }
        @Override public void unlisten() { changed = null; stopped.complete(null); }
        @Override public ClipWatch.Got read() { return now; }
    }

    /** 앱과 상주를 맞붙이고, 앱이 들은 것을 차례대로 heard 에 담는다. script 는 앱이 듣기 시작한 뒤에 돈다. 끝난 까닭을 돌려준다 */
    private ClipDoor.WatchEnd watch(FakePhone phone, java.util.concurrent.BlockingQueue<String> heard, WatchScript script) throws Exception {
        TestDoorKeys k = TestDoorKeys.make();
        try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
             Socket c = new Socket(InetAddress.getLoopbackAddress(), ss.getLocalPort())) {
            CompletableFuture<String> server = CompletableFuture.supplyAsync(() -> {
                try (Socket s = ss.accept()) {
                    s.setSoTimeout(3000);
                    String did = ClipDoor.serve(s.getInputStream(), s.getOutputStream(), k.door(), ss.getLocalPort(), ABOUT, setter, () -> { });
                    if (!did.equals(ClipDoor.WATCHING)) return did;
                    s.setSoTimeout(0);
                    return ClipWatch.run(s.getInputStream(), s.getOutputStream(), phone);
                } catch (IOException e) { return "IOException " + e.getMessage(); }
            });
            c.setSoTimeout(5000);
            CompletableFuture<ClipDoor.WatchEnd> app = CompletableFuture.supplyAsync(() -> {
                try {
                    return ClipDoor.watch(c.getInputStream(), c.getOutputStream(), k.app(), ss.getLocalPort(), new ClipDoor.Heard() {
                        @Override public void ready() { heard.add("ready"); }
                        @Override public void text(String text) { heard.add(text); }
                        @Override public void skipped(ClipDoor.Skip why) { heard.add(why.name()); }
                    });
                } catch (IOException e) { return new ClipDoor.WatchEnd(false, "끊김"); }
            });
            if (script != null) {
                assertEquals("ready", heard.poll(5, TimeUnit.SECONDS));
                script.run();
                c.close();
                phone.stopped.get(5, TimeUnit.SECONDS);   // 앱이 끊으면 상주도 듣기를 그친다
            }
            ClipDoor.WatchEnd end = app.get(5, TimeUnit.SECONDS);
            server.get(5, TimeUnit.SECONDS);
            return end;
        }
    }

    interface WatchScript { void run() throws Exception; }

    @Test void 지켜보는_동안_새로_복사한_글이_온다() throws Exception {
        FakePhone phone = new FakePhone();
        phone.copy(ClipWatch.Kind.TEXT, "붙기 전에 복사");
        java.util.concurrent.BlockingQueue<String> heard = new java.util.concurrent.LinkedBlockingQueue<>();
        String big = "가".repeat(200_000);
        watch(phone, heard, () -> {
            assertEquals("붙기 전에 복사", heard.poll(5, TimeUnit.SECONDS));
            phone.copy(ClipWatch.Kind.TEXT, "두 줄\n😀");
            assertEquals("두 줄\n😀", heard.poll(5, TimeUnit.SECONDS));
            phone.copy(ClipWatch.Kind.OTHER, null);   // 그림: 나를 것이 없다
            phone.copy(ClipWatch.Kind.TEXT, big);
            assertEquals(big, heard.poll(5, TimeUnit.SECONDS));
        });
        assertEquals(List.of(), put, "지켜보기는 폰 클립보드에 아무것도 넣지 않는다");
    }

    @Test void 비밀과_너무_큰_글은_까닭만_온다() throws Exception {
        FakePhone phone = new FakePhone();
        java.util.concurrent.BlockingQueue<String> heard = new java.util.concurrent.LinkedBlockingQueue<>();
        watch(phone, heard, () -> {
            assertEquals("NONE", heard.poll(5, TimeUnit.SECONDS));
            phone.copy(ClipWatch.Kind.SECRET, null);
            assertEquals("SECRET", heard.poll(5, TimeUnit.SECONDS));
            phone.copy(ClipWatch.Kind.TEXT, "a".repeat(ClipDoor.MAX_BYTES + 1));
            assertEquals("BIG", heard.poll(5, TimeUnit.SECONDS));
        });
    }

    @Test void 지켜보기를_모르는_앞_판의_상주는_안드로이드가_막은_것이_아니다() throws Exception {
        TestDoorKeys k = TestDoorKeys.make();
        try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
             Socket c = new Socket(InetAddress.getLoopbackAddress(), ss.getLocalPort())) {
            CompletableFuture<Void> old = CompletableFuture.runAsync(() -> {
                try (Socket s = ss.accept()) {
                    DoorAuth.serve(s.getInputStream(), s.getOutputStream(), k.door(), ClipDoor.HELLO, "", ss.getLocalPort());
                    DoorAuth.readLine(s.getInputStream());
                    DoorAuth.writeLine(s.getOutputStream(), "err 길이가 숫자가 아님");   // 0.6.0 의 답 그대로
                } catch (IOException e) { throw new java.io.UncheckedIOException(e); }
            });
            c.setSoTimeout(5000);
            ClipDoor.WatchEnd end = ClipDoor.watch(c.getInputStream(), c.getOutputStream(), k.app(), ss.getLocalPort(), new ClipDoor.Heard() {
                @Override public void ready() { throw new AssertionError("듣기 시작하지 않았다"); }
                @Override public void text(String text) { throw new AssertionError("글이 오지 않는다"); }
                @Override public void skipped(ClipDoor.Skip why) { throw new AssertionError("건너뛴 것이 없다"); }
            });
            old.get(5, TimeUnit.SECONDS);
            assertFalse(end.refused(), end.why());
        }
    }

    @Test void 안드로이드가_막으면_까닭과_함께_끝난다() throws Exception {
        FakePhone phone = new FakePhone();
        phone.refuse = "클립보드 듣기가 안 됨 (SecurityException)";
        ClipDoor.WatchEnd end = watch(phone, new java.util.concurrent.LinkedBlockingQueue<>(), null);
        assertTrue(end.refused());
        assertTrue(end.why().contains("SecurityException"), end.why());
    }
}
