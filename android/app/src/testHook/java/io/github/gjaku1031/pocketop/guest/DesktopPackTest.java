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
        File stale = put(root, "var/lib/pocketop/pack/orig-status", "Package: ibus\n");
        put(root, "var/lib/pocketop/pack/status", "Package: kwin-wayland\n");
        File keep = put(root, "var/lib/pocketop/desktop-installed", "pack=ubuntu-r1-rc5-desktop\n");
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
        for (String path : new String[] {"usr/share/wallpapers/Next/metadata.json", "usr/bin/konsole", "usr/bin/dolphin"})
            assertEquals(path, DesktopPack.RULE.map(path, false));
    }

    @Test
    void 팩의_파일_목록은_따로_꺼내_둔다() {
        assertEquals("var/lib/pocketop/pack/lists/kate.list", DesktopPack.RULE.map("var/lib/dpkg/info/kate.list", false));
        assertEquals("var/lib/pocketop/pack/lists/libc6:arm64.list", DesktopPack.RULE.map("var/lib/dpkg/info/libc6:arm64.list", false));
        for (String path : new String[] {"var/lib/dpkg/info/kate.md5sums", "var/lib/dpkg/info/kate.postinst", "var/lib/dpkg/info/x/y.list"})
            assertEquals(path, DesktopPack.RULE.map(path, false), "목록 말고는 그 자리에");
    }

    @Test
    void 앱_목록은_지금_팩에서_뽑은_것이다() throws IOException {
        // 팩을 바꾸면 tools/rootfs/desktop-apps-list.py 로 다시 뽑는다 (결정 104): 지운 앱을 가리는 후보다
        String first = Files.readAllLines(Path.of("../../guest/rootfs/usr/local/share/pocketop/desktop-apps.list")).get(0);
        assertEquals("# " + GuestManifest.DESKTOP.name, first);
    }

    @Test void 데스크탑_팩_규칙은_상태_파일을_꺼내고_Valve_자산을_뺀다() {
        assertEquals("var/lib/pocketop/pack/status", DesktopPack.RULE.map("var/lib/dpkg/status", false));
        assertEquals("var/lib/pocketop/pack/passwd", DesktopPack.RULE.map("etc/passwd", false));
        assertEquals("var/lib/pocketop/pack/orig-status", DesktopPack.RULE.map("usr/share/droiddeck/desktop/originals/var/lib/dpkg/status", false));
        assertEquals(null, DesktopPack.RULE.map("usr/share/plasma/look-and-feel/com.valve.vapor.desktop", true));
        assertEquals(null, DesktopPack.RULE.map("usr/share/plasma/look-and-feel/com.valve.vapor.desktop/contents/defaults", false));
        assertEquals(null, DesktopPack.RULE.map("usr/share/color-schemes/Vapor.colors", false));
        assertEquals(null, DesktopPack.RULE.map("etc/xdg/kdeglobals", false));
        assertEquals("etc/xdg/kwinrc", DesktopPack.RULE.map("etc/xdg/kwinrc", false));
        assertEquals("usr/share/plasma/look-and-feel/org.kde.breezedark.desktop/metadata.json",
                DesktopPack.RULE.map("usr/share/plasma/look-and-feel/org.kde.breezedark.desktop/metadata.json", false));
    }
}
