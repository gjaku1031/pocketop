package io.github.gjaku1031.pocketop.backup;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.failure.ShownFailure;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** 가져오기의 첫 번째 읽기: 무엇을 옮기고 모으고 버리는지, 어떤 백업을 거절하는지 */
class ImportReaderTest {
    @TempDir Path dir;

    /** dpkg 가 적는 꼴 */
    private static MadeBackup dpkg(MadeBackup b) throws IOException {
        return b.file("/var/lib/dpkg/status", "Package: git\nStatus: install ok installed\nVersion: 1\n\nPackage: remmina\nStatus: install ok installed\n\n"
                        + "Package: rsync\nStatus: deinstall ok config-files\n\n"
                        + "Package: ssh\nStatus: install ok installed\nConffiles:\n /etc/ssh/ssh_config " + "49f68a5c8493ec2c0bf489821c21fc3b" + "\n /etc/ssh/moduli 0123\nDescription: x\n")
                .file("/var/lib/dpkg/info/ssh.list", "/.\n/etc\n/etc/ssh\n/etc/ssh/ssh_config\n/etc/ssh/moduli\n/opt/vendor/app\n/usr/bin/ssh\n")
                .file("/usr/local/share/pocketop/desktop-apps.list", "# 판\nremmina\nkcalc\n");
    }

    @Test void 꾸러미의_것과_우리_것은_버리고_사람이_두거나_고친_것만_모은다() throws Exception {
        ImportPlan p = dpkg(new MadeBackup().dir("/etc").dir("/opt/mine"))
                .file("/etc/ssh/ssh_config", "hi")            // md5("hi") 는 장부의 것과 같다: 그대로다
                .file("/etc/ssh/moduli", "고친 것")
                .file("/etc/my.conf", "내 것").file("/etc/passwd", "x").file("/etc/apt/apt.conf.d/50pocketop", "x")
                .link("/etc/systemd", "x").file("/etc/droiddeck/proc/stat", "x")
                .file("/usr/local/bin/mytool", 0755, "#!/bin/sh\n").file("/usr/local/bin/sudo", "감싸개").file("/usr/local/lib/libpocketopgpu.so", "x")
                .link("/usr/local/bin/tool2", "mytool")
                .file("/opt/vendor/app", "꾸러미").file("/opt/mine/run", "내 것").file("/root/note", "글").file("/srv/www/index.html", "글")
                .file("/usr/bin/bash", "x").file("/var/lib/db/data", "x")
                .file("/usr/local/bin/my-pocketop-helper", "내 것").file("/usr/local/bin/pocketop-kwin", "x").file("/etc/hosts", "127.0.0.1 localhost\n" + "192.0.2.7 nas\n")
                .file("/etc/fstab", "# 빈 것\n").file("/etc/apt/preferences.d/mine", "x").file("/etc/apt/sources.list.d/a.list", "").read();
        assertEquals(Set.of("/etc/ssh/moduli", "/etc/my.conf", "/usr/local/bin/mytool", "/usr/local/bin/tool2", "/opt/mine/run", "/root/note", "/srv/www/index.html",
                "/usr/local/bin/my-pocketop-helper", "/etc/hosts", "/etc/apt/preferences.d/mine"), p.keep);
        assertEquals(List.of("git"), p.basics, "깔려 있던 것만: rsync 는 지운 것이다");
        assertEquals(List.of("remmina"), p.bundled);
        assertNull(p.packages, "목록이 없는 옛 백업");
    }

    @Test void 홈에서는_훅에_맞춘_것과_잠금과_캐시만_뺀다() throws Exception {
        String hidden = "[Desktop Entry]\nType=Application\nName=baloo_file\nHidden=true\n";
        ImportPlan p = new MadeBackup().dir("/home/ubuntu").file("/home/ubuntu/글.txt", "글")
                .file("/home/ubuntu/.cache/x", "x").file("/home/ubuntu/work/.cache/x", "프로젝트의 것")
                .file("/home/ubuntu/.config/pocketop/desktop-no-gpu", "").file("/home/ubuntu/.config/pocketop/keyboard-layout", "us")
                .file("/home/ubuntu/.config/autostart/baloo_file.desktop", hidden).file("/home/ubuntu/.config/autostart/kaccess.desktop", hidden)
                .link("/home/ubuntu/.config/google-chrome/SingletonLock", "host-1")
                .file("/home/ubuntu/.local/share/applications/google-chrome.desktop", "Exec=chrome --no-sandbox %U\n")
                .file("/home/ubuntu/.wine/system.reg", "x")
                .file("/home/ubuntu/old.sh", "cd /data/data/" + MadeBackup.APP + "/files/linuxfs\n")
                .entry("linuxfs/home/ubuntu/pipe", '6', 0644, null, new byte[0]).read();
        assertEquals(8, p.items);
        assertEquals(Set.of(".config/autostart/baloo_file.desktop"), p.homeDrop, "내용이 다른 것(kaccess 자리의 글)은 사람의 것이다");
        assertEquals(List.of(".local/share/applications/google-chrome.desktop"), p.noSandbox);
        assertEquals(List.of("old.sh"), p.oldPaths);
        assertTrue(p.wine && !p.appImages);
        assertEquals(1, p.special);
    }

