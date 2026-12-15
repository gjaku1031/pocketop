package io.github.gjaku1031.pocketop.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.ui.PocketopColors.Shade;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;

class WallpaperTest {
    private static final List<PocketopColors> LOOKS = List.of(PocketopColors.of(Map.of(), Palette.CRUST), PocketopColors.of(Map.of("text", 0xFF1D1D1F), 0xFFECECEC),
            PocketopColors.of(Map.of("text", 0xFF808080), 0xFF000000));

    @Test void 어떤_그림_위에서도_글이_읽힌다() {
        Random r = new Random(43);
        for (PocketopColors c : LOOKS) for (int n = 0; n < 500; n++) {
            int[] px = new int[16];
            // 아주 어두운 것과 아주 밝은 것이 섞인 그림부터 거의 한 색인 그림까지
            int base = r.nextInt(1 << 24), spread = 1 << r.nextInt(9);
            for (int i = 0; i < px.length; i++) {
                px[i] = 0xFF000000;
                for (int s = 0; s <= 16; s += 8) px[i] |= Math.min(255, (base >> s & 0xFF) / spread + r.nextInt(spread)) << s;
            }
            if (n == 0) px = new int[] {0xFF000000, 0xFFFFFFFF, 0xFF808080};
            Wallpaper.cover(px, c);
            for (int p : px) assertTrue(PocketopColors.contrast(c.get(Shade.TEXT), p) >= PocketopColors.READABLE_ON_BACKGROUND, Palette.hex(p));
        }
    }

    @Test void 바탕과_비슷한_그림은_반만_가라앉힌다() {
        int[] px = {0xFF000000};
        PocketopColors c = LOOKS.get(0);
        Wallpaper.cover(px, c);
        assertEquals(PocketopColors.mix(0xFF000000, Palette.CRUST, 0.5f), px[0]);
    }

    @Test void 한_색은_흐려도_그대로이고_점_하나는_둘레로_퍼진다() {
        int[] flat = new int[12 * 5];
        Arrays.fill(flat, 0xFF123456);
        Wallpaper.blur(flat, 12, 5, 4);
        for (int p : flat) assertEquals(0xFF123456, p);

        int[] dot = new int[9 * 9];
        Arrays.fill(dot, 0xFF000000);
        dot[4 * 9 + 4] = 0xFFFFFFFF;
        Wallpaper.blur(dot, 9, 9, 1);
        assertEquals(dot[4 * 9 + 4], dot[3 * 9 + 5]);
        assertEquals(0xFF1C1C1C, dot[3 * 9 + 3]);
        assertEquals(0xFF000000, dot[2 * 9 + 4]);
    }

    @Test void 이름은_폴더를_벗어나지_못한다() {
        assertTrue(Wallpaper.valid(""));
        assertTrue(Wallpaper.valid("1f7a0c9e-35a1-3c39-9a44-a1d3f1b1c0de.png"));
        assertFalse(Wallpaper.valid("../font.ttf"));
        assertFalse(Wallpaper.valid("a.png"));
    }
}
