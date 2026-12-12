package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** tar 형식 읽기 (#37 에서 TarExtract 와 나눔). 긴 이름·pax·푸는 규칙은 TarExtractTest 가 본다 */
class TarReaderTest {
    private static String content(TarReader tar) throws IOException {
        byte[] b = new byte[4096];
        int got = 0;
        for (int n; (n = tar.read(b, got, b.length - got)) >= 0; ) got += n;
        return new String(b, 0, got, StandardCharsets.UTF_8);
    }

    @Test void 항목의_종류와_내용을_차례로_준다() throws IOException {
        TarReader tar = new TarReader(new TarBuilder().dir("a/", 0755).file("a/run", 0755, "안녕").symlink("a/l", "run").stream());
        assertTrue(tar.next().isDir());
        TarReader.Entry f = tar.next();
        assertTrue(f.isFile());
        assertEquals("a/run", f.name);
        assertEquals(0755, f.mode);
        assertEquals("안녕", content(tar));
        TarReader.Entry l = tar.next();
        assertFalse(l.isFile());
        assertEquals("run", l.link);
        assertNull(tar.next());
    }

    @Test void 읽지_않은_내용은_건너뛴다() throws IOException {
        TarReader tar = new TarReader(new TarBuilder().file("big", 0644, "x".repeat(1300)).file("b", 0644, "둘째").stream());
        tar.next();
        assertEquals(10, tar.read(new byte[10], 0, 10));
        assertEquals("b", tar.next().name);
        assertEquals("둘째", content(tar));
    }

    @Test void 끝_표시_없이_끝나면_잘린_것이다() throws IOException {
        byte[] all = new TarBuilder().file("a", 0644, "내용").bytes();
        TarReader tar = new TarReader(new ByteArrayInputStream(Arrays.copyOf(all, all.length - 1024)));
        tar.next();
        assertThrows(EOFException.class, tar::next);
    }

    @Test void 길이가_이상한_pax_헤더를_거절한다() {
        for (String record : new String[]{"0 path=a\n", "-5 path=a\n", "999 path=a\n", "x path=a\n"}) {
            TarReader tar = new TarReader(new TarBuilder().entry("PaxHeaders/x", 'x', 0644, "", record.getBytes(StandardCharsets.UTF_8)).file("b", 0644, "").stream());
            assertThrows(IOException.class, tar::next, record);
        }
    }

    /** NumberFormatException 은 부르는 쪽이 잡지 않아 앱이 죽는다 */
    @Test void 수가_아닌_크기와_때를_거절한다() {
        for (String key : new String[]{"size", "mtime"})
            for (String value : new String[]{"", "x", "1e", "0x10", "99999999999999999999x"}) {
                TarReader tar = new TarReader(new TarBuilder().pax(key, value).file("b", 0644, "").stream());
                assertThrows(IOException.class, tar::next, key + "=" + value);
            }
    }

    @Test void 음수이거나_넘치는_크기를_거절한다() {
        for (String size : new String[]{"-512", String.valueOf(Long.MAX_VALUE)}) {
            TarReader tar = new TarReader(new TarBuilder().pax("size", size).file("b", 0644, "").stream());
            assertThrows(IOException.class, tar::next, size);
        }
    }
}
