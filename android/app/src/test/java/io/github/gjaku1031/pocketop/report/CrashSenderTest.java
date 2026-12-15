package io.github.gjaku1031.pocketop.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.json.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.zip.GZIPInputStream;

/** 크래시가 보고 한 건이 되어 서버로 가는 길 (#23). 서버는 이 JVM 안의 localhost 이고 값은 모두 지어낸 것이다 */
class CrashSenderTest {
    private static final String ID = "0123456789abcdefghijklmnop";
    private static final long T0 = 1_797_000_000_000L, HOUR = 3_600_000, DAY = 24 * HOUR;

    @TempDir Path tmp;
    private ServerSocket socket;
    /** 서버가 받은 요청 */
    private record Got(String line, Map<String, String> headers, byte[] body) {
        JSONObject json() {
            try (InputStream in = new GZIPInputStream(new ByteArrayInputStream(body))) {
                return new JSONObject(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            } catch (Exception e) { throw new AssertionError(e); }
        }
    }
    private final List<Got> got = new CopyOnWriteArrayList<>();
    /** 서버가 보고를 받은 때마다, 폰에 남아 있던 보고들의 적힌 횟수 */
    private final List<Integer> triesWhenGot = new CopyOnWriteArrayList<>();
    /** 다음 답들 ("상태" 나 "상태 Retry-After"). "cut" 은 받고 끊는다. 비면 201 */
    private final Deque<String> answers = new ArrayDeque<>();

    // 이 폰
    private boolean agreed = true;
    /** 보고에 담을 것을 다 모으기 전에 앱이 죽는다 / 얼른 얻는 것만 모으다가도 죽는다 */
    private boolean dies, diesAlways;
    private static final class Died extends Error { }
    private long now = T0, installedAt = 0;
    private Crash.App version = new Crash.App("0.3.0", 100);
    private final List<CrashSender.Exit> exits = new ArrayList<>();
    private List<String> log = List.of("12-13 20:20:01.001  1  2 I PocketopGui : 컴포지터 시작");
    private List<String> names = List.of("지어낸서재PC", "fakebox", "fakeuser");
    private boolean knowsNames = true;
    private CrashBox box;
    private CrashSender sender;

    @BeforeEach void start() throws IOException {
        socket = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        Thread t = new Thread(() -> {
            while (!socket.isClosed()) try (Socket s = socket.accept()) { answer(s); } catch (IOException ignored) { }
        }, "report-test-server");
        t.setDaemon(true);
        t.start();
        box = new CrashBox(tmp.resolve("crash").toFile());
        sender = new CrashSender(box, new ReportServer("http://127.0.0.1:" + socket.getLocalPort()), port);
        sender.look();   // 동의한 뒤 처음: 그 앞의 크래시는 보지 않는다
        now += 1000;
    }

    @AfterEach void stop() throws IOException { socket.close(); }

    private void answer(Socket s) throws IOException {
        DataInputStream in = new DataInputStream(s.getInputStream());
        String first = line(in);
        Map<String, String> h = new HashMap<>();
        for (String l; !(l = line(in)).isEmpty(); ) h.put(l.substring(0, l.indexOf(':')).toLowerCase(Locale.ROOT), l.substring(l.indexOf(':') + 1).trim());
        byte[] body = new byte[Integer.parseInt(h.getOrDefault("content-length", "0"))];
        in.readFully(body);
        if (first.startsWith("POST")) for (java.io.File f : box.waiting()) triesWhenGot.add(CrashBox.tries(f));
        got.add(new Got(first, h, body));
        String[] a = (answers.isEmpty() ? first.startsWith("DELETE") ? "204" : "201" : answers.poll()).split(" ");
        if (a[0].equals("cut")) return;   // 받고 나서 답이 끊겼다
        String json = a[0].equals("201") ? "{\"id\":\"" + ID + "\"}" : "";
        s.getOutputStream().write(("HTTP/1.1 " + a[0] + " x\r\n" + (a.length > 1 ? "Retry-After: " + a[1] + "\r\n" : "") + (a[0].equals("204") ? "" : "Content-Length: " + json.length() + "\r\n")
                + "Connection: close\r\n\r\n" + json).getBytes(StandardCharsets.ISO_8859_1));
        s.getOutputStream().flush();
    }

