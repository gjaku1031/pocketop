package io.github.gjaku1031.pocketop.backup;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** 백업을 만든 앱의 이름과 경로 (#103). 이름은 지어낸 것이다 */
class OldAppTest {
    @Test void 이상한_패키지_이름은_받지_않는다() {
        for (String bad : new String[]{"", "../x", "a/b.c", "noDots", "a.b\n"}) assertThrows(IOException.class, () -> OldApp.name(bad), bad);
    }

    @Test void 조각_경계에_걸친_경로도_찾는다() {
        byte[] text = ("aaaa/org.example.before/files/linuxfs").getBytes(StandardCharsets.US_ASCII);
        byte[] want = ("/org.example.before/files").getBytes(StandardCharsets.US_ASCII);
        for (int size = 1; size <= text.length; size++) {
            OldApp.Finder f = new OldApp.Finder(want);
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
