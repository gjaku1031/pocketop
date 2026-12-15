package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.failure.ShownFailure;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * 우분투 칸을 tar 로: 이름이 UTF-8 이 아닌 파일(실기 11-30 에 File.list() 가 abort)도 바이트 그대로 왕복한다 (#231).
 * 이 VM 의 GNU tar 로 묶고 푼다 (운영은 게스트 GNU tar 로 묶고 시스템 tar 로 푼다).
 */
class GuestTarTest {
    @TempDir Path dir;

    static final GuestTar.Command LOCAL = args -> {
        List<String> a = new ArrayList<>();
        a.add("tar");
        a.addAll(args);
        return new ProcessBuilder(a);
    };

    static byte[] sh(File cwd, String script, String... args) throws Exception {
        List<String> a = new ArrayList<>(List.of("bash", "-c", script, "_"));
        a.addAll(List.of(args));
        Process p = new ProcessBuilder(a).directory(cwd).redirectErrorStream(true).start();
        byte[] out = p.getInputStream().readAllBytes();
        assertEquals(0, p.waitFor(), new String(out, StandardCharsets.UTF_8));
        return out;
    }

    /** linuxfs 아래 이름 목록 (바이트, 정렬) */
    static byte[] names(File base) throws Exception {
        return sh(base, "find linuxfs -print0 | LC_ALL=C sort -z");
    }

    @Test
    void UTF8_이_아닌_이름도_바이트_그대로_왕복한다() throws Exception {
        File files = dir.resolve("files").toFile();
        sh(files.getParentFile(), "mkdir -p files/linuxfs/usr/bin files/linuxfs/tmp files/linuxfs/home/ubuntu/.cache files/moonlight"
                + " && printf bash > files/linuxfs/usr/bin/bash"
                + " && printf x > \"files/linuxfs/home/ubuntu/$(printf 'a\\377b')\""        // 0xff: UTF-8 이 아니다
                + " && mkdir \"files/linuxfs/home/ubuntu/$(printf 'd\\300\\055')\""         // 실기 로그의 0x2d 앞 깨진 바이트
                + " && ln -s /usr/bin/bash files/linuxfs/usr/bin/sh"
                + " && printf junk > files/linuxfs/tmp/junk && printf c > files/linuxfs/home/ubuntu/.cache/c"
                + " && printf k > files/moonlight/client.key");

        ByteArrayOutputStream file = new ByteArrayOutputStream();
        Backup.Writer w = Backup.open(file, "testpass123".toCharArray(), t -> { }, BackupWriterTest.JVM);
        assertTimeoutPreemptively(Duration.ofSeconds(60), () -> {
            w.bytes(BackupEntries.MANIFEST, "{\"format\":2}".getBytes(StandardCharsets.UTF_8), 0);
            Backup.addAppFiles(w, files);
            GuestTar.create(w, files, LOCAL, dir.resolve("c.log").toFile());
            w.close();
        });

        File stage = dir.resolve("import").toFile();
        assertTrue(stage.mkdirs());
        Backup.Unpacked u;
        try (InputStream in = new java.util.zip.GZIPInputStream(
                BackupCipher.decrypt(new ByteArrayInputStream(file.toByteArray()), "testpass123".toCharArray()))) {
            u = Backup.unpack(in, stage, GuestTar.extractor(stage, dir.resolve("x.log").toFile(), LOCAL), t -> { });
        }

        assertTrue(u.guest && u.appFiles);
        // 뺀 것(tmp 안, 홈의 .cache)을 지운 원본과 이름 바이트가 같아야 한다
        sh(files, "rm -rf linuxfs/tmp/junk linuxfs/home/ubuntu/.cache");
        assertArrayEquals(names(files), names(stage), "linuxfs 이름 바이트");
        assertTrue(Files.isSymbolicLink(stage.toPath().resolve("linuxfs/usr/bin/sh")));
        assertEquals("bash", Files.readString(stage.toPath().resolve("linuxfs/usr/bin/bash")));
        assertTrue(new File(stage, "files/moonlight/client.key").isFile(), "앱 파일은 Java 로");
        assertTrue(new File(stage, "linuxfs/tmp").isDirectory(), "tmp 는 폴더만");
        assertFalse(new File(stage, "linuxfs/tmp/junk").exists());
    }

    @Test
    void 거슬러_올라가는_우분투_이름은_tar_에_넘기지_않는다() {
        assertTrue(Backup.guestName("linuxfs/usr/bin/bash"));
        assertTrue(Backup.guestName("linuxfs/home/ubuntu/a�b"), "깨진 바이트가 든 이름도 우분투 칸");
        assertFalse(Backup.guestName("linuxfs/../shared_prefs/pocketop.xml"));
        assertFalse(Backup.guestName("files/linuxfs/x"));
        assertFalse(Backup.guestName("/linuxfs/x"));
    }

    /** 백업 파일을 풀어 우분투 칸 항목의 (이름, 종류) */
    static List<String> entries(byte[] file, String pw) throws Exception {
        List<String> out = new ArrayList<>();
        try (InputStream in = new java.util.zip.GZIPInputStream(BackupCipher.decrypt(new ByteArrayInputStream(file), pw.toCharArray()))) {
            byte[] h = new byte[512];
            while (Backup.readFully(in, h)) {
                String name = Backup.cstr(h, 0, 100);
                if (name.isEmpty()) break;
                out.add(name + " " + (char) h[156]);
                long size = Backup.parseOctal(h, 124, 12);
                Backup.skip(in, size + Backup.pad(size));
            }
        }
        return out;
    }

    static File hardLinkedGuest(Path dir) throws Exception {
        File files = dir.resolve("files").toFile();
        sh(dir.toFile(), "mkdir -p files/linuxfs/usr/bin && printf perl > files/linuxfs/usr/bin/perl5.40.1"
                + " && chmod 755 files/linuxfs/usr/bin/perl5.40.1 && ln files/linuxfs/usr/bin/perl5.40.1 files/linuxfs/usr/bin/perl");
        return files;
    }

    @Test
    void 내보낼_때_하드_링크는_보통_파일로_담는다() throws Exception {
        File files = hardLinkedGuest(dir);
        ByteArrayOutputStream file = new ByteArrayOutputStream();
        Backup.Writer w = Backup.open(file, "pw123456".toCharArray(), t -> { }, BackupWriterTest.JVM);
        GuestTar.create(w, files, LOCAL, dir.resolve("c.log").toFile());
        w.close();

        List<String> e = entries(file.toByteArray(), "pw123456");
        assertTrue(e.contains("linuxfs/usr/bin/perl 0") && e.contains("linuxfs/usr/bin/perl5.40.1 0"), "둘 다 보통 파일 ('0'): " + e);
        assertTrue(e.stream().noneMatch(x -> x.endsWith(" 1")), "하드 링크 항목 ('1') 없음: " + e);
    }

    @Test
    void 하드_링크가_든_예전_백업은_tar_에_링크를_맡기지_않고_복사로_채운다() throws Exception {
        // a84dc54 까지의 백업: 게스트 tar 가 하드 링크를 '1' 항목으로 담았다. 폰의 시스템 tar 는 앱 데이터 폴더에 링크를 못 만든다
        File files = hardLinkedGuest(dir);
        ByteArrayOutputStream file = new ByteArrayOutputStream();
        Backup.Writer w = Backup.open(file, "pw123456".toCharArray(), t -> { }, BackupWriterTest.JVM);
        Process tar = new ProcessBuilder("tar", "--format=gnu", "-cf", "-", "-C", files.getPath(), "linuxfs").start();
        w.raw("linuxfs (tar)", tar.getInputStream());
        assertEquals(0, tar.waitFor());
        w.close();
        assertTrue(entries(file.toByteArray(), "pw123456").stream().anyMatch(x -> x.endsWith(" 1")), "시험 백업에 하드 링크 항목이 있어야 한다");

        // 링크 항목을 tar 에 넘기면 이 VM 의 GNU tar 는 링크를 만든다: 다른 inode 면 tar 가 아니라 복사로 채운 것
        File stage = dir.resolve("import").toFile();
        assertTrue(stage.mkdirs());
        Backup.Unpacked u;
        try (InputStream in = new java.util.zip.GZIPInputStream(
                BackupCipher.decrypt(new ByteArrayInputStream(file.toByteArray()), "pw123456".toCharArray()))) {
            u = Backup.unpack(in, stage, GuestTar.extractor(stage, dir.resolve("x.log").toFile(), LOCAL), t -> { });
        }

        Path a = stage.toPath().resolve("linuxfs/usr/bin/perl5.40.1"), b = stage.toPath().resolve("linuxfs/usr/bin/perl");
        assertEquals("perl", Files.readString(a));
        assertEquals("perl", Files.readString(b));
        assertFalse(Files.isSameFile(a, b), "링크가 아니라 복사 (다른 inode)");
        assertTrue(Files.isExecutable(b), "모드도 그대로");
        assertEquals(1, u.linksCopied);
        assertEquals(0, u.linksSkipped);
    }

    @Test
    void 만드는_쪽이_내지_않는_항목_종류는_거절한다() throws Exception {
        // pax 확장 머리('x')는 뒤 항목의 이름·크기를 바꾼다: 이름 규칙을 거친 것과 다른 자리에 풀리지 않게 멈춘다
        File src = dir.resolve("src").toFile();
        sh(dir.toFile(), "mkdir -p src/linuxfs && printf x > src/linuxfs/f");
        Process tar = new ProcessBuilder("tar", "--format=pax", "-cf", "-", "-C", src.getPath(), "linuxfs").start();
        byte[] archive = tar.getInputStream().readAllBytes();
        assertEquals(0, tar.waitFor());
        File stage = dir.resolve("import").toFile();
        assertTrue(stage.mkdirs());

        java.io.IOException e = org.junit.jupiter.api.Assertions.assertThrows(java.io.IOException.class, () -> Backup.unpack(
                new ByteArrayInputStream(archive), stage, GuestTar.extractor(stage, dir.resolve("x.log").toFile(), LOCAL), t -> { }));
        assertTrue(e.getMessage().contains("알 수 없는 항목 종류"), e.getMessage());
    }

    // ================= 폴더 하나 (만든 확장, ADR-0064) =================
    private static byte[] read(String path, GuestTar.Command cmd) throws Exception {
        try (InputStream in = GuestTar.folder(path, cmd)) { return in.readAllBytes(); }
    }

    @Test
    void 폴더_하나를_묶고_없거나_바뀌면_던진다() throws Exception {
        Path folder = Files.createDirectories(dir.resolve("한글 폴더/bin")).getParent();
        Files.writeString(folder.resolve("bin/a"), "x");
        File out = Files.createDirectory(dir.resolve("out")).toFile(), tar = dir.resolve("f.tar").toFile();
        Files.write(tar.toPath(), read(folder.toString(), LOCAL));
        sh(out, "tar xf \"$1\"", tar.getPath());
        assertEquals("x", Files.readString(out.toPath().resolve("bin/a")));

        ShownFailure none = assertThrows(ShownFailure.class, () -> read(dir.resolve("none").toString(), LOCAL));
        assertTrue(none.getMessage().contains("none"), none.getMessage());
        // GNU tar 는 묶는 사이에 파일이 바뀌면 글을 남기고 1 로 끝난다: 반쯤 쓴 확장을 깔지 않는다
        assertThrows(ShownFailure.class, () -> read(folder.toString(), args -> new ProcessBuilder("sh", "-c", "printf abc; exit 1")));
        assertThrows(ShownFailure.class, () -> read(folder.toString(), args -> new ProcessBuilder("sh", "-c", "printf abc; kill -9 $$")));
    }

    @Test
    void 폴더를_읽다_닫으면_묶던_것이_멈춘다() throws Exception {
        File pid = dir.resolve("pid").toFile();
        InputStream in = GuestTar.folder("/", args -> new ProcessBuilder("sh", "-c", "echo $$ > '" + pid + "'; exec cat /dev/zero"));
        assertEquals(0, in.read());
        in.close();
        long id = Long.parseLong(Files.readString(pid.toPath()).trim());
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> { while (Files.exists(Path.of("/proc/" + id))) Thread.sleep(5); });
    }
}
