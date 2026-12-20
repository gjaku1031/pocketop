package io.github.gjaku1031.pocketop.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** adb 셸에 내주는 것은 정해 둔 로그뿐이다 (#28) */
class DebugFilesTest {
    @TempDir Path tmp;

    private void put(String path) throws IOException {
        Path p = tmp.resolve("files").resolve(path);
        Files.createDirectories(p.getParent());
        Files.write(p, path.getBytes());
    }

    @Test void 로그만_옮기고_열쇠와_링크는_옮기지_않는다() throws IOException {
        for (String p : List.of("gui/wayland.log", "guest-install.log", "moonlight/frames.csv", "moonlight/log/2026-12-12.log", "moonlight/log/bad/1-net.csv",
                "moonlight/client.key", "notices.json", "font.ttf", "linuxfs/etc/x.log")) put(p);
        Files.createSymbolicLink(tmp.resolve("files/gui/evil.log"), tmp.resolve("files/moonlight/client.key"));

        assertEquals(5, DebugFiles.copy(tmp.resolve("files").toFile(), tmp.resolve("out").toFile()));

        try (Stream<Path> s = Files.walk(tmp.resolve("out"))) {
            assertEquals(List.of("guest-install.log", "gui/wayland.log", "moonlight/frames.csv", "moonlight/log/2026-12-12.log", "moonlight/log/bad/1-net.csv"),
                    s.filter(Files::isRegularFile).map(p -> tmp.resolve("out").relativize(p).toString()).sorted().collect(Collectors.toList()));
        }
    }

    @Test void 주인만_읽는_로그도_복사본은_그룹까지만_읽힌다() throws IOException {
        put("gui/wayland.log");
        Files.setPosixFilePermissions(tmp.resolve("files/gui/wayland.log"), PosixFilePermissions.fromString("rw-------"));

        assertEquals(1, DebugFiles.copy(tmp.resolve("files").toFile(), tmp.resolve("out").toFile()));

        assertEquals("rw-r-----", PosixFilePermissions.toString(Files.getPosixFilePermissions(tmp.resolve("out/gui/wayland.log"))));
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(tmp.resolve("files/gui/wayland.log"))), "앱의 원본은 그대로");
    }

    @Test void 셸이_열지_못할_폴더면_복사했다고_하지_않는다() throws IOException {
        put("gui/wayland.log");
        Files.createDirectories(tmp.resolve("out/gui"));
        Files.setPosixFilePermissions(tmp.resolve("out/gui"), PosixFilePermissions.fromString("rwx------"));

        assertThrows(IOException.class, () -> DebugFiles.copy(tmp.resolve("files").toFile(), tmp.resolve("out").toFile()));
    }
}