    private static String line(InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        for (int c; (c = in.read()) >= 0 && c != '\n'; ) if (c != '\r') sb.append((char) c);
        return sb.toString();
    }

    private final CrashSender.Port port = new CrashSender.Port() {
        @Override public boolean agreed() { return agreed; }
        @Override public long now() { return now; }
        @Override public Crash.App version() { return version; }
        @Override public long installedAt() { return installedAt; }
        @Override public List<CrashSender.Exit> nativeExits() { return exits; }
        @Override public CrashReport.Facts facts(Crash c, boolean least) {
            if (dies && !least || diesAlways) throw new Died();
            Map<String, Object> d = new HashMap<>();
            d.put("model", "SM-X000");
            d.put("sdk", 33);
            d.put("gpu", null);
            return new CrashReport.Facts("stable", d, least ? List.of() : log);
        }
        @Override public Redactor redactor() { return new Redactor(names, knowsNames); }
    };

    /** 어디서 났는지가 다른 크래시 */
    private static Throwable thrown(int where) {
        IllegalStateException e = new IllegalStateException("지어낸 글 " + where);
        e.setStackTrace(new StackTraceElement[]{new StackTraceElement("io.github.gjaku1031.pocketop.Fake", "run", "Fake.java", where)});
        return e;
    }

    private void javaCrash(int where) throws Exception {
        box.keep(new Crash(Crash.Kind.JAVA, now, "", "pocketop-fake", version, CrashText.of(thrown(where))), where);
        now += 1000;
    }

    private CrashSender.Exit nativeCrash(long at, String trace) {
        return new CrashSender.Exit() {
            @Override public long at() { return at; }
            @Override public String process() { return ":wayland"; }
            @Override public String status() { return "native crash, status=0"; }
            @Override public String trace() { return trace; }
            @Override public String log() { return "signal 6 (SIGABRT), code -1 (SI_QUEUE), fault addr --------\n"; }
        };
    }

    // ================= 기기의 이름 =================
    @Test void 두르지_않고_적은_기기_이름도_지운다() throws Exception {
        names = List.of("FAKE U2799X", "지어낸 이어폰", "Nobody Keys");
        log = List.of("12-13 20:20:01.001  1  2 I PocketopPacesetter:   외부 화면: FAKE U2799X (1) · 지금 모드 2560x1440@60.0Hz", "12-13 20:20:01.002  1  2 I PocketopMic : 지어낸 이어폰으로 바꿈",
                "12-13 20:20:01.003  1  2 I PocketopShellInput: nobody keys 붙음");
        javaCrash(10);
        sender.look();
        String sent = got.get(0).json().getString("log");
        for (String n : names) assertFalse(sent.toLowerCase(Locale.ROOT).contains(n.toLowerCase(Locale.ROOT)), sent);
        assertTrue(sent.contains("외부 화면: <가림> (1) · 지금 모드 2560x1440@60.0Hz"), sent);
    }

    /** 모니터를 뽑다 죽으면 다시 켰을 때 안드로이드가 그 이름을 주지 않는다 */
    @Test void 이미_뽑은_기기의_이름은_로그가_두른_값에서_안다() throws Exception {
        log = List.of("12-13 20:20:01.001  1  2 I PocketopMonitor: 모니터 ⟦FAKE U2799X⟧ (2)", "12-13 20:20:01.002  1  2 I PocketopAudio: 출력: ⟦블루투스 · 지어낸 이어폰 [8:지어낸 이어폰]⟧",
                "12-13 20:20:01.003  1  2 I DroidDeckWayland: [window] opened \"⟦Dolphin⟧\"", "12-13 20:20:01.004  1  2 I PocketopLayer: FAKE U2799X, 지어낸 이어폰, dolphin");
        javaCrash(10);
        sender.look();
        String sent = got.get(0).json().getString("log");
        assertTrue(sent.endsWith("PocketopLayer: <가림>, <가림>, dolphin"), sent);
    }

    @Test void 이름을_다_모으지_못했으면_로그를_빼고_보낸다() throws Exception {
        knowsNames = false;
        javaCrash(10);
        sender.look();
        assertEquals("", got.get(0).json().getString("log"));
        assertTrue(got.get(0).json().getString("stack").contains("Fake.java:10"));
    }

