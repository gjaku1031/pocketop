package io.github.gjaku1031.pocketop.backup;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.text.TestTexts;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/** 백업 tar 의 앱 파일 칸 쓰기: 정규 파일·폴더만 담고, 링크·파이프·소켓 같은 것은 열지 않고 건너뛰며 센다 (#231). 우분투 칸은 GuestTarTest */
class BackupWriterTest {
    @TempDir Path dir;

    /** JVM(리눅스)의 lstat. 운영은 android.system.Os.lstat */
    static final Backup.Lstat JVM = p -> new Backup.Stat(
            (Integer) Files.getAttribute(Paths.get(p), "unix:mode", LinkOption.NOFOLLOW_LINKS),
            Files.getLastModifiedTime(Paths.get(p), LinkOption.NOFOLLOW_LINKS).toMillis() / 1000,
            (Long) Files.getAttribute(Paths.get(p), "unix:dev", LinkOption.NOFOLLOW_LINKS),
            (Long) Files.getAttribute(Paths.get(p), "unix:ino", LinkOption.NOFOLLOW_LINKS));

    @Test
    void 파이프가_든_폴더에서_막히지_않고_건너뛴_수를_센다() throws Exception {
        Path base = dir.resolve("files");
        Path app = base.resolve("moonlight");
        Files.createDirectories(app.resolve("etc"));
        Files.write(app.resolve("etc/client.crt"), "crt\n".getBytes(StandardCharsets.UTF_8));
        Files.createSymbolicLink(app.resolve("etc/alt"), Paths.get("/usr/bin/vim"));
        Path fifo = app.resolve("etc/fifo");
        assertEquals(0, new ProcessBuilder("mkfifo", fifo.toString()).start().waitFor(), "mkfifo");

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        List<String> progress = new ArrayList<>();
        Backup.Writer w = new Backup.Writer(out, progress::add, JVM);
        // 파이프를 열면 쓰는 쪽이 없어 영원히 기다린다: 몇 초 안에 끝나야 한다
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> { w.add(base.toFile(), app.toFile()); w.finish(); });

