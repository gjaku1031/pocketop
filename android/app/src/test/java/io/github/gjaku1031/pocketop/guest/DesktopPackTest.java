package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DesktopPackTest {
    @TempDir Path tmp;

    private File put(File root, String rel, String text) throws IOException {
        File f = new File(root, rel);
        f.getParentFile().mkdirs();
        Files.write(f.toPath(), text.getBytes(StandardCharsets.UTF_8));
        return f;
    }

    @Test
    void 풀기_전에_꺼내_둔_상태_파일을_지운다() throws IOException {
        File root = tmp.resolve("files/linuxfs").toFile();
        // 끊긴 지난 풀기(다른 판 팩)가 남긴 것: 이번 팩에 없는 파일이면 그대로 남아 합쳐질 뻔했다
        File stale = put(root, "var/lib/deck/pack/orig-status", "Package: ibus\n");
        put(root, "var/lib/deck/pack/status", "Package: kwin-wayland\n");
        File keep = put(root, "var/lib/deck/desktop-installed", "pack=ubuntu-r1-rc5-desktop\n");
        DesktopPack.clearAside(root);
        assertFalse(stale.exists());
        assertFalse(new File(root, DesktopPack.ASIDE).exists());
        assertTrue(keep.isFile(), "다른 표시 파일은 건드리지 않는다");
        DesktopPack.clearAside(root);   // 없으면 그대로
        assertEquals("pack=ubuntu-r1-rc5-desktop\n", new String(Files.readAllBytes(keep.toPath()), StandardCharsets.UTF_8));
    }

    @Test
    void DroidDeck_로고와_Kate_만_고정하는_스크립트는_풀지_않는다() {
        for (String path : new String[] {"usr/share/wallpapers/DroidDeck", "usr/share/wallpapers/DroidDeck/contents/images/1920x1080.svg",
                "usr/share/droiddeck/fastfetch/logo.txt",
                "usr/share/plasma/shells/org.kde.plasma.desktop/contents/updates/droiddeck-text-editor.js"})
            assertNull(DesktopPack.RULE.map(path, false), path);
        for (String path : new String[] {"usr/share/wallpapers/Next/metadata.json", "usr/bin/konsole", "usr/bin/firefox"})
            assertEquals(path, DesktopPack.RULE.map(path, false));
    }
}