    // ================= 한 건이 한 건으로 =================
    @Test void Java_크래시_하나는_보고_한_건이다() throws Exception {
        long at = now;
        javaCrash(10);
        sender.look();
        sender.look();
        assertEquals(1, got.size());
        Got g = got.get(0);
        assertEquals("POST /v1/reports HTTP/1.1", g.line);
        assertEquals("application/json", g.headers.get("content-type"));
        assertEquals("gzip", g.headers.get("content-encoding"));
        assertEquals("pocketop", g.headers.get("user-agent"));
        JSONObject o = g.json();
        assertEquals(1, o.getInt("schema"));
        assertEquals("java", o.getString("kind"));
        assertEquals(java.time.Instant.ofEpochMilli(at).toString(), o.getString("time"));
        assertEquals("{\"0.3.0\",100,stable}", "{\"" + o.getJSONObject("app").getString("version") + "\"," + o.getJSONObject("app").getInt("code") + "," + o.getJSONObject("app").getString("channel") + "}");
        assertEquals("SM-X000", o.getJSONObject("device").getString("model"));
        assertFalse(o.getJSONObject("device").has("gpu"), "모르는 값은 칸을 뺀다");
        assertEquals("java.lang.IllegalStateException: <가림>\n\tat io.github.gjaku1031.pocketop.Fake.run(Fake.java:10)", o.getString("stack"));
        assertTrue(o.getString("log").contains("컴포지터 시작"));
        assertEquals("main", o.getString("process"));
        assertEquals(List.of(new SentCrash(ID, "java", at, now)), sender.mine().sent());
        assertEquals(0, sender.mine().waiting());
    }

    @Test void 네이티브_크래시_하나는_보고_한_건이다() throws Exception {
        exits.add(nativeCrash(now, "signal 11 (SIGSEGV), code 1 (SEGV_MAPERR), fault addr 0x0\n#00 pc 0000000000001234  libwaylandcomp.so (draw+12)\n"));
        now += 1000;
        sender.look();
        sender.look();
        assertEquals(1, got.size());
        JSONObject o = got.get(0).json();
        assertEquals("native", o.getString("kind"));
        assertEquals(":wayland", o.getString("process"));
        assertTrue(o.getString("stack").endsWith("#00 pc 0000000000001234  libwaylandcomp.so (draw+12)"), o.getString("stack"));
    }

    @Test void 네이티브의_기록이_늦게_붙으면_기다렸다_담고_끝내_없으면_로그로_만든다() throws Exception {
        long at = now;
        exits.add(nativeCrash(at, null));
        now += 1000;
        assertTrue(sender.look());
        assertEquals(0, got.size());
        exits.set(0, nativeCrash(at, "signal 11 (SIGSEGV)\n#00 pc 01  a.so\n"));
        assertFalse(sender.look());
        assertTrue(got.get(0).json().getString("stack").contains("a.so"));

        exits.add(nativeCrash(now, null));
        now += CrashSender.TRACE_WAIT + 1;
        assertFalse(sender.look());
        assertTrue(got.get(1).json().getString("stack").startsWith("native crash, status=0\nsignal 6 (SIGABRT)"));
    }

    @Test void 업데이트_앞에_죽은_것은_앞_판의_크래시다() throws Exception {
        exits.add(nativeCrash(now, "signal 11 (SIGSEGV)\n#00 pc 01  a.so\n"));
        installedAt = now += 1000;
        version = new Crash.App("0.4.0", 200);
        sender.look();
        assertEquals("0.3.0", got.get(0).json().getJSONObject("app").getString("version"));
    }

    // ================= 동의 =================
    @Test void 동의하지_않으면_하나도_보내지_않고_폰에도_남기지_않는다() throws Exception {
        agreed = false;
        javaCrash(10);
        exits.add(nativeCrash(now++, "signal 11 (SIGSEGV)\n"));
        sender.look();
        assertEquals(0, box.raw().size());
        agreed = true;   // 나중에 켜도 그 앞의 것은 가지 않는다
        now += 1000;
        sender.look();
        sender.look();
        assertEquals(0, got.size());
        javaCrash(11);
        sender.look();
        assertEquals(1, got.size());
    }

