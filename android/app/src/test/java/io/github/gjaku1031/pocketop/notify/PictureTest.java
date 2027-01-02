package io.github.gjaku1031.pocketop.notify;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashSet;
import java.util.Set;

/** 알림의 그림: 풀기 전의 한도와 크기 맞추기 */
public class PictureTest {
    private static byte[] head(int w, int h, int size) {
        byte[] b = new byte[size];
        ByteBuffer.wrap(b).put(new byte[]{(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n'}).putInt(13).put(new byte[]{'I', 'H', 'D', 'R'}).putInt(w).putInt(h);
        return b;
    }

    /** @return 머리만 맞는 PNG 의 base64 (푸는 일은 시험의 가짜 폰이 한다) */
    public static String png(int w, int h) { return Base64.getEncoder().encodeToString(head(w, h, 40)); }

    @Test void 풀기_전에_바이트와_가로_세로를_본다() {
        assertNotNull(Picture.png(png(512, 512)));
        for (int[] s : new int[][]{{513, 1}, {1, 513}, {0, 5}, {5, 0}, {-1, 5}, {65536, 65536}}) assertNull(Picture.png(png(s[0], s[1])), Arrays.toString(s));
        String full = Base64.getEncoder().encodeToString(head(9, 9, Picture.MAX_BYTES));
        assertEquals(Picture.MAX_TEXT, full.length(), "한도의 그림이 명령의 낱말 하나에 꼭 든다");
        assertNotNull(Picture.png(full));
        assertNull(Picture.png(Base64.getEncoder().encodeToString(head(9, 9, Picture.MAX_BYTES + 1))));
        for (String s : new String[]{"", "~/a.png", "/etc/hostname", "aGVsbG8=", png(9, 9).substring(0, 24)}) assertNull(Picture.png(s), s);
    }

    @Test void 우분투_쪽_명령의_한도와_같다() throws IOException {
        String cli = Files.readString(new File("../../guest/assets/linux/pocketop").toPath());
        assertTrue(cli.contains("\nICON_BYTES = " + (Picture.MAX_BYTES >> 10) + " << 10 "));
    }

    @Test void 작은_그림은_정수_배로_키워_색이_섞이지_않는다() {
        Picture p = new Picture(18, 10, new int[180]);
        for (int i = 0; i < 180; i++) p.argb()[i] = 0xFF000000 | i;
        Picture f = p.fit(96);
        assertEquals(90, f.width());
        assertEquals(50, f.height());
        for (int y = 0; y < 50; y++) for (int x = 0; x < 90; x++) assertEquals(p.argb()[y / 5 * 18 + x / 5], f.argb()[y * 90 + x]);
        assertEquals(96, new Picture(96, 3, new int[288]).fit(96).width(), "꼭 맞으면 그대로");
    }

    @Test void 키워_온_픽셀_그림을_줄여도_칸의_가운데는_제_색이다() {
        int a = 0xFFD97757, b = 0;   // 14 점짜리 칸 18x18 의 바둑판
        int[] px = new int[252 * 252];
        for (int i = 0; i < px.length; i++) px[i] = (i / 252 / 14 + i % 252 / 14) % 2 == 0 ? a : b;
        Picture f = new Picture(252, 252, px).fit(96);
        assertEquals(96, f.width());
        assertEquals(96, f.height());
        Set<Integer> rgb = new HashSet<>();
        for (int cy = 0; cy < 18; cy++) for (int cx = 0; cx < 18; cx++)
            for (int d = -1; d <= 1; d++) assertEquals((cx + cy) % 2 == 0 ? a : b, f.argb()[((int) ((cy + .5) * 96 / 18) + d) * 96 + (int) ((cx + .5) * 96 / 18) + d]);
        for (int p : f.argb()) if (p != 0) rgb.add(p & 0xFFFFFF);
        assertEquals(Set.of(a & 0xFFFFFF), rgb, "투명한 점의 검정이 가장자리에 배지 않는다");
    }

    @Test void 긴_그림도_긴_변이_든다() {
        Picture f = new Picture(512, 1, new int[512]).fit(96);
        assertEquals(96, f.width());
        assertEquals(1, f.height());
    }
}