    @Test void 링크를_지나_밖에_쓰는_백업은_거절한다() {
        refused(b -> b.link("/home/ubuntu/out", "/mnt/phone").file("/home/ubuntu/out/a", "x"));
        refused(b -> b.file("/home/ubuntu/out/a", "x").link("/home/ubuntu/out", "/mnt/phone"));
        refused(b -> b.link("/home/ubuntu/out", "../../tmp").file("/home/ubuntu/out/sub/deep/a", "x"));
        refused(b -> b.link("/home/ubuntu/a", "/tmp").hardLink("/home/ubuntu/b", "/home/ubuntu/a").file("/home/ubuntu/b/x", "x"));
        refused(b -> b.link("/home/ubuntu/a", "/tmp").hardLink("/home/ubuntu/b", "/home/ubuntu/a").hardLink("/home/ubuntu/c", "/home/ubuntu/b").dir("/home/ubuntu/c/x"));
        refused(b -> b.link("/opt/out", "/tmp").file("/opt/out/a", "x"));
        refused(b -> b.link("/home/ubuntu", "/tmp"));
        refused(b -> b.file("/home/ubuntu/../../etc/x", "x"));
        refused(b -> b.file("/home/ubuntu/./x", "x"));
        refused(b -> b.file("/home/ubuntu//x", "x"));
        refused(b -> b.hardLink("/home/ubuntu/x", "/home/ubuntu/../../etc/shadow"));
    }

    private interface Made { MadeBackup by(MadeBackup b) throws IOException; }

    private static void refused(Made m) { assertThrows(ShownFailure.class, () -> m.by(new MadeBackup().dir("/home/ubuntu")).read()); }

    @Test void 링크_자체는_어디를_가리켜도_된다() throws Exception {
        ImportPlan p = new MadeBackup().dir("/home/ubuntu").link("/home/ubuntu/tmp", "/tmp").link("/home/ubuntu/up", "../../etc").read();
        assertEquals(3, p.items);
    }

    @Test void 잘린_백업과_더_새_백업과_모르는_종류는_거절한다() throws Exception {
        byte[] all = new MadeBackup().dir("/home/ubuntu").file("/home/ubuntu/a", "x".repeat(5000)).bytes();
        for (int cut : new int[] {all.length - 1024 - 3000, all.length - 1024 - 5120 - 100})
            assertThrows(ShownFailure.class, () -> ImportReader.read(new ByteArrayInputStream(Arrays.copyOf(all, cut)), null, (n, b) -> { }));
        assertThrows(ShownFailure.class, () -> new MadeBackup(5).read());
        refused(b -> b.entry("linuxfs/home/ubuntu/s", 'S', 0644, null, new byte[0]));
    }

    @Test void 새_앱의_백업은_이미_가렸으므로_홈_밖의_것을_모두_모은다() throws Exception {
        ImportPlan p = new MadeBackup(4).dir("/home/ubuntu").dir("/home/ubuntu/from-old-ubuntu").file("/etc/passwd", "x").link("/etc/systemd/system/a.wants/b", "/etc/b")
                .plain(BackupEntries.GUEST_PACKAGES, "htop 3.4\nlibfoo:armhf 1\n--evil 1\n").read();
        assertEquals(Set.of("/etc/passwd", "/etc/systemd/system/a.wants/b"), p.keep);
        assertEquals(List.of("htop", "libfoo:armhf"), p.packages);
        assertEquals("from-old-ubuntu-2", p.keptDir, "앞에 모아 둔 것이 있으면 섞지 않는다");
    }

    @Test void 큰_파일의_크기를_이진수로_적고_읽는다() throws Exception {
        for (long size : new long[] {0, 0777_7777_7777L, 1L << 33, 9_000_000_000L}) {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            new TarOut(b).head("a", '0', size, 0644, 5, null);
            assertEquals(size, new TarItems(new ByteArrayInputStream(b.toByteArray())).next().size);
        }
    }

    /** 기존 방식의 앱이 우분투에 놓은 파일이 하나라도 "사람의 것" 으로 모이면 안 된다 */
    @Test void 옛_앱이_우분투에_놓은_파일은_모두_우리_것으로_안다() throws Exception {
        String list;
        try (var in = getClass().getResourceAsStream("/backup/old-ubuntu-files.txt")) { list = new String(in.readAllBytes(), StandardCharsets.UTF_8); }
        List<String> files = list.lines().filter(f -> !f.startsWith("#")).collect(Collectors.toList());
        assertTrue(files.contains("/usr/local/bin/sudo"), files.toString());
        assertEquals(List.of(), files.stream().filter(OldUbuntu::mayKeep).collect(Collectors.toList()));
    }

    @Test void 이름의_해시_모음() {
        ImportReader.Hashes h = new ImportReader.Hashes();
        for (int i = 0; i < 20_000; i++) h.add("/home/ubuntu/" + i);
        for (int i = 0; i < 20_000; i++) assertTrue(h.contains("/home/ubuntu/" + i));
        assertFalse(h.contains("/home/ubuntu/x"));
    }

    @Test void 앱_파일은_정해진_자리에만_푼다() throws Exception {
        File stage = dir.toFile();
        MadeBackup b = new MadeBackup().plain("files/moonlight/client.key", "열쇠").plain("files/other/x", "x").plain("files/moonlight/../../x", "x");
        assertTrue(ImportReader.read(b.open(), stage, (n, c) -> { }).appFiles);
        assertEquals("열쇠", Files.readString(dir.resolve("files/moonlight/client.key")));
        assertFalse(Files.exists(dir.resolve("files/other")) || Files.exists(dir.resolve("x")));
    }
}
