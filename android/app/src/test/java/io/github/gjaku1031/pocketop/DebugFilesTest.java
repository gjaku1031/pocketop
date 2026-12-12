package io.github.gjaku1031.pocketop;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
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
}
