package io.github.gjaku1031.pocketop.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class ScreenFitTest {
    /** 게스트가 되돌려 읽는 픽셀 (libinput: 자리 * 화면 크기 / 65536) */
    private static int pixel(int units, int size) { return (int) (units * (double) size / 65536); }

    @Test void 같은_크기면_모든_픽셀이_그_픽셀에_간다() {
        for (int[] size : new int[][] {{1920, 1080}, {2560, 1440}, {3840, 2160}, {1366, 768}, {3440, 1440}}) {
            ScreenFit f = new ScreenFit(size[0], size[1], size[0], size[1]);
            assertEquals(1f, f.scale);
            for (int x = 0; x < size[0]; x++) assertEquals(x, pixel(f.x(x), size[0]));
            for (int y = 0; y < size[1]; y++) assertEquals(y, pixel(f.y(y), size[1]));
        }
    }

    @Test void 두_배로_늘린_그림에서는_두_픽셀이_게스트의_한_픽셀이다() {
        ScreenFit f = new ScreenFit(1920, 1080, 3840, 2160);
        assertEquals(2f, f.scale);
        assertEquals(0, f.left);
        assertEquals(0, pixel(f.x(1), 1920));
        assertEquals(1, pixel(f.x(2), 1920));
        assertEquals(1919, pixel(f.x(3839), 1920));
    }

    @Test void 비율이_다르면_가운데에_두고_그림_밖은_가장자리로_본다() {
        ScreenFit f = new ScreenFit(1920, 1080, 3440, 1440);
        assertEquals(440, f.left);
        assertEquals(0, f.top);
        assertEquals(0, pixel(f.x(0), 1920));
        assertEquals(0, pixel(f.x(440), 1920));
        assertEquals(960, pixel(f.x(1720), 1920));
        assertEquals(1919, pixel(f.x(3439), 1920));
        assertEquals(1079, pixel(f.y(5000), 1080));
    }
}
