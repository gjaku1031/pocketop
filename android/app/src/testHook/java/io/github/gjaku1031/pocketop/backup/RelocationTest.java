package io.github.gjaku1031.pocketop.backup;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** 다른 패키지의 앱이 만든 우분투를 이 앱의 자리로 (#103). 이름은 지어낸 것이다 */
class RelocationTest {
    private static final String OLD = "org.example.before", NEW = "org.example.after", FILES = "/data/user/0/" + NEW + "/files";
    @TempDir Path dir;

    private static Relocation from(String pkg) throws IOException {
        Relocation r = new Relocation(NEW, FILES);
        r.from(pkg);
        return r;
    }

    private static String link(Relocation r, String target) {
        return new String(r.link(target.getBytes(StandardCharsets.ISO_8859_1)), StandardCharsets.ISO_8859_1);
    }

    @Test void 링크는_이_앱의_우분투를_가리킨다() throws IOException {
        Relocation r = from(OLD);
        assertEquals(FILES + "/linuxfs/usr/bin/mawk", link(r, "/usr/bin/mawk"), "훅이 앞부분을 뗀 채 담긴 것");
        assertEquals(FILES + "/linuxfs/etc/x", link(r, "/data/data/" + OLD + "/files/linuxfs/etc/x"));
        assertEquals(FILES + "/linuxfs/etc/x", link(r, "/data/user/0/" + OLD + "/files/linuxfs/etc/x"));
        assertEquals(FILES + "/linuxfs/etc/x", link(r, "/data/data/" + NEW + "/files/linuxfs/etc/x"), "이 앱의 다른 이름");
        assertEquals(FILES + "/.wayland-rt/bus", link(r, "/run/pocketop/bus"), "묶인 폴더는 우분투 밖에 있다");
        assertEquals(FILES + "/linuxfs", link(r, "/"));
        assertEquals(FILES + "/linuxfs/opt/\u00ff", link(r, "/opt/\u00ff"), "UTF-8 이 아닌 이름");
    }

    @Test void 상대_링크와_폰을_가리키는_링크는_그대로다() throws IOException {
        Relocation r = from(OLD);
        for (String t : new String[]{"../lib/x", "x", "/proc/mounts", "/dev/null", "/sdcard/Download", "/data/data/org.other/files/linuxfs/x",
                "/data/data/" + OLD + "er/files/x"})
            assertEquals(t, link(r, t));
    }

    @Test void 같은_앱이나_머리표가_없는_백업도_링크는_다시_붙인다() throws IOException {
        for (String pkg : new String[]{NEW, null}) {
            Relocation r = from(pkg);
            assertFalse(r.moved());
            assertEquals(FILES + "/linuxfs/usr/bin/mawk", link(r, "/usr/bin/mawk"));
        }
    }

    @Test void 이상한_패키지_이름은_받지_않는다() {
        for (String bad : new String[]{"", "../x", "a/b.c", "noDots", "a.b\n"}) assertThrows(IOException.class, () -> from(bad), bad);
    }

    @Test void 조각_경계에_걸친_경로도_찾는다() {
        byte[] text = ("aaaa/" + OLD + "/files/linuxfs").getBytes(StandardCharsets.US_ASCII);
        byte[] want = ("/" + OLD + "/files").getBytes(StandardCharsets.US_ASCII);
        for (int size = 1; size <= text.length; size++) {
            Relocation.Finder f = new Relocation.Finder(want);
            for (int i = 0; i < text.length; i += size) {
                byte[] part = java.util.Arrays.copyOfRange(text, i, Math.min(text.length, i + size));
                f.feed(part, part.length);
            }
            assertTrue(f.found, "조각 " + size);
            f.reset();
            f.feed(want, want.length - 1);
            assertFalse(f.found, "다 오지 않았다");
        }
    }

    /** 진짜 tar 로 묶고 풀어, 이전 앱을 가리키는 링크가 하나도 남지 않고 파일은 그대로인지 */
    @Test void 다른_앱의_우분투를_풀면_이전_앱을_가리키는_링크가_없다() throws Exception {
        String deep = "a".repeat(60) + "/" + "b".repeat(60);
        GuestTarTest.sh(dir.toFile(), "mkdir -p files/linuxfs/usr/bin files/linuxfs/etc files/linuxfs/home/ubuntu/.config"
                + " && cd files/linuxfs && printf bash > usr/bin/bash"
                + " && ln -s /usr/bin/bash etc/sh && ln -s /data/data/$1/files/linuxfs/usr/bin/bash etc/raw && ln -s usr/bin bin"
                + " && ln -s /data/user/0/$1/files/linuxfs/$2 etc/long && ln -s /opt/$2 \"etc/$(printf 'n%.0s' $(seq 120))\""
                + " && printf 'cwd=/data/data/%s/files/linuxfs/home/ubuntu' $1 > home/ubuntu/.config/some && printf plain > home/ubuntu/plain"
                + " && printf 'plugin=%s.bar\\nextraItems=a,%s.bar,b\\nother=%s.bart\\n' $1 $1 $1 > home/ubuntu/" + Relocation.LAYOUT, OLD, deep);
        ByteArrayOutputStream tar = new ByteArrayOutputStream();
        Backup.Writer w = new Backup.Writer(tar, BackupWriterTest.JVM);
        w.bytes(BackupEntries.MANIFEST, ("{\"format\":2,\"package\":\"" + OLD + "\"}").getBytes(StandardCharsets.UTF_8), 0);
        GuestTar.create(w, dir.resolve("files").toFile(), GuestTarTest.LOCAL, dir.resolve("c.log").toFile());
        w.close();

        File stage = dir.resolve("import").toFile();
        assertTrue(stage.mkdirs());
        Relocation r = new Relocation(NEW, FILES);
        Backup.unpack(new ByteArrayInputStream(tar.toByteArray()), stage, GuestTar.extractor(stage, dir.resolve("x.log").toFile(), GuestTarTest.LOCAL),
                t -> { }, new Backup.Unpacked(), r);
        File root = new File(stage, "linuxfs");

        assertEquals("", new String(GuestTarTest.sh(root, "find . -type l -printf '%l\\n' | grep -F \"$1\" || true", OLD), StandardCharsets.UTF_8));
        assertEquals(FILES + "/linuxfs/usr/bin/bash", target(root, "etc/sh"));
        assertEquals(FILES + "/linuxfs/usr/bin/bash", target(root, "etc/raw"));
        assertEquals(FILES + "/linuxfs/" + deep, target(root, "etc/long"));
        assertEquals(FILES + "/linuxfs/opt/" + deep, target(root, "etc/" + "n".repeat(120)));
        assertEquals("usr/bin", target(root, "bin"));

        assertEquals(1, r.staleCount());
        assertEquals("머리\n\n파일\n/home/ubuntu/.config/some\n", new String(r.report("머리\n", "파일"), StandardCharsets.UTF_8));
        assertArrayEquals(Files.readAllBytes(dir.resolve("files/linuxfs/home/ubuntu/.config/some")), Files.readAllBytes(root.toPath().resolve("home/ubuntu/.config/some")),
                "일반 파일은 고치지 않는다");

        assertTrue(r.renameWidget(root));
        Path layout = root.toPath().resolve("home/ubuntu").resolve(Relocation.LAYOUT);
        assertEquals("plugin=" + NEW + ".bar\nextraItems=a," + NEW + ".bar,b\nother=" + OLD + ".bart\n", Files.readString(layout));
        assertTrue(Files.readString(Path.of(layout + ".before-import")).startsWith("plugin=" + OLD + ".bar"));
        assertFalse(r.renameWidget(root), "두 번째는 바꿀 것이 없다");
    }

    @Test void 백업이_담지_않는_잠금_폴더를_만든다() throws Exception {
        File root = dir.resolve("linuxfs").toFile();
        GuestTarTest.sh(dir.toFile(), "mkdir -p linuxfs/run linuxfs/var && ln -s ../run/lock linuxfs/var/lock");
        HookGuestBackup.lockDir(root);
        HookGuestBackup.lockDir(root);
        assertTrue(new File(root, "var/lock").isDirectory());
    }

    @Test void 잠금_폴더의_자리가_링크면_밖에_만들지_않는다() throws Exception {
        GuestTarTest.sh(dir.toFile(), "mkdir -p linuxfs outside && ln -s ../outside linuxfs/run");
        HookGuestBackup.lockDir(dir.resolve("linuxfs").toFile());
        assertFalse(Files.exists(dir.resolve("outside/lock")));
    }

    private static String target(File root, String rel) throws IOException { return Files.readSymbolicLink(root.toPath().resolve(rel)).toString(); }
}