    @Test void 켠_뒤_앱이_보기_전에_남은_기록은_동의_앞의_것으로_본다() throws Exception {
        agreed = false;
        sender.look();
        javaCrash(10);
        agreed = true;
        sender.look();
        sender.look();
        assertEquals(0, got.size());
    }

    @Test void 못_보낸_보고는_동의를_끄면_지워지고_보낸_번호는_남는다() throws Exception {
        javaCrash(10);
        sender.look();
        answers.add("503");
        javaCrash(11);
        sender.look();
        assertEquals(1, sender.mine().waiting());
        agreed = false;
        sender.look();
        assertEquals(0, sender.mine().waiting());
        assertEquals(1, sender.mine().sent().size());
    }

    // ================= 횟수 =================
    @Test void 거듭_죽어도_같은_크래시는_하루에_한_번만_보낸다() throws Exception {
        for (int n = 0; n < 20; n++) { javaCrash(10); sender.look(); }
        assertEquals(1, got.size());
        now += DAY;
        javaCrash(10);
        sender.look();
        assertEquals(2, got.size());
    }

    @Test void 서로_다른_크래시도_하루의_상한이_있다() throws Exception {
        for (int n = 0; n < 20; n++) { javaCrash(n); sender.look(); }
        assertEquals(CrashSender.A_DAY, got.size());
    }

    @Test void 보기_전에_쌓이는_기록에도_상한이_있다() throws Exception {
        for (int n = 0; n < 50; n++) javaCrash(n);
        assertEquals(CrashBox.RAW, box.raw().size());
    }

    // ================= 켜자마자 거듭 죽을 때 =================
    private void lookAndDie() throws IOException {
        try { sender.look(); } catch (Died e) { /* 다음에 켤 때 이어서 본다 */ }
    }

    @Test void 보고를_만드는_사이에_거듭_죽어도_한_건은_간다() throws Exception {
        dies = true;
        for (int n = 0; n < 10; n++) { javaCrash(10); lookAndDie(); }
        assertEquals(1, got.size());
        assertEquals("", got.get(0).json().getString("log"), "얼른 얻는 것만");
        assertTrue(got.get(0).json().getString("stack").contains("Fake.java:10"));
    }

    @Test void 네이티브_크래시도_만드는_사이에_죽으면_이어서_만든다() throws Exception {
        exits.add(nativeCrash(now, "signal 11 (SIGSEGV)\n#00 pc 01  a.so\n"));
        now += 1000;
        dies = true;
        lookAndDie();
        dies = false;
        sender.look();
        sender.look();
        assertEquals(1, got.size());
        assertEquals("native", got.get(0).json().getString("kind"));
        assertTrue(got.get(0).json().getString("log").contains("컴포지터 시작"), "죽지 않으면 다 담는다");
    }

    @Test void 다루기만_하면_죽는_기록은_세_번에서_버리고_다음_것은_간다() throws Exception {
        javaCrash(10);
        diesAlways = true;
        for (int n = 0; n < CrashBox.TRIES; n++) lookAndDie();
        assertEquals(1, box.raw().size());
        diesAlways = false;
        javaCrash(11);
        sender.look();
        assertEquals(1, got.size());
        assertTrue(got.get(0).json().getString("stack").contains("Fake.java:11"));
        assertEquals(0, box.raw().size());
    }

    // ================= 안 될 때 =================
    @Test void 서버에_닿지_못하면_두었다가_나중에_보낸다() throws Exception {
        CrashSender away = new CrashSender(box, new ReportServer("http://127.0.0.1:1"), port);
        javaCrash(10);
        away.look();
        assertEquals(1, away.mine().waiting());
        sender.look();
        assertEquals(1, got.size());
        assertEquals(0, sender.mine().waiting());
    }

    @Test void 서버를_아직_열지_않아_이름이_없어도_조용히_넘어간다() throws Exception {
        CrashSender closed = new CrashSender(box, new ReportServer("https://report.invalid"), port);   // .invalid 는 어디에도 없는 이름이다 (RFC 2606)
        for (int day = 0; day < 40; day++) {
            javaCrash(day);
            for (int n = 0; n < 3; n++) assertFalse(closed.look());   // 던지지 않는다
            now += DAY;
        }
        int waiting = closed.mine().waiting();
        assertTrue(waiting > 0 && waiting <= 32, "30일이 지난 것은 버려 끝없이 쌓이지 않는다: " + waiting);
        assertEquals(0, closed.mine().sent().size());
        sender.look();   // 서버가 열렸다
        assertEquals(0, sender.mine().waiting());
        assertEquals(got.size(), sender.mine().sent().size());
        assertTrue(got.size() >= 28, "기다리던 것이 간다: " + got.size());
    }

