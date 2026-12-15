package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

/** 이름을 바꾸기 전(앱 0.5.4 전)의 우분투를 옮기기 (#201): 설치 상태, 사람의 설정, KDE·셸 설정의 우리 이름, 앱이 만든 파일 */
class GuestRenameTest {
    @TempDir Path tmp;
    private final List<String> log = new ArrayList<>();

    private Path root() { return tmp.resolve("linuxfs"); }

    private void put(String rel, String content) throws IOException {
        Path p = root().resolve(rel);
        Files.createDirectories(p.getParent());
        Files.write(p, content.getBytes(StandardCharsets.UTF_8));
    }

    private String read(String rel) throws IOException { return new String(Files.readAllBytes(root().resolve(rel)), StandardCharsets.UTF_8); }

    private boolean has(String rel) { return Files.exists(root().resolve(rel), java.nio.file.LinkOption.NOFOLLOW_LINKS); }

    private boolean run() throws IOException {
        Files.createDirectories(root());
        return GuestRename.run(root().toFile(), "ubuntu", tmp.resolve("run").toFile(), log);
    }

    @Test void 설치_상태_폴더는_이름만_바꾼다() throws IOException {
        put("var/lib/deck/guest-rev", "41\n");
        put("var/lib/deck/desktop-installed", "pack=x\n");
        GuestRename.moveState(root().toFile());
        assertEquals("41\n", read("var/lib/pocketop/guest-rev"));
        assertFalse(has("var/lib/deck"));
        assertEquals(41, GuestState.read(root().toFile(), true).rev, "옮긴 뒤 상태를 읽는다");
    }

    @Test void 새_자리가_이미_있으면_합치고_새것이_이긴다() throws IOException {
        put("var/lib/deck/guest-rev", "41\n");
        put("var/lib/deck/removed-apps", "옛것\n");
        put("var/lib/pocketop/removed-apps", "elisa\n");   // 0.5.4 개발판이 새 자리에 먼저 적었다
        assertTrue(run());
        assertEquals("41\n", read("var/lib/pocketop/guest-rev"));
        assertEquals("elisa\n", read("var/lib/pocketop/removed-apps"));
        assertFalse(has("var/lib/deck"));
    }

    @Test void 사람의_설정을_옮기고_겹치면_둘_다_남긴다() throws IOException {
        put("home/ubuntu/.config/deck/keyboard-layout", "de\n");
        put("home/ubuntu/.config/deck/panel-theme", "");
        put("home/ubuntu/.config/pocketop/panel-theme", "새것");
        put("home/ubuntu/.config/pocketop/ext/launcher/settings.json", "{}");
        assertTrue(run());
        assertEquals("de\n", read("home/ubuntu/.config/pocketop/keyboard-layout"));
        assertEquals("새것", read("home/ubuntu/.config/pocketop/panel-theme"));
        assertTrue(has("home/ubuntu/.config/pocketop/panel-theme" + GuestRename.LEFT));
        assertTrue(has("home/ubuntu/.config/pocketop/ext/launcher/settings.json"));
        assertFalse(has("home/ubuntu/.config/deck"));
    }

    @Test void KDE_설정의_단축키_묶음과_갱신_기록과_테마를_옮긴다() throws IOException {
        put("home/ubuntu/.config/kglobalshortcutsrc", "[services][deck-toggle-browser.desktop]\n_launch=Alt+1\n\n[kwin]\nDeckDesktopTerm=Meta+Return,none,바탕 터미널\n");
        put("home/ubuntu/.config/plasmashellrc", "[Updates]\nperformed=/usr/share/plasma/shells/org.kde.plasma.desktop/contents/updates/deck-mac-layout.js,/usr/share/plasma/x/steam-deck-thing.js\n");
        put("home/ubuntu/.config/plasmarc", "[Theme]\nname=deck\n");
        put("home/ubuntu/.config/kwinrc", "[Wayland]\nInputMethod[$e]=/usr/local/share/applications/deck-ime.desktop\n");
        put("home/ubuntu/.config/ghostty/config", "config-file = ?/usr/local/share/deck/ghostty.conf\n");
        run();
        assertEquals("[services][pocketop-toggle-browser.desktop]\n_launch=Alt+1\n\n[kwin]\nPocketopDesktopTerm=Meta+Return,none,바탕 터미널\n", read("home/ubuntu/.config/kglobalshortcutsrc"));
        assertEquals("[Updates]\nperformed=/usr/share/plasma/shells/org.kde.plasma.desktop/contents/updates/pocketop-mac-layout.js,/usr/share/plasma/x/steam-deck-thing.js\n",
                read("home/ubuntu/.config/plasmashellrc"), "남의 이름은 그대로");
        assertEquals("[Theme]\nname=pocketop\n", read("home/ubuntu/.config/plasmarc"));
        assertEquals("[Wayland]\nInputMethod[$e]=/usr/local/share/applications/pocketop-ime.desktop\n", read("home/ubuntu/.config/kwinrc"));
        assertEquals("config-file = ?/usr/local/share/pocketop/ghostty.conf\n", read("home/ubuntu/.config/ghostty/config"));
    }

