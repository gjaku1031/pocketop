package io.github.gjaku1031.pocketop.backup;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;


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
public class GuestTarTest {
    @TempDir Path dir;

    static final GuestTar.Command LOCAL = args -> {
        List<String> a = new ArrayList<>();
        a.add("tar");
        a.addAll(args);
        return new ProcessBuilder(a);
    };

    public static byte[] sh(File cwd, String script, String... args) throws Exception {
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
        Backup.Writer w = Backup.open(file, "testpass123".toCharArray(), BackupWriterTest.JVM);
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
                long size = Backup.parseNumber(h, 124, 12);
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
        Backup.Writer w = Backup.open(file, "pw123456".toCharArray(), BackupWriterTest.JVM);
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
        Backup.Writer w = Backup.open(file, "pw123456".toCharArray(), BackupWriterTest.JVM);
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

    /** 머리의 크기 칸을 이진수로 바꿔 적는다: GNU tar 가 8GiB 이상인 파일에 쓰는 꼴 */
    private static void binarySize(byte[] tar, int head, long size) {
        for (int i = 0; i < 12; i++) tar[head + 124 + i] = i == 0 ? (byte) 0x80 : i < 4 ? 0 : (byte) (size >>> 8 * (11 - i));
        java.util.Arrays.fill(tar, head + 148, head + 156, (byte) ' ');
        int sum = 0;
        for (int i = 0; i < 512; i++) sum += tar[head + i] & 0xff;
        byte[] sumText = String.format("%06o\0 ", sum).getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(sumText, 0, tar, head + 148, 8);
    }

    @Test
    void 머리의_크기는_8GiB_를_넘어도_읽는다() throws Exception {
        for (long size : new long[] {8589934591L, 8589934592L, 5_000_000_000_000L}) {
            byte[] h = sh(dir.toFile(), "truncate -s " + size + " big && { tar --format=gnu -cf - big 2>/dev/null | head -c 512; true; }");
            assertEquals(512, h.length);
            assertEquals(size, Backup.parseNumber(h, 124, 12));
        }
        byte[] bad = new byte[12];
        java.util.Arrays.fill(bad, (byte) 0xff);
        assertEquals(-1, Backup.parseNumber(bad, 0, 12), "음수");
        bad[0] = (byte) 0x80;
        assertEquals(-1, Backup.parseNumber(bad, 0, 12), "long 에 안 들어가는 수");
    }

    @Test
    void 크기를_이진수로_적은_파일이_든_백업도_뒤의_파일까지_풀린다() throws Exception {
        sh(dir.toFile(), "mkdir -p src/linuxfs && head -c 3000 /dev/zero > src/linuxfs/a.img && printf end >> src/linuxfs/a.img && printf after > src/linuxfs/b.txt");
        byte[] tar = sh(dir.toFile(), "tar --format=gnu -cf - -C src linuxfs/a.img linuxfs/b.txt");
        binarySize(tar, 0, 3003);
        File stage = dir.resolve("import").toFile();
        assertTrue(stage.mkdirs());

        Backup.Unpacked u = Backup.unpack(new ByteArrayInputStream(tar), stage, GuestTar.extractor(stage, dir.resolve("x.log").toFile(), LOCAL), t -> { });

        assertEquals(2, u.count);
        assertEquals(3003 + 5, u.bytes);
        assertEquals(3003, new File(stage, "linuxfs/a.img").length());
        assertEquals("after", Files.readString(stage.toPath().resolve("linuxfs/b.txt")));
    }

    /** 넘긴 바이트를 그대로 담는 받는 쪽 */
    private static final class Kept implements Backup.GuestSink {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        @Override public java.io.OutputStream begin() { return out; }
        @Override public void end() { }
        @Override public void stop() { }
    }

    /** 폰의 tar(toybox lib 의 otoi)처럼 읽는다: 이진수는 첫 바이트를 버리고, 64비트를 넘치면 'bad header' */
    private static long toybox(byte[] h, int off, int len) {
        if ((h[off] & 0x80) == 0) return Long.parseLong(Backup.cstr(h, off, len).trim(), 8);
        long v = 0;
        for (int i = off + 1; i < off + len; i++) {
            assertTrue(Long.compareUnsigned(v << 8, v) >= 0, "bad header");
            v = v << 8 | h[i] & 0xff;
        }
        return v;
    }

    /** 넘긴 tar 의 항목마다 이름 → 시각. 수 칸은 모두 폰의 tar 가 읽을 수 있고 검사합이 맞아야 한다 */
    private static java.util.Map<String, Long> times(byte[] tar) throws Exception {
        java.util.Map<String, Long> out = new java.util.LinkedHashMap<>();
        InputStream in = new ByteArrayInputStream(tar);
        byte[] h = new byte[512];
        while (Backup.readFully(in, h) && h[0] != 0) {
            for (int[] n : new int[][] {{100, 8}, {108, 8}, {116, 8}}) assertTrue(toybox(h, n[0], n[1]) < 1L << 32);
            long sum = 0;
            for (int i = 0; i < 512; i++) sum += i >= 148 && i < 156 ? ' ' : h[i] & 0xff;
            assertEquals(sum, Long.parseLong(Backup.cstr(h, 148, 8).trim(), 8), "검사합");
            out.put(Backup.cstr(h, 0, 100) + (char) h[156], toybox(h, 136, 12));
            long size = toybox(h, 124, 12);
            Backup.skip(in, size + Backup.pad(size));
        }
        return out;
    }

    @Test
    void 폰의_tar_가_못_읽는_시각은_0_으로_넘기고_나머지는_그대로_둔다() throws Exception {
        String deep = "d".repeat(120);
        sh(dir.toFile(), "mkdir -p src/linuxfs && cd src/linuxfs && for f in old far now big.img " + deep + "; do printf $f > $f; done && ln -s old link"
                + " && touch -d @-32400 old " + deep + " && touch -h -d @-1 link && touch -d @10413792000 far && touch -d @1700000000 now && touch -d @-1 big.img");
        byte[] tar = sh(dir.toFile(), "tar --format=gnu -cf - -C src linuxfs/old linuxfs/link linuxfs/big.img linuxfs/" + deep + " linuxfs/far linuxfs/now");
        int big = 1024 + 512;   // old 의 머리와 내용, link 의 머리 다음
        assertEquals("linuxfs/big.img", Backup.cstr(tar, big, 100));
        binarySize(tar, big, 7);   // 8GiB 이상인 파일처럼 크기도 이진수
        assertEquals(-1, Backup.parseNumber(tar, 136, 12), "시험의 머리가 음수 시각이어야 한다");
        File stage = dir.resolve("import").toFile();
        assertTrue(stage.mkdirs());

        Kept kept = new Kept();
        assertEquals(6, Backup.unpack(new ByteArrayInputStream(tar), stage, kept, t -> { }).count);
        assertEquals(java.util.Map.of("linuxfs/old0", 0L, "linuxfs/link2", 0L, "linuxfs/big.img0", 0L, "././@LongLinkL", 0L,
                ("linuxfs/" + deep).substring(0, 100) + "0", 0L, "linuxfs/far0", 10413792000L, "linuxfs/now0", 1700000000L), times(kept.out.toByteArray()));

        Backup.unpack(new ByteArrayInputStream(tar), stage, GuestTar.extractor(stage, dir.resolve("x.log").toFile(), LOCAL), t -> { });
        assertEquals("big.img", Files.readString(stage.toPath().resolve("linuxfs/big.img")));
        assertEquals(deep, Files.readString(stage.toPath().resolve("linuxfs/" + deep)));
        assertEquals("old", Files.readString(stage.toPath().resolve("linuxfs/link")));
        assertEquals(1700000000L, new File(stage, "linuxfs/now").lastModified() / 1000);
    }

    @Test
    void 머리의_다른_수_칸이_읽을_수_없어도_0_으로_넘긴다() throws Exception {
        sh(dir.toFile(), "mkdir -p src/linuxfs && printf x > src/linuxfs/f && chmod 640 src/linuxfs/f");
        byte[] h = java.util.Arrays.copyOf(sh(dir.toFile(), "tar --format=gnu --owner=:4000000000 --group=:4000000000 -cf - -C src linuxfs/f"), 512);
        byte[] same = h.clone();
        Backup.readable(h);
        assertArrayEquals(same, h, "큰 uid 는 양수 이진수라 폰의 tar 도 읽는다");
        for (int[] n : new int[][] {{108, 8}, {116, 8}, {329, 8}, {337, 8}}) java.util.Arrays.fill(h, n[0], n[0] + n[1], (byte) 0xff);
        Backup.readable(h);
        for (int[] n : new int[][] {{108, 8}, {116, 8}, {329, 8}, {337, 8}}) assertEquals(0, toybox(h, n[0], n[1]));
        assertEquals(0640, toybox(h, 100, 8));
    }

    @Test
    void 크기가_맞지_않는_머리는_손상으로_본다() throws Exception {
        sh(dir.toFile(), "mkdir -p src/linuxfs && printf x > src/linuxfs/f");
        byte[] tar = sh(dir.toFile(), "tar --format=gnu -cf - -C src linuxfs/f");
        java.util.Arrays.fill(tar, 124, 136, (byte) 0xff);
        File stage = dir.resolve("import").toFile();
        assertTrue(stage.mkdirs());
        assertEquals("백업 파일 손상 (크기)", org.junit.jupiter.api.Assertions.assertThrows(io.github.gjaku1031.pocketop.failure.ShownFailure.class, () -> Backup.unpack(
                new ByteArrayInputStream(tar), stage, GuestTar.extractor(stage, dir.resolve("x.log").toFile(), LOCAL), t -> { })).getMessage());
    }

    @Test
    void 캐시는_홈_바로_아래의_것만_빼고_안쪽의_것은_담는다() throws Exception {
        File files = dir.resolve("files").toFile();
        sh(dir.toFile(), "mkdir files && cd files"
                + " && for d in home/ubuntu/.cache root/.cache home/ubuntu/프로젝트/.cache home/ubuntu/a/b/.cache var/cache/apt/archives/partial tmp/x/y; do"
                + " mkdir -p linuxfs/$d && printf x > linuxfs/$d/f; done");
        ByteArrayOutputStream file = new ByteArrayOutputStream();
        Backup.Writer w = Backup.open(file, "pw123456".toCharArray(), BackupWriterTest.JVM);
        GuestTar.create(w, files, LOCAL, dir.resolve("c.log").toFile());
        w.close();

        List<String> kept = entries(file.toByteArray(), "pw123456").stream().filter(e -> e.endsWith("/f 0")).sorted().toList();
        assertEquals(List.of("linuxfs/home/ubuntu/a/b/.cache/f 0", "linuxfs/home/ubuntu/프로젝트/.cache/f 0"), kept);
    }
}
