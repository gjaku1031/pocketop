package io.github.gjaku1031.pocketop.backup;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** 가져오기의 두 번째 읽기: 이 기계의 GNU tar 로 풀어 새 홈의 모양을 본다 */
class HomeSenderTest {
    private static final String LONG = "깊은 폴더/".repeat(12) + "긴이름".repeat(25) + ".txt";
    @TempDir Path dir;
    private Path home;

    /** 이 기계의 tar. dieAfter 도막째에 끊긴다 */
    private final class Local implements HomeSender.Target {
        long saved;
        int pieces, dieAfter = Integer.MAX_VALUE;
        Process now;

        @Override public OutputStream open() throws IOException {
            if (++pieces > dieAfter) throw new IOException("끊김");
            now = new ProcessBuilder("tar", "-x", "-p", "-f", "-", "-C", home.toString()).redirectErrorStream(true).redirectOutput(dir.resolve("log").toFile()).start();
            return new FilterOutputStream(now.getOutputStream()) {
                @Override public void write(byte[] b, int off, int len) throws IOException { out.write(b, off, len); }
            };
        }

        @Override public void saved(long items) throws IOException {
            now.getOutputStream().close();
            try { assertEquals(0, now.waitFor(), () -> log()); } catch (InterruptedException e) { throw new IOException(e); }
            saved = items;
        }

        @Override public void stop() { if (now != null) now.destroyForcibly(); }
    }

    private String log() {
        try { return Files.readString(dir.resolve("log")); } catch (IOException e) { return e.toString(); }
    }

    private MadeBackup made() throws IOException {
        return new MadeBackup().dir("/home").dir("/home/ubuntu", 0700).file("/usr/bin/bash", "x")
                .file("/home/ubuntu/" + LONG, "긴 이름의 글")
                .dir("/home/ubuntu/go", 0755).dir("/home/ubuntu/go/ro", 0555).file("/home/ubuntu/go/ro/a", 0444, "a").file("/home/ubuntu/go/ro/b", 0444, "b")
                .file("/home/ubuntu/suid", 04755, "x").file("/home/ubuntu/one", "하나").hardLink("/home/ubuntu/two", "/home/ubuntu/one")
                .hardLink("/home/ubuntu/lost", "/usr/bin/bash")
                .link("/home/ubuntu/vim", "/data/user/0/" + MadeBackup.APP + "/files/linuxfs/usr/bin/vim").link("/home/ubuntu/abs", "/usr/bin/vim").link("/home/ubuntu/rel", "go/ro/a")
                .file("/home/ubuntu/.cache/c", "x").file("/home/ubuntu/.config/pocketop/desktop-env", "x")
                .entry("linuxfs/home/ubuntu/\u00ff\u00fe", '0', 0644, null, "깨진 이름".getBytes(StandardCharsets.UTF_8))
                .file("/etc/my.conf", "내 것").file("/opt/tool/run", 0755, "x");
    }

    private void send(MadeBackup b, Local to, long pieceMs) throws IOException {
        long[] now = {0};
        new HomeSender(b.read(), to, () -> now[0] += pieceMs).send(b.open(), to.saved, (n, c) -> { });
    }