        String tar = new String(out.toByteArray(), StandardCharsets.ISO_8859_1);
        assertTrue(tar.contains("files/moonlight/etc/client.crt"));
        assertTrue(!tar.contains("files/moonlight/etc/alt") && !tar.contains("/usr/bin/vim"), "앱 파일 칸은 링크를 담지 않는다");
        assertTrue(!tar.contains("files/moonlight/etc/fifo"), "파이프는 담지 않는다");
        assertEquals(2, w.skipped, "링크·파이프");
        assertEquals(3, w.count, "폴더 moonlight·etc + 파일");
    }

    @Test
    void 진행_줄은_쓰는_스레드가_막혀도_어디서_얼마나_멈췄는지_보인다() throws Exception {
        // 파일(MediaStore) 쓰기 한 번이 끝나지 않는 출력: 실기 11-30 에 진행 줄 없이 13분 멈춘 경우를 흉내
        java.util.concurrent.CountDownLatch entered = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        java.io.OutputStream stuck = new java.io.OutputStream() {
            @Override public void write(int b) { }
            @Override public void write(byte[] b, int off, int len) {
                entered.countDown();
                try { release.await(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            }
        };
        long[] now = {1_000_000};
        Backup.DiskOut disk = new Backup.DiskOut(stuck, () -> now[0]);
        Backup.Writer w = new Backup.Writer(disk, t -> { }, JVM, disk);
        Path base = dir.resolve("files");
        Files.createDirectories(base.resolve("moonlight/etc"));
        Files.write(base.resolve("moonlight/etc/client.key"), new byte[4096]);

        assertTrue(w.heartbeat(now[0]).contains("아직 파일에 안 씀"), w.heartbeat(now[0]));
        Thread t = new Thread(() -> { try { w.add(base.toFile(), base.resolve("moonlight").toFile()); } catch (Exception e) { throw new RuntimeException(e); } });
        t.start();
        assertTrue(entered.await(5, java.util.concurrent.TimeUnit.SECONDS), "첫 쓰기에서 막힘");
        now[0] += 15_000;
        String line = w.heartbeat(now[0]);
        release.countDown();
        t.join(5000);

        assertTrue(line.contains("파일 쓰기 한 번이 15초째 안 끝남 (막힘)"), line);
        assertTrue(line.contains("지금 files/moonlight (15초째)"), "지금 다루던 tar 이름과 그때부터: " + line);
        assertTrue(line.startsWith("내보내는 중: 파일 "), line);

        TestTexts.use("en");
        w.count = 1234;
        assertEquals("Exporting: 1,234 files · read 0MB · written 0MB · last write 3 s ago", w.heartbeat(disk.lastWriteMs + 3_000).replaceFirst(" · now .*", ""));
    }

    @Test
    void 내보낸_것을_비밀번호로_풀면_tar_이름이_그대로_나온다() throws Exception {
        Path base = dir.resolve("files");
        Files.createDirectories(base.resolve("moonlight"));
        byte[] big = new byte[3 << 20];
        new java.util.Random(7).nextBytes(big);   // 압축이 안 돼 암호 조각·디스크 쓰기가 여러 번 돈다
        Files.write(base.resolve("font.ttf"), big);
        Files.write(base.resolve("moonlight/client.key"), new byte[] {9});

        ByteArrayOutputStream file = new ByteArrayOutputStream();
        Backup.Writer w = Backup.open(file, "testpass123".toCharArray(), t -> { }, JVM);
        assertTimeoutPreemptively(Duration.ofSeconds(30), () -> {
            w.bytes(BackupEntries.MANIFEST, "{\"format\":2}".getBytes(StandardCharsets.UTF_8), 0);
            Backup.addAppFiles(w, base.toFile());
            w.close();
        });
        assertTrue(w.disk.written > 3 << 20, "파일 쪽에 다 썼다: " + w.disk.written);
        assertEquals(file.size(), w.disk.written);

        List<String> names = new ArrayList<>();
        try (java.io.InputStream in = new java.util.zip.GZIPInputStream(
                BackupCipher.decrypt(new java.io.ByteArrayInputStream(file.toByteArray()), "testpass123".toCharArray()))) {
            byte[] h = new byte[512];
            while (Backup.readFully(in, h)) {
                String name = Backup.cstr(h, 0, 100);
                if (name.isEmpty()) break;
                names.add(name);
                long size = Backup.parseOctal(h, 124, 12);
                Backup.skip(in, size + Backup.pad(size));
            }
        }
        assertEquals(List.of(BackupEntries.MANIFEST, "files/moonlight/", "files/moonlight/client.key", "files/font.ttf"), names,
                "담는 목록 순서 (moonlight, font.ttf)");
    }

    @Test
    void 앱_파일_칸은_정해진_것만_담는다() throws Exception {
        Path base = dir.resolve("files");
        Files.createDirectories(base.resolve("moonlight"));
        Files.write(base.resolve("moonlight/client.key"), new byte[] {1});
        Files.createDirectories(base.resolve("linuxfs.backup-1130/usr"));
        Files.write(base.resolve("linuxfs.backup-1130/usr/big"), new byte[] {2});
        Files.write(base.resolve("mouse-lag.tsv"), new byte[] {3});

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Backup.Writer w = new Backup.Writer(out, t -> { }, JVM);
        Backup.addAppFiles(w, base.toFile());

        String tar = new String(out.toByteArray(), StandardCharsets.ISO_8859_1);
        assertTrue(tar.contains("files/moonlight/client.key"));
        assertTrue(!tar.contains("linuxfs.backup-1130") && !tar.contains("mouse-lag.tsv"), "우분투 복사본·진단 파일은 담지 않는다");
        assertTrue(new File(base.toFile(), "linuxfs.backup-1130/usr/big").exists());
    }

    @Test
    void 아주_깊은_폴더도_스택_넘침_없이_이름_순서대로() throws Exception {
        // 재귀였으면 깊이만큼 스택을 쓴다. 스택 64KB 스레드에서 400단 깊이를 돈다
        Path base = dir.resolve("files");
        Path deep = base.resolve("moonlight");
        for (int i = 0; i < 400; i++) deep = deep.resolve("d");
        Files.createDirectories(deep);
        Files.write(deep.resolve("z"), new byte[] {1});
        Files.write(base.resolve("moonlight/a"), new byte[] {2});
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Backup.Writer w = new Backup.Writer(out, t -> { }, JVM);
        Throwable[] err = {null};
        Thread t = new Thread(null, () -> {
            try { w.add(base.toFile(), base.resolve("moonlight").toFile()); } catch (Throwable e) { err[0] = e; }
        }, "small-stack", 64 << 10);
        t.start();
        t.join(30_000);
        if (err[0] != null) throw new AssertionError(err[0]);
        assertEquals(403, w.count, "moonlight·a·d 400개·z");
        String tar = new String(out.toByteArray(), StandardCharsets.ISO_8859_1);
        assertTrue(tar.indexOf("files/moonlight/a") < tar.indexOf("files/moonlight/d/"), "이름 순서 (a 가 d 보다 먼저)");
    }

    @Test
    void 같은_폴더를_두_번_만나면_건너뛴다() throws Exception {
        // 실제 순환은 bind mount 라 만들 수 없어, 같은 장치·inode 를 돌려주는 가짜 lstat 으로
        Path base = dir.resolve("files");
        Files.createDirectories(base.resolve("moonlight/x"));
        Files.createDirectories(base.resolve("moonlight/y"));
        Backup.Lstat sameInode = p -> {
            Backup.Stat s = JVM.of(p);
            return p.endsWith("/y") ? new Backup.Stat(s.mode, s.mtime, 1, 42) : p.endsWith("/x") ? new Backup.Stat(s.mode, s.mtime, 1, 42) : s;
        };
        Backup.Writer w = new Backup.Writer(new ByteArrayOutputStream(), t -> { }, sameInode);
        w.add(base.toFile(), base.resolve("moonlight").toFile());

        assertEquals(2, w.count, "moonlight·x");
        assertEquals(1, w.skipped, "y 는 x 와 같은 폴더");
    }
}
