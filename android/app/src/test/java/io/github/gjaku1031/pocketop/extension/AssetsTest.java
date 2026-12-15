package io.github.gjaku1031.pocketop.extension;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.guest.Fetch;
import io.github.gjaku1031.pocketop.guest.GuestManifest;
import io.github.gjaku1031.pocketop.notice.Notices;
import io.github.gjaku1031.pocketop.notice.TestNotices;
import io.github.gjaku1031.pocketop.notice.UnlockSkip;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/** 확장이 묶음 밖에서 받는 파일 (규격 3.10, #158): 허용한 뒤에 받고, 안 되면 아무것도 남지 않는다. 받는 길은 진짜 {@link Fetch} 다 */
@Timeout(60)
class AssetsTest {
    @TempDir Path dir;
    private FakeExtensionPort port;
    private final Notices notices = TestNotices.make();
    private Extensions extensions;

    /** 경로 → 서버가 주는 것 */
    private final Map<String, byte[]> web = new ConcurrentHashMap<>();
    /** 한 번 이을 때 보내고 끊는 양 */
    private volatile int cut = Integer.MAX_VALUE;
    /** 여기부터는 이어도 보내지 않는다 */
    private volatile int wall = Integer.MAX_VALUE;
    private ServerSocket server;

    private final byte[] big = bytes(1, 300_000), small = bytes(2, 10);

    private static byte[] bytes(int seed, int size) {
        byte[] b = new byte[size];
        new Random(seed).nextBytes(b);
        return b;
    }

    @BeforeEach void make() throws IOException {
        port = new FakeExtensionPort(dir.toFile());
        extensions = new Extensions(port, notices);
        server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        // manifest 의 주소는 https 뿐이라 시험에서만 이 서버로 돌린다
        port.source = (pin, to, stop) -> Fetch.download(new GuestManifest.Pin(pin.name, pin.url.replace("https://example.com", "http://127.0.0.1:" + server.getLocalPort()), pin.sha256, pin.size), to, null, stop, 0);
        Thread t = new Thread(() -> {
            while (!server.isClosed()) try (Socket s = server.accept()) { answer(s); } catch (IOException ignored) { }   // 닫혔거나 받는 쪽이 먼저 끊었다
        });
        t.setDaemon(true);
        t.start();
        web.put("/big", big);
        web.put("/small", small);
    }

    @AfterEach void stop() throws IOException { server.close(); }