    @Test void 받은_뒤_답을_듣지_못하면_세_번까지만_보낸다() throws Exception {
        for (int n = 0; n < 10; n++) answers.add("cut");
        javaCrash(10);
        for (int n = 0; n < 10; n++) sender.look();
        assertEquals(CrashBox.SENDS, got.size());
        assertEquals(0, sender.mine().waiting());
    }

    @Test void 서버가_받을_때는_이미_횟수가_적혀_있다() throws Exception {
        javaCrash(10);
        sender.look();
        assertEquals(List.of(1), triesWhenGot, "그 뒤 어디서 죽어도 다음에 켰을 때 센 채다");
    }

    @Test void 한_번_끊겨도_다음에_받으면_번호가_남는다() throws Exception {
        answers.add("cut");
        javaCrash(10);
        sender.look();
        assertEquals(1, sender.mine().waiting());
        sender.look();
        assertEquals(2, got.size());
        assertEquals(1, sender.mine().sent().size());
        assertEquals(0, sender.mine().waiting());
    }

    @Test void 닿지_못했거나_서버가_받지_않았다고_한_것은_세지_않는다() throws Exception {
        CrashSender away = new CrashSender(box, new ReportServer("http://127.0.0.1:1"), port);
        javaCrash(10);
        for (int n = 0; n < 10; n++) away.look();
        for (int n = 0; n < 10; n++) {
            answers.add("503");
            sender.look();
            now += 2 * HOUR;
        }
        sender.look();
        assertEquals(11, got.size());
        assertEquals(1, sender.mine().sent().size());
    }

    @Test void 앞단이_답을_듣지_못했다는_것은_센다() throws Exception {
        javaCrash(10);
        for (int n = 0; n < 10; n++) {
            answers.add("524");
            sender.look();
            now += 2 * HOUR;
        }
        assertEquals(CrashBox.SENDS, got.size());
    }

    @Test void 너무_잦다고_하면_말한_때까지_기다린다() throws Exception {
        answers.add("429 7200");
        javaCrash(10);
        sender.look();
        now += HOUR;
        sender.look();
        assertEquals(1, got.size(), "아직이다");
        now += HOUR;
        sender.look();
        assertEquals(2, got.size());
        assertEquals(1, sender.mine().sent().size());
    }

    @Test void 크다고_하면_줄여서_한_번만_더_보낸다() throws Exception {
        log = lines(300);
        answers.add("413");
        javaCrash(10);
        sender.look();
        assertEquals(2, got.size());
        int big = got.get(0).json().toString().length(), small = got.get(1).json().toString().getBytes(StandardCharsets.UTF_8).length;
        assertTrue(small <= CrashReport.SMALL_BYTES && small < big, small + " < " + big);
        assertTrue(got.get(1).json().getString("log").endsWith("줄 299"), "새 줄이 남는다");
        assertEquals(1, sender.mine().sent().size());

        answers.addAll(List.of("413", "413"));
        javaCrash(11);
        sender.look();
        sender.look();
        assertEquals(4, got.size(), "그래도 크다면 버린다");
        assertEquals(0, sender.mine().waiting());
    }

    @Test void 받지_않는_보고는_버린다() throws Exception {
        answers.add("400");
        javaCrash(10);
        sender.look();
        sender.look();
        assertEquals(1, got.size());
        assertEquals(0, sender.mine().waiting());
        assertEquals(0, sender.mine().sent().size());
    }

    private static List<String> lines(int count) {
        List<String> out = new ArrayList<>();
        for (int n = 0; n < count; n++) out.add("가나다라 ".repeat(100) + "줄 " + n);
        return out;
    }

    @Test void 보고는_서버가_받는_크기를_넘지_않는다() throws Exception {
        CrashReport r = CrashReport.of(new Crash(Crash.Kind.JAVA, T0, "", "x", version, "가나다라 ".repeat(120).concat("\n").repeat(3000)),
                new CrashReport.Facts("dev", Map.of(), lines(5000)), new Redactor(List.of()));
        assertTrue(r.bytes().length <= CrashReport.MAX_BYTES, r.bytes().length + "");
        assertFalse(r.text().isEmpty());
    }

