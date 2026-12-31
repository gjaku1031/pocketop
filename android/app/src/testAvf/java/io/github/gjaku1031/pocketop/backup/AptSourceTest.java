package io.github.gjaku1031.pocketop.backup;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 사람이 더한 apt 저장소를 읽는다: 아는 칸만, 저마다의 키로만 */
class AptSourceTest {
    private static final String ARMOR = "-----BEGIN PGP PUBLIC KEY BLOCK-----\nVersion: x\n\n" + Base64.getEncoder().encodeToString(new byte[] {1, 2, 3}) + "\n=abcd\n-----END PGP PUBLIC KEY BLOCK-----\n";
    private final Map<String, byte[]> files = new HashMap<>();

    private AptSourceTest put(String path, String text) { files.put(path, text.getBytes(StandardCharsets.UTF_8)); return this; }
    private List<AptSource> read() { return AptSource.read(files); }

    @Test void 두_꼴을_읽고_우분투의_것과_끈_것은_뺀다() {
        put("/etc/apt/sources.list.d/ubuntu.sources", "Types: deb\nURIs: http://ports.ubuntu.com/ubuntu-ports/\nSuites: resolute\nComponents: main\nSigned-By: /usr/share/keyrings/ubuntu-archive-keyring.gpg\n");
        put("/etc/apt/sources.list.d/Example App.list", "# 글\ndeb [arch=arm64,amd64 signed-by=/etc/apt/keyrings/ex.asc] https://apt.example.com/deb stable main extra # 끝\ndeb-src https://apt.example.com/deb stable main\n");
        put("/etc/apt/sources.list.d/two.sources", "Types: deb\nURIs: https://a.example.com/x\nSuites: ./\nSigned-By:\n -----BEGIN PGP PUBLIC KEY BLOCK-----\n .\n AQID\n -----END PGP PUBLIC KEY BLOCK-----\n\n"
                + "Types: deb\nURIs: https://b.example.com\nSuites: s\nEnabled: no\n");
        put("/etc/apt/keyrings/ex.asc", ARMOR);
        List<AptSource> all = read();
        assertEquals(List.of("https://apt.example.com/deb", "https://a.example.com/x"), List.of(all.get(0).address(), all.get(1).address()));
        assertEquals(2, all.size());
        AptSource ex = all.get(0);
        assertEquals("example-app", ex.name);
        assertEquals(List.of("arm64", "amd64"), ex.architectures);
        assertEquals(List.of("main", "extra"), ex.components);
        assertTrue(ex.armored());
        assertArrayEquals(new byte[] {1, 2, 3}, AptSource.dearmor(new String(all.get(1).key, StandardCharsets.UTF_8)), "글째 든 키의 빈 줄이 남는다");
    }

    @Test void 묶이지_않은_옛_키는_그_저장소의_것으로만_묶는다() {
        put("/etc/apt/sources.list", "deb http://ports.ubuntu.com/ubuntu-ports resolute main\ndeb https://old.example.com/ s main\n");
        put("/etc/apt/trusted.gpg.d/a.asc", ARMOR).put("/etc/apt/trusted.gpg.d/b.gpg", "\u0001").put("/etc/apt/trusted.gpg.d/ubuntu-keyring-2018-archive.gpg", "우분투");
        assertArrayEquals(new byte[] {1, 2, 3, 1}, read().get(0).key);
        assertFalse(read().get(0).armored());
    }

    @Test void 키가_없으면_믿지_않고_다른_칸을_끼워_넣지_못한다() {
        put("/etc/apt/sources.list.d/a.list", "deb [trusted=yes] https://a.example.com/ s main\n");
        assertNull(read().get(0).key);
        files.clear();
        put("/etc/apt/sources.list.d/a.list", "deb file:/tmp/x s main\ndeb https://a.example.com/ $(x) main\ndeb cdrom:[x]/ s main\n");
        put("/etc/apt/sources.list.d/a.list.save", "deb https://a.example.com/ s main\n");
        assertEquals(List.of(), read());
    }
}
