package io.github.gjaku1031.pocketop.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.ui.Palette;

import org.junit.jupiter.api.Test;

import java.util.Random;

/** 배경색의 값과 글이 읽히게 맞추기 (사용자 12-20: 검정·남색 + 직접 고르기) */
class BackgroundColorTest {
    private static final int NAVY = Palette.CRUST;

    @Test void 앱_글의_색은_팔레트와_같다() { assertEquals(Palette.TEXT, BackgroundColor.TEXT); }

    @Test void 어두운_색은_그대로_둔다() {
        for (int c : new int[]{0xFF000000, NAVY, 0xFF203040, 0xFF161618, 0xFF1A0F1B})
            assertEquals(c, BackgroundColor.readable(c), Integer.toHexString(c));
    }

    @Test void 밝은_색은_글과_대비가_나오게_어둡게_맞춘다() {
        for (int c : new int[]{0xFFFFFFFF, 0xFFECECEC, 0xFFFFFF00, 0xFF00FF00, 0xFF66CCFF, 0xFFFF0000}) {
            int r = BackgroundColor.readable(c);
            assertTrue(BackgroundColor.contrast(BackgroundColor.TEXT, r) >= BackgroundColor.LEAST, Integer.toHexString(c));
            assertTrue(BackgroundColor.luminance(r) < BackgroundColor.luminance(c), "어둡게만 " + Integer.toHexString(c));
        }
    }

    @Test void 맞춘_색은_색조와_채도를_지키고_한도에_붙어_있다() {
        int yellow = BackgroundColor.readable(0xFFFFFF00);
        float[] h = BackgroundColor.hsl(yellow);
        assertEquals(60, h[0], 2, "노랑은 노랑으로");
        assertEquals(1, h[1], 0.05, "채도 그대로");
        int white = BackgroundColor.readable(0xFFFFFFFF);
        assertEquals(white >> 16 & 0xFF, white & 0xFF, "흰색은 회색으로");
        assertEquals(white >> 8 & 0xFF, white & 0xFF);
        // 가장 가까운 것: 한 칸 밝은 회색은 이미 읽히지 않는다
        int brighter = white + 0x010101;
        assertFalse(BackgroundColor.readableAsIs(brighter), Integer.toHexString(brighter));
    }

    @Test void 아무_색이나_넣어도_읽히는_색이_나온다() {
        Random r = new Random(7);
        for (int n = 0; n < 2000; n++) {
            int c = r.nextInt();
            int out = BackgroundColor.readable(c);
            assertTrue(BackgroundColor.readableAsIs(out), Integer.toHexString(c));
            assertEquals(0xFF000000, out & 0xFF000000, "불투명");
            assertEquals(out, BackgroundColor.readable(out), "두 번 맞춰도 같다");
        }
    }

    @Test void 글로_받은_색은_맞춰_소문자로_적는다() {
        assertEquals("#203040", BackgroundColor.pick(" #203040 "));
        assertFalse("#abcdef".equals(BackgroundColor.pick("#ABCDEF")), "밝은 색은 맞춘다");
        assertEquals(BackgroundColor.hex(BackgroundColor.readable(0xFFABCDEF)), BackgroundColor.pick("#ABCDEF"));
        for (String bad : new String[]{null, "", "#fff", "203040", "#20304g", "#2030405", "navy"}) assertNull(BackgroundColor.pick(bad), String.valueOf(bad));
    }

    @Test void 저장된_값을_색으로() {
        assertEquals(0xFF000000, BackgroundColor.color("black", NAVY));
        assertEquals(NAVY, BackgroundColor.color("navy", NAVY));
        assertEquals(NAVY, BackgroundColor.color(null, NAVY));
        assertEquals(NAVY, BackgroundColor.color("모르는 값", NAVY));
        assertEquals(0xFF203040, BackgroundColor.color("#203040", NAVY));
        assertEquals(0xFF1A0F1B, BackgroundColor.color("plum", NAVY), "올리기 전 한 번 그려도 옛 색 그대로");
        assertTrue(BackgroundColor.readableAsIs(BackgroundColor.color("#ffffff", NAVY)), "손으로 고친 밝은 색도 읽히게");
    }
}
