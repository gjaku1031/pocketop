package io.github.gjaku1031.pocketop.phonefiles;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** 명령이 받은 경로가 폰 저장소인지: 우분투 안의 링크로 돌아가도 알아본다 */
class PhoneStorageTest {
    @TempDir Path dir;

    @Test void 폰_저장소_안의_자리를_안다() throws IOException {
        Path phone = Files.createDirectories(dir.resolve("phone/Download")).getParent().toRealPath();
        String p = phone.toString();
        assertEquals("Download/a", PhoneStorage.within(p, phone.resolve("Download/a").toFile()));
        assertEquals("", PhoneStorage.within(p, phone.toFile()));
        assertNull(PhoneStorage.within(p, dir.resolve("phone2/a").toFile()));
        Path home = Files.createDirectories(dir.resolve("home"));
        Files.createSymbolicLink(home.resolve("Phone"), phone);
        assertEquals("Download/a", PhoneStorage.within(p, home.resolve("Phone/Download/a").toFile()));
        assertNull(PhoneStorage.within(p, home.resolve("a").toFile()));
    }
}
