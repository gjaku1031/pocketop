package io.github.gjaku1031.pocketop.backup;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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

/**
 * 백업과 되돌리기: 우분투 안의 폰을 가리키는 링크는 링크로만 오가고, 폰의 파일은 담기지도 바뀌지도 않는다 (ADR-0078).
 * 묶은 폰 폴더가 백업에 보이지 않는 것은 진짜 훅으로 본다: tools/hook-build/test/phone-files-test.sh
 */
class PhoneFolderBackupTest {
    @TempDir Path dir;

    @Test void 링크로_이은_폰의_파일은_담기지_않고_되돌려도_그대로다() throws Exception {
        Path phone = Files.createDirectories(dir.resolve("phone")), files = Files.createDirectories(dir.resolve("files"));
        Files.writeString(phone.resolve("a.txt"), "PHONE-FILE");
        Path home = Files.createDirectories(files.resolve("linuxfs/home/ubuntu"));
        Files.writeString(home.resolve("work.txt"), "작업");
        Files.createSymbolicLink(home.resolve("Phone"), phone);
        Files.createSymbolicLink(home.resolve("one"), phone.resolve("a.txt"));

        ByteArrayOutputStream file = new ByteArrayOutputStream();
        Backup.Writer w = Backup.open(file, "testpass123".toCharArray(), t -> { }, BackupWriterTest.JVM);
        w.bytes(BackupEntries.MANIFEST, "{\"format\":2}".getBytes(StandardCharsets.UTF_8), 0);
        GuestTar.create(w, files.toFile(), GuestTarTest.LOCAL, dir.resolve("c.log").toFile());
        w.close();
        byte[] tar;
        try (InputStream in = open(file)) { tar = in.readAllBytes(); }
        assertFalse(new String(tar, StandardCharsets.ISO_8859_1).contains("PHONE-FILE"), "폰의 파일 내용이 백업에 있다");

        File stage = dir.resolve("import").toFile();
        assertTrue(stage.mkdirs());
        try (InputStream in = open(file)) {
            Backup.unpack(in, stage, GuestTar.extractor(stage, dir.resolve("x.log").toFile(), GuestTarTest.LOCAL), t -> { });
        }
        assertTrue(Files.isSymbolicLink(stage.toPath().resolve("linuxfs/home/ubuntu/Phone")));
        Backup.deleteTree(stage);
        assertFalse(stage.exists());
        assertEquals("PHONE-FILE", Files.readString(phone.resolve("a.txt")));
    }

    private static InputStream open(ByteArrayOutputStream file) throws Exception {
        return new java.util.zip.GZIPInputStream(BackupCipher.decrypt(new ByteArrayInputStream(file.toByteArray()), "testpass123".toCharArray()));
    }
}
