package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** 앱 안의 데스크탑 손질을 쓰던 우분투만 그 파일을 받는다 (#145) */
class TweakedHomeTest {
    @TempDir Path dir;

    private void put(String path, String text) throws IOException {
        Path f = dir.resolve(path);
        Files.createDirectories(f.getParent());
        Files.write(f, text.getBytes(StandardCharsets.UTF_8));
    }

    private List<String> sync() throws IOException {
        String index = "644 etc/a\n644 usr/local/share/pocketop/ghostty.conf\n644 usr/share/plasma/desktoptheme/pocketop/colors\n";
        return GuestFiles.sync(p -> new ByteArrayInputStream((p.equals("rootfs.index") ? index : "x").getBytes(StandardCharsets.UTF_8)), dir.toFile(), null);
    }

    @Test void 새_우분투에는_손질_파일을_넣지_않는다() throws IOException {
        assertFalse(TweakedHome.of(dir.toFile()));
        assertEquals(List.of("etc/a"), sync());
        put("var/lib/pocketop/desktop-installed", "pack=x\nlook=ubuntu\nkde=x\n");
        assertFalse(TweakedHome.of(dir.toFile()), "기본 모양으로 깐 데스크탑");
        assertFalse(new File(dir.toFile(), "usr/share/plasma").exists());
    }

    @Test void 쓰던_우분투에는_그대로_넣는다() throws IOException {
        put("var/lib/pocketop/desktop-installed", "pack=x\nlook=ubuntu\n");
        put("home/ubuntu/.config/pocketop/desktop-tweaks", "");
        assertTrue(TweakedHome.of(dir.toFile()));
        assertEquals(3, sync().size());
    }

    @Test void 예전_판의_표시도_알아본다() throws IOException {
        put("var/lib/pocketop/desktop-installed", "ubuntu-r1-rc5\n");
        assertTrue(TweakedHome.of(dir.toFile()), "모양을 적기 전의 표시");
        put("var/lib/pocketop/desktop-installed", "");
        assertFalse(TweakedHome.of(dir.toFile()), "빈 표시는 깔지 않은 것");
        put("home/ubuntu/.local/share/applications/pocketop-toggle-browser.desktop", "");
        assertTrue(TweakedHome.of(dir.toFile()), "예전 pocketop-desktop 이 만든 토글");
    }

    @Test void 데스크탑이_늘_쓰는_파일은_손질이_아니다() {
        for (String path : List.of("usr/local/bin/pocketop-toggle", "usr/local/lib/pocketop/pocketop-bar-say", "usr/local/bin/pocketop-desktop")) assertFalse(TweakedHome.only(path), path);
        assertTrue(TweakedHome.only("usr/local/share/pocketop/desktop-tweaks/updates/pocketop-tray.js"));
    }
}
