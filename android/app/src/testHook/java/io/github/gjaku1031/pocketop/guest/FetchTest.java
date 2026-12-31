package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.FailureText;
import io.github.gjaku1031.pocketop.text.Texts;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** 고정값 파일 받기 (#230): 이어받기, 끊김, sha256 이 다른 파일을 쓰지 않는지. 서버는 이 JVM 안의 localhost */
class FetchTest {
    @TempDir Path tmp;
    /** 시험용 HTTP 서버: 안드로이드 단위 테스트의 클래스 경로에는 JDK 의 com.sun.net.httpserver 가 없어 소켓으로 직접 답한다 */
    private ServerSocket server;
    private final byte[] data = new byte[300_000];
    /** 서버가 받은 Range 헤더 (없으면 "") */
    private final List<String> ranges = new ArrayList<>();
    /** 요청마다: 이 바이트만 보내고 연결을 끊는다 (0 = 다 보냄) */
    private final List<Integer> cutAfter = new ArrayList<>();
    private boolean honorRange = true;
    /** 요청마다의 경로. /gone 은 404, /other 는 크기만 같은 다른 내용, 나머지는 data */
    private final List<String> paths = new ArrayList<>();
    /** 참이면 모든 요청에 503 */
    private volatile boolean unavailable;

    @BeforeEach void start() throws IOException {
        new Random(230).nextBytes(data);
        server = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        Thread t = new Thread(() -> {
            while (!server.isClosed()) {
                try (Socket s = server.accept()) {
                    answer(s);
                } catch (IOException ignored) { }
            }
        }, "fetch-test-server");
        t.setDaemon(true);
        t.start();
    }

    private void answer(Socket s) throws IOException {
        BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.ISO_8859_1));
        String range = null, path = in.readLine().split(" ")[1];
        for (String line; (line = in.readLine()) != null && !line.isEmpty(); ) {
            if (line.toLowerCase(java.util.Locale.ROOT).startsWith("range:")) range = line.substring(6).trim();
        }
        int n;
        synchronized (ranges) { n = ranges.size(); ranges.add(range == null ? "" : range); paths.add(path); }
        String[] ask = range != null && honorRange ? range.substring("bytes=".length()).split("-") : new String[]{"0"};
        int from = Integer.parseInt(ask[0]), end = ask.length > 1 ? Math.min(Integer.parseInt(ask[1]) + 1, data.length) : data.length;
        int cut = n < cutAfter.size() ? cutAfter.get(n) : 0;
        OutputStream out = s.getOutputStream();
        if (unavailable) {
            out.write("HTTP/1.1 503 Service Unavailable\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1));
            out.flush();
            return;
        }
        if (path.equals("/gone")) {
            out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1));
            out.flush();
            return;
        }
        byte[] body = path.equals("/other") ? new byte[data.length] : data;
        out.write(((from > 0 || end < data.length ? "HTTP/1.1 206 Partial Content" : "HTTP/1.1 200 OK") + "\r\nContent-Length: " + (end - from)
                + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
        // cut 이 있으면 약속한 길이보다 덜 보내고 끊는다
        out.write(body, from, cut > 0 ? Math.min(cut, end - from) : end - from);
        out.flush();
    }

    @AfterEach void stop() throws IOException { server.close(); }

    private String url(String path) { return "http://127.0.0.1:" + server.getLocalPort() + path; }

    private GuestManifest.Pin pin(byte[] content) throws Exception {
        StringBuilder sb = new StringBuilder();
        for (byte b : MessageDigest.getInstance("SHA-256").digest(content)) sb.append(String.format("%02x", b));
        return new GuestManifest.Pin("시험", url("/file"), sb.toString(), content.length);
    }

    /** 같은 내용을 이 경로들에서 차례로 */
    private GuestManifest.Pin pinAt(String... places) throws Exception {
        return new GuestManifest.Pin("시험", java.util.Arrays.stream(places).map(this::url).toList(), pin(data).sha256, data.length);
    }

    private File dest() { return tmp.resolve("dl/file.bin").toFile(); }
    private File part() { return new File(dest().getPath() + ".part"); }

    @Test void 받아서_확인한_뒤에만_제_이름이_된다() throws Exception {
        long[] last = new long[2];
        Fetch.download(pin(data), dest(), (done, total) -> { last[0] = done; last[1] = total; }, null, 0);
        assertArrayEquals(data, Files.readAllBytes(dest().toPath()));
        assertFalse(part().exists());
        assertEquals(data.length, last[0]);
        assertEquals(data.length, last[1]);
    }

    @Test void 끊기면_받은_데서_이어받는다() throws Exception {
        cutAfter.add(100_000);
        Fetch.download(pin(data), dest(), null, null, 0);
        assertArrayEquals(data, Files.readAllBytes(dest().toPath()));
        assertEquals(2, ranges.size());
        assertEquals("", ranges.get(0));
        assertTrue(ranges.get(1).startsWith("bytes="), "두 번째 요청은 이어받기");
        assertFalse(ranges.get(1).equals("bytes=0-"));
    }

    @Test void 앱이_죽었다_켜져도_part_뒤에_이어받는다() throws Exception {
        Files.createDirectories(part().toPath().getParent());
        Files.write(part().toPath(), java.util.Arrays.copyOf(data, 123_456));
        Fetch.download(pin(data), dest(), null, null, 0);
        assertArrayEquals(data, Files.readAllBytes(dest().toPath()));
        assertEquals("bytes=123456-", ranges.get(0));
    }

    @Test void 서버가_Range_를_무시하면_처음부터_다시_받는다() throws Exception {
        honorRange = false;
        Files.createDirectories(part().toPath().getParent());
        Files.write(part().toPath(), java.util.Arrays.copyOf(data, 50_000));
        Fetch.download(pin(data), dest(), null, null, 0);
        assertArrayEquals(data, Files.readAllBytes(dest().toPath()), "앞 5만 바이트가 두 번 들어가지 않는다");
    }

    @Test void sha256_이_다르면_버리고_실패한다() throws Exception {
        byte[] other = data.clone();
        other[1000] ^= 1;
        GuestManifest.Pin wrong = pin(other);
        assertThrows(Fetch.Mismatch.class, () -> Fetch.download(wrong, dest(), null, null, 0));
        assertFalse(dest().exists());
        assertFalse(part().exists(), "틀린 파일 뒤에 이어받지 않게 지운다");
    }

    @Test void 고정값보다_큰_파일은_받다가_그만둔다() throws Exception {
        GuestManifest.Pin small = pin(java.util.Arrays.copyOf(data, 1000));
        assertThrows(IOException.class, () -> Fetch.download(small, dest(), null, null, 0));
        assertFalse(dest().exists());
        assertTrue(ranges.size() <= Fetch.RETRIES + 1);
    }

    @Test void 서버가_계속_실패하면_정해진_횟수_뒤에_그만둔다() throws Exception {
        unavailable = true;
        GuestManifest.Pin p = pin(data);
        assertThrows(IOException.class, () -> Fetch.download(p, dest(), null, null, 0));
        assertFalse(dest().exists());
        assertEquals(Fetch.RETRIES + 1, ranges.size(), "처음 한 번 + 다시 시도");
    }

    @Test void 파일이_없는_주소는_되풀이하지_않고_다음_주소에서_받는다() throws Exception {
        Fetch.download(pinAt("/gone", "/file"), dest(), null, null, 0);
        assertArrayEquals(data, Files.readAllBytes(dest().toPath()));
        assertEquals(List.of("/gone", "/file"), paths);
    }

    @Test void 내용이_다른_주소도_버리고_다음_주소에서_받는다() throws Exception {
        Fetch.download(pinAt("/other", "/file"), dest(), null, null, 0);
        assertArrayEquals(data, Files.readAllBytes(dest().toPath()));
        assertEquals(List.of("/other", "/file"), paths);
    }

    @Test void 어디에도_없으면_파일이_없다고_말한다() throws Exception {
        GuestManifest.Pin p = pinAt("/gone", "/gone");
        IOException e = assertThrows(IOException.class, () -> Fetch.download(p, dest(), null, null, 0));
        assertEquals(2, paths.size(), "주소마다 한 번");
        String why = Texts.get(R.string.fetch_gone, "127.0.0.1", 404);
        assertTrue(FailureText.text(e).contains(why), FailureText.text(e));
    }

    @Test void 멈추면_다음_주소로_가지_않는다() throws Exception {
        boolean[] stop = {false};
        GuestManifest.Pin p = pinAt("/file", "/file");
        assertThrows(Fetch.Cancelled.class, () -> Fetch.download(p, dest(), (done, total) -> stop[0] = true, () -> stop[0], 0));
        assertEquals(1, paths.size());
    }

    @Test void 앞부분만_받는_것은_그만큼만_달라고_한다() throws Exception {
        byte[] head = java.util.Arrays.copyOf(data, 100_000);
        GuestManifest.Pin p = GuestManifest.Pin.head("시험", List.of(url("/file")), pin(head).sha256, head.length);
        cutAfter.add(40_000);
        Fetch.download(p, dest(), null, null, 0);
        assertArrayEquals(head, Files.readAllBytes(dest().toPath()));
        assertEquals("bytes=0-99999", ranges.get(0));
        assertTrue(ranges.get(1).endsWith("-99999"), ranges.get(1));
    }

    @Test void 앞부분만_달라고_했는데_통째로_주면_앞부분만_쓴다() throws Exception {
        honorRange = false;
        byte[] head = java.util.Arrays.copyOf(data, 100_000);
        Fetch.download(GuestManifest.Pin.head("시험", List.of(url("/file")), pin(head).sha256, head.length), dest(), null, null, 0);
        assertArrayEquals(head, Files.readAllBytes(dest().toPath()));
        assertEquals(1, ranges.size());
    }

    @Test void 멈추면_Cancelled_이고_받은_것은_남아_이어받을_수_있다() throws Exception {
        boolean[] stop = {false};
        GuestManifest.Pin p = pin(data);
        assertThrows(Fetch.Cancelled.class, () -> Fetch.download(p, dest(), (done, total) -> stop[0] = true, () -> stop[0], 0));
        assertFalse(dest().exists());
        stop[0] = false;
        Fetch.download(p, dest(), null, null, 0);
        assertArrayEquals(data, Files.readAllBytes(dest().toPath()));
    }

    @Test void 이미_확인해_둔_파일은_다시_받지_않는다() throws Exception {
        Fetch.download(pin(data), dest(), null, null, 0);
        int requests = ranges.size();
        Fetch.download(pin(data), dest(), null, null, 0);
        assertEquals(requests, ranges.size());
    }

    @Test void 받은_파일_이름에_sha256_이_들어가고_다른_판의_찌꺼기는_치운다() throws IOException {
        GuestManifest.Pin now = new GuestManifest.Pin("ubuntu-base-26.04.1", "https://example.invalid/a", "5a1906794ced63a71a8119c3f211ef5f0bbe0a243001b4bbd41fdf80c5b219fd", 10);
        GuestManifest.Pin next = new GuestManifest.Pin("ubuntu-base-26.04.1", "https://example.invalid/a", "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef", 10);
        File dir = tmp.toFile();
        File mine = Fetch.file(dir, now, ".tar.gz");
        assertEquals("ubuntu-base-26.04.1-5a1906794ced63a7.tar.gz", mine.getName());
        assertFalse(mine.equals(Fetch.file(dir, next, ".tar.gz")), "같은 이름·크기라도 sha256 이 다르면 다른 파일");

        Files.write(mine.toPath(), new byte[1]);
        Files.write(new File(dir, mine.getName() + ".part").toPath(), new byte[1]);
        Files.write(new File(dir, "base.tar.gz.part").toPath(), new byte[1]);   // 이름에 sha256 이 없던 때의 것
        Files.write(Fetch.file(dir, next, ".tar.gz.part").toPath(), new byte[1]);
        List<String> gone = Fetch.prune(dir, now);
        assertEquals(2, gone.size(), gone.toString());
        assertTrue(mine.isFile());
        assertTrue(new File(dir, mine.getName() + ".part").isFile());
    }
}