    // ================= 지우기 =================
    @Test void 보고_번호로_지운다() throws Exception {
        javaCrash(10);
        sender.look();
        answers.add("500");
        assertFalse(sender.delete(ID));
        assertEquals(1, sender.mine().sent().size());
        assertTrue(sender.delete(ID));
        assertEquals("DELETE /v1/reports/" + ID + " HTTP/1.1", got.get(2).line);
        assertEquals(0, sender.mine().sent().size());
    }

    @Test void 서버에_이미_없으면_지운_것이다() throws Exception {
        javaCrash(10);
        sender.look();
        answers.add("404");
        assertTrue(sender.delete(ID));
        assertEquals(0, sender.mine().sent().size());
    }

    @Test void 서른_날이_지난_번호는_목록에서_빠진다() throws Exception {
        javaCrash(10);
        sender.look();
        now += 31 * DAY;
        assertEquals(0, sender.mine().sent().size());
    }

    // ================= 가리기 =================
    @Test void 표본_로그의_개인_값은_하나도_나가지_않는다() throws Exception {
        List<String> all;
        try (InputStream in = getClass().getResourceAsStream("/report/crash-sample.log")) { all = List.of(new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\n")); }
        log = all.stream().filter(LogPick::beforeCrash).toList();
        Throwable e = new IOException("fakebox 에 붙지 못함\nfakeuser@198.51.100.9 지어낸친글자", new OddName("지어낸친글자"));
        box.keep(new Crash(Crash.Kind.JAVA, now, "", "stream 지어낸서재PC", version, CrashText.of(e)), 1);
        exits.add(nativeCrash(now++, "Abort message: " + "fakeuser@fakebox.example.com 192.0.2.17\n#00 pc 01  a.so\n"));
        sender.look();
        assertEquals(2, got.size());
        for (Got g : got) {
            String sent = g.json().toString();
            for (String secret : new String[]{"192.0.2.17", "198.51.100.9", "2001:db8", "example.com", "fakebox", "fakeuser", "지어낸서재PC", "github_pat", "fakebearer", "FakeHomeWifi",
                    "048213", "지어낸붙여넣기", "지어낸친글자", "KEYCODE", "fakecommand", "fakepass", "지어낸알림제목", "지어낸이어폰", "지어낸문서", "지어낸에어팟", "지어낸거실TV"})
                assertFalse(sent.contains(secret), secret + " 이 남음: " + sent);
            assertTrue(sent.contains("모니터 연결됨 119.88Hz") && sent.contains("컴포지터가 끊김"), "진단할 줄은 남는다");
            assertTrue(sent.contains("마이크 켬: 장치 7:<가림>(요청)") && sent.contains("모니터 화면 만듦: <가림> (2)"), sent);
            assertFalse(sent.contains("1199 frames"));
        }
    }

    @Test void 이어폰의_이름은_로그를_적는_코드의_글_그대로도_가려진다() throws Exception {
        io.github.gjaku1031.pocketop.media.MicChoice.Dev buds = new io.github.gjaku1031.pocketop.media.MicChoice.Dev(3, 7, "지어낸에어팟");
        log = List.of("12-13 20:20:01.001  1  2 I PocketopMic : 마이크 켬: 장치 " + io.github.gjaku1031.pocketop.media.MicChoice.routed(buds, null),
                "12-13 20:20:01.001  1  2 I PocketopMic : 마이크 켬: 장치 " + io.github.gjaku1031.pocketop.media.MicChoice.routed(null, buds));
        javaCrash(10);
        sender.look();
        assertFalse(got.get(0).json().toString().contains("지어낸에어팟"));
    }

    /** 이름으로 예외인 줄 모르는 예외 */
    private static final class OddName extends RuntimeException { OddName(String m) { super(m); } }

    @Test void 장부가_깨졌으면_지난_크래시를_보내지_않는다() throws Exception {
        java.nio.file.Files.writeString(tmp.resolve("crash/state.json"), "{");
        javaCrash(10);
        sender.look();
        assertEquals(0, got.size());
        assertNull(box.state().version == null ? "판을 적지 않음" : null);
    }
}
