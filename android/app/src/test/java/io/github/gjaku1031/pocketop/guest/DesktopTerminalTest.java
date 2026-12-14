package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

/** 바탕에 깔린 터미널이 떠 있는지 (#160) */
class DesktopTerminalTest {
    @TempDir Path proc;

    private void process(String pid, String... args) throws Exception {
        Files.createDirectories(proc.resolve(pid));
        Files.writeString(proc.resolve(pid).resolve("cmdline"), String.join("\0", args) + "\0");
    }

    @Test void 이름이_꼭_맞는_것만_센다() throws Exception {
        assertFalse(DesktopTerminal.running(proc.resolve("none").toFile()));
        process("10", "ghostty", "--class=deck.monitor-term");
        process("11", "pgrep", "-f", "--class=deck.desktop-term ");
        process("self", "ghostty", DesktopTerminal.ARG);
        Files.createDirectories(proc.resolve("12"));   // 그사이 끝났다
        assertFalse(DesktopTerminal.running(proc.toFile()));
        process("13", "/usr/bin/ghostty", DesktopTerminal.ARG, "--window-decoration=none");
        assertTrue(DesktopTerminal.running(proc.toFile()));
    }

    /** 띄우는 쪽 둘과 같은 이름 */
    @Test void 이름이_띄우는_쪽과_같다() throws Exception {
        String name = "CLASS=" + DesktopTerminal.ARG.substring("--class=".length());
        for (String f : new String[]{"extensions/desktop-terminal/bin/desktop-terminal", "guest/rootfs/usr/local/lib/deck/deck-desktop-term"})
            assertTrue(Files.readString(Path.of("../..", f)).lines().anyMatch(l -> l.equals(name) || l.startsWith(name + " ")), f);
    }
}
