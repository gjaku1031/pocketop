package io.github.gjaku1031.pocketop.ui;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** 폭이 모자라면 다음 줄로 넘어가는 단추 줄 (#130) */
class WrapRowTest {
    /** {폭, 높이} 마다 {왼쪽, 위} */
    private static int[][] place(int[][] sizes, int width, int gap) {
        WrapRow.Cursor c = new WrapRow.Cursor();
        c.start(width, gap);
        int[][] out = new int[sizes.length][];
        for (int i = 0; i < sizes.length; i++) {
            c.next(sizes[i][0], sizes[i][1]);
            out[i] = new int[]{c.x, c.y};
        }
        return out;
    }

    @Test void 폭이_넉넉하면_한_줄이다() {
        assertArrayEquals(new int[][]{{0, 0}, {110, 0}, {220, 0}}, place(new int[][]{{100, 50}, {100, 50}, {100, 50}}, 320, 10));
    }

    @Test void 모자라면_넘치는_것부터_다음_줄이고_그_아래는_가장_높은_것_밑이다() {
        assertArrayEquals(new int[][]{{0, 0}, {110, 0}, {0, 80}}, place(new int[][]{{100, 50}, {100, 70}, {100, 50}}, 319, 10));
    }

    @Test void 줄보다_넓은_것은_혼자_한_줄을_쓴다() {
        assertArrayEquals(new int[][]{{0, 0}, {0, 60}, {0, 120}}, place(new int[][]{{200, 50}, {200, 50}, {50, 50}}, 200, 10));
    }

    @Test void 높이는_마지막_줄의_아래_끝이다() {
        WrapRow.Cursor c = new WrapRow.Cursor();
        c.start(200, 10);
        assertEquals(0, c.bottom);
        c.next(150, 70);
        c.next(100, 50);
        assertEquals(130, c.bottom);
    }
}