    private void check() throws Exception {
        assertEquals("긴 이름의 글", Files.readString(home.resolve(LONG)));
        assertEquals("b", Files.readString(home.resolve("go/ro/b")));
        assertEquals(0555, (Integer) Files.getAttribute(home.resolve("go/ro"), "unix:mode") & 07777, "쓸 수 없는 폴더의 권한이 끝에 돌아온다");
        assertEquals(1_700_000_000_000L, Files.getLastModifiedTime(home.resolve("go/ro")).toMillis());
        assertEquals(0700, (Integer) Files.getAttribute(home, "unix:mode") & 07777);
        assertEquals(0755, (Integer) Files.getAttribute(home.resolve("suid"), "unix:mode") & 07777);
        assertEquals(Files.getAttribute(home.resolve("one"), "unix:ino"), Files.getAttribute(home.resolve("two"), "unix:ino"));
        assertFalse(Files.exists(home.resolve("lost")) || Files.exists(home.resolve(".cache")) || Files.exists(home.resolve(".config/pocketop/desktop-env")));
        assertEquals("/usr/bin/vim", Files.readSymbolicLink(home.resolve("vim")).toString(), "앞 앱의 폴더를 떼었다");
        assertEquals("/usr/bin/vim", Files.readSymbolicLink(home.resolve("abs")).toString());
        assertEquals("go/ro/a", Files.readSymbolicLink(home.resolve("rel")).toString());
        assertEquals("내 것", Files.readString(home.resolve("from-old-ubuntu/etc/my.conf")));
        assertTrue(Files.isExecutable(home.resolve("from-old-ubuntu/opt/tool/run")));
        ByteArrayOutputStream names = new ByteArrayOutputStream();
        new ProcessBuilder("ls", "-A", home.toString()).start().getInputStream().transferTo(names);
        assertTrue(TarItems.text(names.toByteArray()).contains("\u00ff\u00fe\n"), "UTF-8 이 아닌 이름의 바이트");
        new ProcessBuilder("chmod", "-R", "u+w", home.toString()).start().waitFor();   // 시험 폴더를 치울 수 있게
    }

    @Test void 홈의_모양대로_풀린다() throws Exception {
        home = Files.createDirectory(dir.resolve("home"));
        Local to = new Local();
        send(made(), to, 0);
        assertEquals(2, to.pieces, "내용 한 도막과 폴더의 권한");
        assertEquals(made().read().items, to.saved, "살피며 센 수와 같다. 못 거는 하드 링크도 차례에는 센다");
        check();
    }

    @Test void 도막마다_끊어도_어디서_끊겨도_이어서_끝난다() throws Exception {
        for (int die = 1; die < 17; die += 3) {
            home = Files.createDirectory(dir.resolve("home" + die));
            Local to = new Local();
            to.dieAfter = die;
            assertThrows(IOException.class, () -> send(made(), to, HomeSender.PIECE_MS));
            assertEquals(die, to.saved);
            Files.writeString(home.resolve("one"), "반쯤 쓴 것");   // 끊긴 도막이 남긴 것
            to.dieAfter = Integer.MAX_VALUE;
            send(made(), to, HomeSender.PIECE_MS);
            if (die > 9) continue;   // one 을 이미 보냈으면 위의 글이 남는다: 디스크에 닿은 것은 다시 보내지 않는다
            assertEquals("하나", Files.readString(home.resolve("one")));
            check();
        }
    }

    @Test void 보내다_안_되면_받던_것을_끝낸다() {
        List<String> calls = new ArrayList<>();
        assertThrows(IOException.class, () -> new HomeSender(made().read(), new HomeSender.Target() {
            @Override public OutputStream open() {
                return new OutputStream() {
                    @Override public void write(int b) throws IOException { throw new IOException("자리가 없음"); }
                };
            }
            @Override public void saved(long items) { calls.add("saved"); }
            @Override public void stop() { calls.add("stop"); }
        }, () -> 0).send(made().open(), 0, (n, c) -> { }));
        assertEquals(List.of("stop"), calls);
    }

    @Test void 백업의_바이트가_그대로다() throws Exception {
        home = Files.createDirectory(dir.resolve("home"));
        byte[] data = new byte[300_000];
        new java.util.Random(1).nextBytes(data);
        MadeBackup b = new MadeBackup().dir("/home/ubuntu").entry("linuxfs/home/ubuntu/bin", '0', 0600, null, data);
        send(b, new Local(), 0);
        assertArrayEquals(data, Files.readAllBytes(home.resolve("bin")));
        assertEquals("rw-------", java.nio.file.attribute.PosixFilePermissions.toString(Files.getPosixFilePermissions(home.resolve("bin"), LinkOption.NOFOLLOW_LINKS)));
    }
}