    private void answer(Socket s) throws IOException {
        BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.US_ASCII));
        String path = in.readLine().split(" ")[1];
        int from = 0;
        for (String line; !(line = in.readLine()).isEmpty(); )
            if (line.toLowerCase().startsWith("range: bytes=")) from = Integer.parseInt(line.substring(13).replace("-", "").trim());
        byte[] data = web.get(path);
        ByteArrayOutputStream head = new ByteArrayOutputStream();
        String status = data == null ? "404 Not Found" : from > 0 ? "206 Partial Content\r\nContent-Range: bytes " + from + "-" + (data.length - 1) + "/" + data.length : "200 OK";
        head.writeBytes(("HTTP/1.1 " + status + "\r\nConnection: close\r\nContent-Length: " + (data == null ? 0 : data.length - from) + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        s.getOutputStream().write(head.toByteArray());
        if (data != null) s.getOutputStream().write(data, from, Math.max(0, Math.min(Math.min(cut, wall - from), data.length - from)));
    }

    private Map<String, Object> manifest(String ubuntu) {
        Map<String, Object> m = FakeExtensionPort.manifest("look", "1.0.0");
        m.put("needs", Examples.object("ubuntu", ubuntu));
        m.put("assets", Examples.array(asset("x", "/big", big), asset("x.part", "/small", small)));
        return m;
    }

    private static Object asset(String name, String path, byte[] data) {
        return Examples.object("name", name, "url", "https://example.com" + path, "sha256", Bundle.sha256(data), "size", (long) data.length);
    }

    /** 엔진에 닿을 때 받아 둔 것을 베껴 둔다: 일이 끝나면 지워진다 */
    private File seen() { return dir.resolve("seen").toFile(); }

    private CompletableFuture<Extensions.Result> start(Map<String, Object> m) throws Exception {
        port.phone.ubuntu = ((Map<?, ?>) m.get("needs")).get("ubuntu").equals("none") ? Fit.Ubuntu.NONE : Fit.Ubuntu.BASE;
        port.engine.put("install", "cp -r '" + port.work() + "/assets-look' '" + seen() + "'; echo '{\"ok\": true, \"result\": {\"id\": \"look\"}}'");
        CompletableFuture<Extensions.Result> f = CompletableFuture.supplyAsync(() -> extensions.install(FakeExtensionPort.offer(m, Origin.FILE), Set.of(), (id, from) -> null));
        while (notices.waiting().isEmpty() && !f.isDone()) Thread.sleep(2);
        return f;
    }

    private Extensions.Result install(Map<String, Object> m) throws Exception {
        CompletableFuture<Extensions.Result> f = start(m);
        assertFalse(f.isDone(), () -> "묻지 않고 끝남: " + f.join());
        allow();
        return f.get(30, TimeUnit.SECONDS);
    }

    /** 우분투가 새로 깔렸다. 묻고 있는 일을 준다 */
    private CompletableFuture<Extensions.Result> again() throws Exception {
        port.freshUbuntu(false);
        port.phone.ubuntu = Fit.Ubuntu.BASE;
        extensions = new Extensions(port, notices);
        CompletableFuture<Extensions.Result> f = CompletableFuture.supplyAsync(extensions::again);
        while (notices.waiting().isEmpty() && !f.isDone()) Thread.sleep(2);
        assertFalse(f.isDone(), () -> "묻지 않고 끝남: " + f.join());
        return f;
    }

    private void allow() throws InterruptedException {
        UnlockSkip skip = new UnlockSkip(true);
        skip.set(true);
        assertEquals(Notices.Allow.DONE, notices.allow(TestNotices.first(notices).id(), TestNotices.locked(skip)));
    }

    private void nothingLeft() {
        assertFalse(port.commands().contains("install"), "엔진에 닿았다");
        assertFalse(port.work().exists(), "받던 것이 남음");
        assertEquals(Map.of(), new PhoneRecords(port.phone()).read());
        String[] kept = new File(port.phone(), "bundles").list();
        assertTrue(kept == null || kept.length == 0, "폰에 사본이 남음");
        assertFalse(extensions.busy());
    }

    @Test void 크기를_보이고_허용한_뒤에_받아_엔진에_준다() throws Exception {
        CompletableFuture<Extensions.Result> f = start(manifest("base"));
        String list = TestNotices.first(notices).request().list().groups().toString();
        assertTrue(list.contains("받을 파일"), list);
        assertTrue(list.contains("https://example.com/big"), list);
        assertEquals(List.of("check"), port.events, "허용하기 전에는 받지 않는다");
        cut = 100_000;   // 끊기면 이어받는다
        allow();
        Extensions.Result r = f.get(30, TimeUnit.SECONDS);
        assertTrue(r.done(), r.title());
        List<String> args = port.calls.get(1);
        assertEquals(new File(port.work(), "assets-look").getPath(), args.get(args.indexOf("--assets") + 1));
        assertEquals(List.of("check", "get x", "get x.part"), port.events.subList(0, 3), "프로그램을 내리기 전에 다 받는다");
        assertArrayEquals(new String[] {"x", "x.part"}, java.util.Arrays.stream(seen().list()).sorted().toArray());
        assertArrayEquals(big, Files.readAllBytes(seen().toPath().resolve("x")));
        assertArrayEquals(small, Files.readAllBytes(seen().toPath().resolve("x.part")));
        assertFalse(port.work().exists());
    }

    @Test void 해시가_다르면_남는_것_없이_실패한다() throws Exception {
        byte[] other = small.clone();
        other[3] ^= 1;
        web.put("/small", other);
        assertFalse(install(manifest("base")).done());
        nothingLeft();
    }

    @Test void 적힌_것보다_크면_실패한다() throws Exception {
        web.put("/small", bytes(2, 5_000_000));
        assertFalse(install(manifest("base")).done());
        nothingLeft();
    }

    @Test void 중간에_끊겨_다시_이어지지_않으면_남는_것_없이_실패한다() throws Exception {
        wall = 200_000;
        assertFalse(install(manifest("base")).done());
        nothingLeft();
        web.remove("/big");
        assertFalse(install(manifest("none")).done());
        nothingLeft();
    }

    @Test void 받는_동안_그만둔다() throws Exception {
        Assets.Source real = port.source;
        port.source = (pin, to, stop) -> { assertTrue(extensions.cancel()); real.download(pin, to, stop); };
        Extensions.Result r = install(manifest("base"));
        assertEquals("확장을 설치하지 못했어요: 그만뒀어요", r.title());
        nothingLeft();
    }

    @Test void 자리가_모자라면_묻지_않는다() throws Exception {
        port.free = 2L * (big.length + small.length) - 1;
        CompletableFuture<Extensions.Result> f = start(manifest("base"));
        assertFalse(f.get(5, TimeUnit.SECONDS).done());
        assertTrue(f.join().title().contains("MB"), f.join().title());
        nothingLeft();
    }

    @Test void 그림으로_쓰는_자산이_그림이_아니면_깔지_않는다() throws Exception {
        Map<String, Object> m = manifest("none");
        m.put("settings", Examples.array(Examples.object("id", "picture", "type", "image", "label", Examples.object("en", "Picture"), "pocketop", "wallpaper",
                "choices", Examples.array(Examples.object("image", "assets/pic.png")))));
        m.put("assets", Examples.array(asset("pic.png", "/big", big)));
        Extensions.Result r = install(m);
        assertTrue(r.title().contains("확장에 오류가 있어요"), r.title());
        nothingLeft();
    }

    @Test void 우분투가_없으면_폰의_묶음_곁에_둔다() throws Exception {
        Extensions.Result r = install(manifest("none"));
        assertTrue(r.done(), r.title());
        Records.Entry e = new PhoneRecords(port.phone()).alone(Map.of()).get("look");
        Path assets = e.folder(port.guestRoot()).toPath().resolve("assets");
        assertArrayEquals(big, Files.readAllBytes(assets.resolve("x")));
        assertArrayEquals(small, Files.readAllBytes(assets.resolve("x.part")));
        assertEquals(e.digest(), Bundle.kept(e.folder(port.guestRoot())).digest(), "자산은 묶음의 해시에 들지 않는다");
        assertFalse(port.work().exists());

        // 새 판에 같은 자산이 있으면 둔 것을 쓴다. 둔 것이 상했으면 다시 받는다
        port.events.clear();
        Files.write(assets.resolve("x.part"), bytes(9, small.length));
        Map<String, Object> next = manifest("none");
        next.put("version", "1.1.0");
        r = install(next);
        assertTrue(r.done(), r.title());
        assertEquals(List.of("get x.part"), port.events.stream().filter(s -> s.startsWith("get")).toList());
        e = new PhoneRecords(port.phone()).alone(Map.of()).get("look");
        assertEquals("1.1.0", e.version());
        assertArrayEquals(small, Files.readAllBytes(e.folder(port.guestRoot()).toPath().resolve("assets/x.part")));
        assertFalse(Files.exists(assets), "앞 판의 자산이 남음");
    }

    @Test void 다시_깔_때_자산을_받지_못한_확장은_까닭을_알리고_나머지는_깐다() throws Exception {
        assertTrue(install(manifest("none")).done());
        Map<String, Object> other = FakeExtensionPort.manifest("other", "1.0.0");
        other.put("needs", Examples.object("ubuntu", "none"));
        assertTrue(install(other).done());
        Records.Entry e = new PhoneRecords(port.phone()).alone(Map.of()).get("look");
        io.github.gjaku1031.pocketop.guest.Trees.removeTree(new File(e.folder(port.guestRoot()), "assets"));
        web.clear();
        CompletableFuture<Extensions.Result> f = again();
        port.installed(other, "file");
        allow();
        Extensions.Result r = f.get(30, TimeUnit.SECONDS);
        assertFalse(r.done());
        assertEquals(1, r.lines().size(), r.toString());
        assertTrue(r.lines().get(0).startsWith("look: "), r.toString());
        assertEquals(Map.of("look", "1.0.0"), extensions.broken());
        assertEquals(1, port.commands().stream().filter("install"::equals).count(), "나머지는 깐다");
        assertFalse(port.work().exists());
    }

    @Test void 우분투에_놓이면_폰에_둔_자산은_지운다() throws Exception {
        assertTrue(install(manifest("none")).done());
        String digest = new PhoneRecords(port.phone()).read().get("look").digest();
        port.events.clear();
        // 우분투가 생겨 그리로 옮긴다: 다시 받지 않는다
        CompletableFuture<Extensions.Result> f = again();
        port.record(manifest("none"), "file", "installed");   // 엔진은 기록만 적는다: 폰의 사본은 앱의 것이다
        allow();
        f.get(30, TimeUnit.SECONDS);
        assertTrue(port.commands().contains("install"));
        assertFalse(port.events.contains("get x"), port.events.toString());
        assertArrayEquals(big, Files.readAllBytes(seen().toPath().resolve("x")));
        assertTrue(new PhoneRecords(port.phone()).bundle(digest).isDirectory());
        assertFalse(new PhoneRecords(port.phone()).assets(digest).exists());
    }
}
