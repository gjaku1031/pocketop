package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.json.JSONObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 백업에 담는 우분투의 쪽지: 판과 크기, 사람이 직접 깐 패키지 */
class GuestNotesTest {
    @TempDir Path root;

    private void put(String path, String text) throws IOException {
        Path f = root.resolve(path);
        Files.createDirectories(f.getParent());
        Files.write(f, text.getBytes(StandardCharsets.UTF_8));
    }

    private static String pkg(String name, String arch, String version, String status) {
        return "Package: " + name + "\nStatus: " + status + "\nArchitecture: " + arch + "\nVersion: " + version + "\nDescription: 설명\n Package: 이어지는 줄\n\n";
    }

    private static String pkg(String name, String version) { return pkg(name, "arm64", version, "install ok installed"); }

    @Test void 직접_깐_것만_이름_순서로_적는다() throws IOException {
        put("var/lib/dpkg/status", pkg("ripgrep", "14.1") + pkg("bash", "5.3") + pkg("libdep1", "1") + pkg("adb", "35")
                + pkg("held", "arm64", "2", "hold ok installed") + pkg("gone", "arm64", "2", "deinstall ok config-files")
                + pkg("half", "arm64", "2", "install ok half-configured") + pkg("libdep-data", "all", "1", "install ok installed")
                + pkg("wine32", "armhf", "9", "install ok installed") + pkg("fd-find", "all", "10.2", "install ok installed"));
        put("var/lib/apt/extended_states", "Package: libdep1\nArchitecture: arm64\nAuto-Installed: 1\n\nPackage: libdep-data\nArchitecture: arm64\nAuto-Installed: 1\n\n"
                + "Package: ripgrep\nArchitecture: arm64\nAuto-Installed: 0\n");
        assertEquals("fd-find 10.2\nheld 2\nripgrep 14.1\nwine32:armhf 9\n", GuestNotes.packages(root.toFile()));
    }

    @Test void 데스크탑_팩과_우리가_묶은_것은_빼고_데스크탑_전에_깐_것은_남긴다() throws IOException {
        put("var/lib/dpkg/status", pkg("kate", "1") + pkg("git", "2") + pkg("htop", "3") + pkg("libgbm1", "26+droiddeck1")
                + pkg("hangover-wine", "11~resolute+pocketop1") + pkg("hangover-libwow64fex", "11") + pkg("fex-emu-wine", "2612") + pkg("droiddeck-desktop", "1"));
        put("var/lib/pocketop/desktop-pack-names", "git\nkate\n");
        put("var/lib/pocketop/status.before-desktop", pkg("git", "2"));
        assertEquals("git 2\nhtop 3\n", GuestNotes.packages(root.toFile()));
    }

    @Test void 팩의_이름을_적지_않던_데스크탑은_앱이_실은_목록으로_뺀다() throws IOException {
        put("var/lib/dpkg/status", pkg("kate", "1") + pkg("htop", "3"));
        put("usr/local/share/pocketop/desktop-pack.list", "# ubuntu-r1-rc7-desktop\nkate\n");
        assertEquals("htop 3\nkate 1\n", GuestNotes.packages(root.toFile()), "데스크탑이 없으면 kate 는 사람이 깔았다");
        put("usr/bin/startplasma-wayland", "");
        assertEquals("htop 3\n", GuestNotes.packages(root.toFile()));
    }

    @Test void 장부를_못_읽으면_빈_목록이_아니라_실패다() {
        assertThrows(IOException.class, () -> GuestNotes.packages(root.toFile()));
    }

    @Test void 판과_크기를_적고_모르는_값은_뺀다() throws Exception {
        put("usr/lib/os-release", "NAME=\"Ubuntu\"\nVERSION_ID=\"26.04\"\n");
        JSONObject o = new JSONObject(GuestNotes.about(root.toFile(), new GuestSize(0, 0, 0)));
        assertEquals("26.04", o.getString("ubuntu"));
        assertFalse(o.has("base") || o.has("bytes") || o.has("homeBytes") || o.getBoolean("desktop"));

        put("var/lib/pocketop/base", "ubuntu-base-26.04.1\n");
        put("var/lib/pocketop/guest-rev", "7\n");
        o = new JSONObject(GuestNotes.about(root.toFile(), new GuestSize(9_000_000_000L, 1024, 0)));
        assertEquals("ubuntu-base-26.04.1", o.getString("base"));
        assertEquals(7, o.getInt("guestRev"));
        assertEquals(9_000_000_000L, o.getLong("bytes"));
        assertEquals(1024, o.getLong("homeBytes"));
    }

    /** 스크립트가 이름을 주고 까는 것이 늘면 사람이 깐 것으로 잘못 적힌다 */
    @Test void 설치_스크립트가_까는_이름은_모두_안다() throws IOException {
        for (String[] s : new String[][] {{"pocketop-guest-setup", "PACKAGES"}, {"pocketop-desktop-install", "EXTRA"}}) {
            String text = Files.readString(new File("../../guest/rootfs/usr/local/sbin/" + s[0]).toPath());
            Matcher m = Pattern.compile("(?ms)^" + s[1] + "=\\((.*?)\\)").matcher(text);
            assertTrue(m.find(), s[0] + " 의 " + s[1]);
            for (String n : m.group(1).trim().split("\\s+")) assertTrue(GuestNotes.OURS.contains(n), n);
        }
    }
}
