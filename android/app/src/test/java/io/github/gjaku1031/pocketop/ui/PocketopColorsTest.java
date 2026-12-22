package io.github.gjaku1031.pocketop.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.settings.BackgroundColor;
import io.github.gjaku1031.pocketop.ui.PocketopColors.Shade;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Random;

class PocketopColorsTest {
    private static final int WHITE = 0xFFFFFFFF, LIGHT = 0xFFECECEC;

    @Test void 말풍선_면은_어느_배경색에서도_줄과_다르고_글이_읽힌다() {
        // 검정·남색, 직접 고른 색 (밝은 색은 읽히게 어둡게 맞춘 것)
        Random r = new Random(7);
        List<PocketopColors> all = new java.util.ArrayList<>();
        for (String name : List.of("navy", "black", "#ffffff", "#ffeb3b", "#00e5ff", "#ff4081", "#808080")) all.add(PocketopColors.of(Palette.pocketop(name)));
        for (int i = 0; i < 40; i++) all.add(PocketopColors.of(Palette.pocketop(String.format("#%06x", r.nextInt(0x1000000)))));
        all.add(PocketopColors.of(LIGHT));   // 글이 검정이 되는 배경
        for (PocketopColors c : all) {
            int card = c.get(Shade.CARD), text = c.get(Shade.TEXT), popup = PocketopColors.popup(card, text);
            assertTrue(PocketopColors.contrast(text, popup) >= 4.5, BackgroundColor.hex(popup) + " 위의 글 " + BackgroundColor.hex(text));
            assertTrue(PocketopColors.contrast(popup, card) >= 1.1, "줄 " + BackgroundColor.hex(card) + " 과 말풍선 " + BackgroundColor.hex(popup) + " 이 같아 보인다");
            assertTrue(PocketopColors.contrast(PocketopColors.popupEdge(popup, text), popup) >= 1.3, "테두리가 보인다");
        }
    }

    /** 테마를 고른 적 없는 폰의 모습 (0.6.0 까지와 같은 값). 앱의 색을 일부러 바꿀 때만 고친다 */
    @Test void 미리_둔_배경색에서는_처음_색_그대로다() {
        Map<Shade, Integer> plain = Map.ofEntries(Map.entry(Shade.CARD, 0xFF1E1E2E), Map.entry(Shade.SELECTED, 0xFF45475A), Map.entry(Shade.BUTTON, 0xFF313244),
                Map.entry(Shade.TEXT, 0xFFCDD6F4), Map.entry(Shade.SUBTEXT, 0xFF7F849C), Map.entry(Shade.NOTE, 0xFFA6ADC8), Map.entry(Shade.ACCENT, 0xFF89B4FA),
                Map.entry(Shade.OK, 0xFFA6E3A1), Map.entry(Shade.WARN, 0xFFFAB387), Map.entry(Shade.CAUTION, 0xFFF9E2AF), Map.entry(Shade.BAD, 0xFFF38BA8),
                Map.entry(Shade.SPECIAL, 0xFFCBA6F7));
        for (String name : List.of("navy", "black", "#161618", "#0c1712", "#1a0f1b")) {
            PocketopColors c = PocketopColors.of(Palette.pocketop(name));
            for (Shade s : Shade.values()) if (s != Shade.BACKGROUND) assertEquals(plain.get(s), c.get(s), name + " " + s);
            assertEquals(Palette.pocketop(name), c.get(Shade.BACKGROUND));
        }
        assertEquals(0xFF11111B, PocketopColors.of(Palette.pocketop("navy")).get(Shade.BACKGROUND));
    }

    @Test void 직접_고른_배경색에서는_묻히는_흐린_글만_밝아진다() {
        PocketopColors c = PocketopColors.of(Palette.pocketop("#7a3b3b")), plain = PocketopColors.of(Palette.CRUST);
        for (Shade s : Shade.values()) if (s != Shade.BACKGROUND && s != Shade.SUBTEXT) assertEquals(plain.get(s), c.get(s), s.name());
        assertEquals(0xFF878CA5, c.get(Shade.SUBTEXT));
    }

    @Test void 밝은_배경이면_글이_어두워지고_타일도_밝아진다() {
        PocketopColors c = PocketopColors.of(LIGHT);
        int text = c.get(Shade.TEXT);
        assertEquals(0xFF000000, text);
        assertTrue(PocketopColors.contrast(text, c.get(Shade.CARD)) >= PocketopColors.READABLE);
        assertNotEquals(LIGHT, c.get(Shade.CARD));
        assertNotEquals(c.get(Shade.CARD), c.get(Shade.SELECTED));
        assertTrue(PocketopColors.contrast(c.get(Shade.OK), c.get(Shade.CARD)) >= PocketopColors.VISIBLE, "켜짐 표시가 보인다");
    }

    @Test void 어떤_배경에서도_글과_표시가_읽힌다() {
        Random r = new Random(43);
        for (int n = 0; n < 20000; n++) {
            int bg = 0xFF000000 | r.nextInt(1 << 24);
            PocketopColors c = PocketopColors.of(bg);
            assertTrue(PocketopColors.contrast(c.get(Shade.TEXT), bg) >= PocketopColors.READABLE_ON_BACKGROUND, () -> BackgroundColor.hex(bg));
            for (Shade s : List.of(Shade.CARD, Shade.SELECTED, Shade.BUTTON))
                assertTrue(PocketopColors.contrast(c.get(Shade.TEXT), c.get(s)) >= PocketopColors.READABLE, () -> s + " " + BackgroundColor.hex(bg));
            for (Shade s : List.of(Shade.WARN, Shade.CAUTION, Shade.BAD)) {
                assertTrue(PocketopColors.contrast(c.get(s), c.get(Shade.CARD)) >= PocketopColors.VISIBLE, () -> s + " " + BackgroundColor.hex(bg));
                assertTrue(PocketopColors.contrast(c.get(s), bg) >= PocketopColors.VISIBLE, () -> s + " " + BackgroundColor.hex(bg));
            }
        }
    }

    @Test void 배경만_다르면_뷰를_새로_세우지_않는다() {
        PocketopColors navy = PocketopColors.of(Palette.pocketop("navy"));
        assertTrue(navy.sameButBackground(PocketopColors.of(Palette.pocketop("black"))));
        assertFalse(navy.sameButBackground(PocketopColors.of(Palette.pocketop("#7a3b3b"))), "흐린 글의 색도 바뀐다");
    }

    @Test void 처음_강조색_위의_글은_지금처럼_어둡다() {
        PocketopColors c = PocketopColors.of(Palette.CRUST);
        for (Shade s : List.of(Shade.ACCENT, Shade.WARN, Shade.OK)) assertEquals(Palette.CRUST, PocketopColors.ink(c.get(s)), s.name());
        assertEquals(WHITE, PocketopColors.ink(0xFF0040A0));
    }
}