    @Test void 셸_설정의_우리_블록과_시간대_줄과_MCP_다리() throws IOException {
        put("home/ubuntu/.bashrc", "alias x=y\n# >>> Deck: herdr alias (Deck 이 고쳐 씀) >>>\nalias m='deck-herdr m'\n# <<< Deck: herdr alias <<<\n");
        put("etc/bash.bashrc", "[ -r /usr/local/lib/deck/timezone.sh ] && . /usr/local/lib/deck/timezone.sh\n");
        put("home/ubuntu/.claude.json", "{\"mcpServers\":{\"deck\":{\"command\":\"/usr/local/bin/deck-mcp\"}}}");
        run();
        assertEquals("alias x=y\n# >>> Pocketop: herdr alias (Pocketop 이 고쳐 씀) >>>\nalias m='pocketop-herdr m'\n# <<< Pocketop: herdr alias <<<\n", read("home/ubuntu/.bashrc"));
        assertEquals("[ -r /usr/local/lib/pocketop/timezone.sh ] && . /usr/local/lib/pocketop/timezone.sh\n", read("etc/bash.bashrc"));
        assertEquals("{\"mcpServers\":{\"deck\":{\"command\":\"/usr/local/bin/pocketop-mcp\"}}}", read("home/ubuntu/.claude.json"), "사람이 지은 이름은 그대로, 다리의 경로만");
    }

    @Test void 홈의_실행_항목은_이름과_글을_바꾸고_사람이_끈_것은_꺼진_채() throws IOException {
        put("home/ubuntu/.config/autostart/deck-plasmashell-keeper.desktop", "[Desktop Entry]\nExec=/usr/local/bin/deck-plasmashell-keeper\nHidden=true\n");
        put("home/ubuntu/.local/share/applications/deck-toggle-files.desktop", "[Desktop Entry]\nExec=deck-toggle files\n");
        put("home/ubuntu/.local/share/applications/steam-deck.desktop", "[Desktop Entry]\nExec=steam\n");
        run();
        assertEquals("[Desktop Entry]\nExec=/usr/local/bin/pocketop-plasmashell-keeper\nHidden=true\n", read("home/ubuntu/.config/autostart/pocketop-plasmashell-keeper.desktop"));
        assertEquals("[Desktop Entry]\nExec=pocketop-toggle files\n", read("home/ubuntu/.local/share/applications/pocketop-toggle-files.desktop"));
        assertFalse(has("home/ubuntu/.config/autostart/deck-plasmashell-keeper.desktop"));
        assertTrue(has("home/ubuntu/.local/share/applications/steam-deck.desktop"));
    }

    @Test void 앱이_만든_파일은_새_자리로_새_자리가_있으면_옛것만_지운다() throws IOException {
        put("etc/apt/preferences.d/deck-libc6-hold", "Package: libc6\n");
        put("etc/deck/pulse.pa", "old");
        put("etc/pocketop/pulse.pa", "new");
        put("var/cache/deck/debs/a.deb", "x");
        Files.createDirectories(tmp.resolve("run"));
        Files.write(tmp.resolve("run/deck-session-env"), new byte[0]);
        run();
        assertEquals("Package: libc6\n", read("etc/apt/preferences.d/pocketop-libc6-hold"));
        assertEquals("new", read("etc/pocketop/pulse.pa"));
        assertFalse(has("etc/deck"));
        assertFalse(has("var/cache/deck"));
        assertFalse(Files.exists(tmp.resolve("run/deck-session-env")));
    }

    @Test void 옛_호스트_이름의_Chrome_잠금만_지운다() throws IOException {
        Path chrome = root().resolve("home/ubuntu/.config/google-chrome");
        Files.createDirectories(chrome);
        Files.createSymbolicLink(chrome.resolve("SingletonLock"), Paths.get("deck-1234"));
        Files.createSymbolicLink(chrome.resolve("SingletonCookie"), Paths.get("1"));
        Path chromium = root().resolve("home/ubuntu/.config/chromium");
        Files.createDirectories(chromium);
        Files.createSymbolicLink(chromium.resolve("SingletonLock"), Paths.get("pocketop-99"));
        run();
        assertFalse(Files.exists(chrome.resolve("SingletonLock"), java.nio.file.LinkOption.NOFOLLOW_LINKS));
        assertFalse(Files.exists(chrome.resolve("SingletonCookie"), java.nio.file.LinkOption.NOFOLLOW_LINKS));
        assertTrue(Files.exists(chromium.resolve("SingletonLock"), java.nio.file.LinkOption.NOFOLLOW_LINKS), "지금 이름의 잠금은 둔다");
    }

    @Test void 한_번만_하고_새로_깐_우분투에서는_아무것도_하지_않는다() throws IOException {
        put("usr/bin/bash", "");
        assertFalse(run());
        assertTrue(has(GuestRename.DONE));
        put("home/ubuntu/.config/deck/x", "1");
        assertFalse(run(), "표시가 있으면 다시 보지 않는다");
        assertTrue(has("home/ubuntu/.config/deck/x"));
    }

    @Test void 링크인_설정_파일은_고치지_않는다() throws IOException {
        put("elsewhere/kwinrc", "x=/usr/local/bin/deck-ime\n");
        Files.createDirectories(root().resolve("home/ubuntu/.config"));
        Files.createSymbolicLink(root().resolve("home/ubuntu/.config/kwinrc"), Paths.get("../../../elsewhere/kwinrc"));
        run();
        assertEquals("x=/usr/local/bin/deck-ime\n", read("elsewhere/kwinrc"));
    }
}
