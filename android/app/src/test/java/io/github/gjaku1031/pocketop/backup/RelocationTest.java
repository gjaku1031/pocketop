package io.github.gjaku1031.pocketop.backup;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** 다른 패키지의 앱이 만든 우분투를 이 앱의 자리로 (#103). 이름은 지어낸 것이다 */
class RelocationTest {
    private static final String OLD = "org.example.before", NEW = "org.example.after", FILES = "/data/user/0/" + NEW + "/files";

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
}
