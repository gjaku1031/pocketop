package io.github.gjaku1031.pocketop.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 앞 데스크탑이 남긴 것만 고른다 (pocketop #47) */
class DesktopLeftoversTest {
    @TempDir Path proc;

    private void process(int pid, boolean desktop, String... argv) throws Exception {
        Path d = Files.createDirectories(proc.resolve("" + pid));
        Files.write(d.resolve("cmdline"), (String.join("\0", argv) + "\0").getBytes());
        Files.write(d.resolve("environ"), ("HOME=/home/ubuntu\0" + (desktop ? "DD_DESKTOP=1\0" : "") + "A=b\0").getBytes());
    }

    @Test void 데스크탑_자체의_것만() throws Exception {
        process(10, true, "startplasma-wayland");
        process(11, true, "/usr/bin/kwin_wayland", "--socket", "wayland-1");
        process(12, true, "python3", "/data/x/linuxfs/usr/local/bin/deck-ime");
        process(13, true, "bash", "/data/x/linuxfs/usr/local/bin/deck-plasmashell-keeper");
        // 데스크탑 터미널에서 사용자가 띄운 것
        process(20, true, "bash");
        process(21, true, "python3", "/home/ubuntu/server.py");
        process(22, true, "herdr", "server");
        // 폰 터미널 쪽: 데스크탑 환경이 아니다
        process(30, false, "dbus-daemon", "--session");
        process(31, false, "bash", "-l");
        // 소리는 데스크탑보다 오래 산다
        process(32, false, "pulseaudio", "-n");
        Files.createDirectories(proc.resolve("40"));   // 그새 끝남
        Files.createDirectories(proc.resolve("self"));
        assertEquals(new TreeSet<>(java.util.List.of(10, 11, 12, 13)), new TreeSet<>(DesktopLeftovers.find(proc)));
    }

    @Test void 사용자가_데스크탑_안에서_띄운_버스는_둔다() throws Exception {
        process(10, true, "dbus-run-session", "--", "bash", "-c", "exec startplasma-wayland");
        process(11, true, "dbus-daemon", "--nofork", "--session");
        process(20, true, "dbus-run-session", "--", "make", "test");
        process(21, true, "dbus-daemon", "--nofork", "--session");
        for (int user : new int[]{20, 21}) {
            Files.write(proc.resolve(user + "/environ"), "DD_DESKTOP=1\0DBUS_SESSION_BUS_ADDRESS=unix:path=/tmp/dbus-x\0".getBytes());
        }
        assertEquals(new TreeSet<>(java.util.List.of(10, 11)), new TreeSet<>(DesktopLeftovers.find(proc)));
    }

    @Test void 표시는_deck_desktop_이_내는_것이다() throws Exception {
        String script = new String(Files.readAllBytes(Paths.get("../../guest/assets/linux/deck-desktop.sh")));
        assertTrue(script.contains("export KWIN_USE_OVERLAYS=0 " + DesktopLeftovers.MARK + " "));
    }
}
