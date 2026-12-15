package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.text.TestTexts;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.Deflater;
import java.util.zip.GZIPOutputStream;

/** 가져오기가 고른 파일의 gzip 을 푸는 길 */
class BackupUnzipTest {
    private static final String PASSWORD = "testpass123", OURS = "Pocketop 백업 파일이 아니거나 파일이 깨졌어요";
    private static final byte[] KEY = new byte[300_000];
    static { new java.util.Random(7).nextBytes(KEY); }

    @TempDir Path dir;

    /** 암호화 전의 판이 낸 꼴: tar 를 gzip 조각 하나로 (첫 판부터 GZIPOutputStream 하나에 썼다) */
    private byte[] old() throws IOException {
        Path files = dir.resolve("files");
        Files.createDirectories(files.resolve("moonlight"));
        Files.write(files.resolve("moonlight/client.key"), KEY);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        GZIPOutputStream gz = new GZIPOutputStream(out, 1 << 16) { { def.setLevel(Deflater.BEST_SPEED); } };
        Backup.Writer w = new Backup.Writer(gz, t -> { }, BackupWriterTest.JVM);
        w.bytes(BackupEntries.MANIFEST, "{\"format\":1}".getBytes(StandardCharsets.UTF_8), 0);
        Backup.addAppFiles(w, files.toFile());
        w.close();
        return out.toByteArray();
    }

    private static byte[] emptyGzips() throws IOException {
        ByteArrayOutputStream one = new ByteArrayOutputStream(), all = new ByteArrayOutputStream();
        new GZIPOutputStream(one).close();
        for (int i = 0; i < 100_000; i++) one.writeTo(all);
        return all.toByteArray();
    }

    private static byte[] join(byte[] a, byte[] b) {
        byte[] all = java.util.Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, all, a.length, b.length);
        return all;
    }

    private static InputStream encrypted(byte[] gzip) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (OutputStream enc = BackupCipher.encrypt(out, PASSWORD.toCharArray())) { enc.write(gzip); }
        return BackupCipher.decrypt(new ByteArrayInputStream(out.toByteArray()), PASSWORD.toCharArray());
    }

    private File open(InputStream plain, String to) throws IOException {
        File stage = Files.createDirectory(dir.resolve(to)).toFile();
        Backup.unzip(plain, in -> Backup.unpack(in, stage, null, t -> { }));
        return stage;
    }

    private void refused(InputStream plain, String to, String why) {
        TestTexts.use("ko");
        assertEquals(why, assertThrows(ShownFailure.class, () -> open(plain, to)).getMessage());
    }

    @Test void 암호화_안_된_예전_백업도_암호화된_백업도_그대로_열린다() throws Exception {
        int n = 0;
        for (InputStream plain : new InputStream[] {new ByteArrayInputStream(old()), encrypted(old())}) {
            File stage = open(plain, "열림" + n++);
            assertArrayEquals(KEY, Files.readAllBytes(stage.toPath().resolve("files/moonlight/client.key")));
        }
    }

    @Test void 빈_gzip_을_이어_붙인_파일은_앱을_끄지_않고_까닭을_보인다() throws Exception {
        refused(new ByteArrayInputStream(emptyGzips()), "a", OURS);
        refused(new ByteArrayInputStream(join(emptyGzips(), old())), "b", OURS);
        refused(new ByteArrayInputStream(join(old(), emptyGzips())), "c", OURS);
        refused(encrypted(join(emptyGzips(), old())), "d", OURS);
    }

    @Test void gzip_이_아닌_파일은_고를_파일을_알린다() {
        refused(new ByteArrayInputStream("그냥 글".getBytes(StandardCharsets.UTF_8)), "e", "Pocketop 백업 파일이 아니에요 (다운로드/Pocketop 의 .pocketopbak 파일을 골라 주세요)");
    }
}
