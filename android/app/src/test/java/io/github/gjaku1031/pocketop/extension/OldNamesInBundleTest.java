package io.github.gjaku1031.pocketop.extension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** 앱 0.5.4 에서 바꾼 이름을 쓰는 옛 판의 확장을 알아본다 (#201): 조용히 깨지지 않고 '업데이트 필요' 로 */
class OldNamesInBundleTest {
    @TempDir Path tmp;

    private Path bundle(String file, String text) throws IOException {
        Path dir = Files.createTempDirectory(tmp, "b");
        Path p = dir.resolve(file);
        Files.createDirectories(p.getParent());
        Files.write(p, text.getBytes(StandardCharsets.UTF_8));
        Files.write(dir.resolve("extension.json"), "{\"id\":\"a\",\"widgetLayout\":{\"phone-side\":[\"pocketop/clock\"]}}".getBytes(StandardCharsets.UTF_8));
        return dir;
    }

    @Test void 옛_이름을_찾는다() throws IOException {
        for (String old : new String[] {"{\"slot\": \"deck-side\"}", "{\"deck\": {\"font\": \"mono\"}}", "[\"deck/clock\"]", "sock=/run/deck/ext.sock",
                "case ${DECK_LANG:-} in", "exec deck-mcp", "f=$XDG_RUNTIME_DIR/deck-session-env", "cat /var/lib/deck/desktop-installed"}) {
            assertNotNull(OldNamesInBundle.scan(bundle("bin/run", old)), old);
        }
    }

    @Test void 지금_이름과_남의_이름과_다른_컴퓨터의_파일은_지나간다() throws IOException {
        for (String ok : new String[] {"sock=/run/pocketop/ext.sock", "steam-deck-tools", "grep x ~/.config/deck/alert-mute", "libdroiddeckwayland", "deckhand"}) {
            assertNull(OldNamesInBundle.scan(bundle("bin/run", ok)), ok);
        }
    }

    @Test void 그림은_보지_않고_해시마다_한_번_읽는다() throws IOException {
        Path dir = bundle("icon.png", "\0\0/run/deck");
        assertNull(OldNamesInBundle.scan(dir));
        Path old = bundle("run.sh", "/run/deck");
        String first = OldNamesInBundle.find(old, "sha-1");
        Files.write(old.resolve("run.sh"), "/run/pocketop".getBytes(StandardCharsets.UTF_8));
        assertEquals(first, OldNamesInBundle.find(old, "sha-1"), "묶음은 깐 뒤 바뀌지 않는다");
    }
}
