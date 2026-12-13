package io.github.gjaku1031.pocketop.ui;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 타일 격자 자리 (#464, #129): 줄이 늘면 타일을 줄여 다 들어가게 */
class TileLayoutTest {
    // 폰 덱 왼쪽 절반쯤 (가로 폰 3120 의 절반, 머리줄 뺀 높이)
    private static final int W = 1500, H = 1250;

    @Test void 열이_넷이면_다섯째_타일은_둘째_줄_첫_칸() {
        float[][] r = TileLayout.place(5, W, H, 4, 3);
        assertEquals(r[0][0], r[4][0], 0.01, "같은 열");
        assertTrue(r[4][1] > r[0][1], "아래 줄");
        assertEquals(r[0][1], r[3][1], 0.01, "첫 넷은 한 줄");
    }

    @Test void 열두_개는_세_줄_안에_들어간다() {
        float[] last = TileLayout.place(12, W, H, 4, 3)[11];
        assertTrue(last[1] + last[2] <= H, "높이 안에");
    }

    @Test void 줄이_fitRows_보다_많으면_타일을_줄여_다_들어가게() {
        float three = TileLayout.place(12, W, H, 4, 3)[0][2];
        float[][] r = TileLayout.place(13, W, H, 4, 3);
        assertTrue(r[0][2] < three, "네 줄이면 더 작게");
        float[] last = r[12];
        assertTrue(last[1] + last[2] <= H + 0.01, "넷째 줄도 높이 안에: " + (last[1] + last[2]));
    }

    @Test void 좁으면_너비에_맞춘다() {
        float[][] r = TileLayout.place(4, 600, H, 4, 3);
        assertTrue(r[3][0] + r[3][2] <= 600 + 0.01);
        assertTrue(r[0][0] >= 0);
    }

    @Test void 타일이_몇_개든_세_줄까지는_홈과_같은_폭과_틈이다() {
        // 홈·데스크탑 페이지는 열두 칸, 마이크 목록은 둘 (#129)
        for (int[] page : new int[][]{{2080, 1270}, {1500, 1250}, {900, 1600}}) {
            float[][] home = TileLayout.place(12, page[0], page[1], 4, 3);
            for (int n : new int[]{2, 4, 7}) {
                float[][] r = TileLayout.place(n, page[0], page[1], 4, 3);
                for (int i = 0; i < n; i++) assertArrayEquals(home[i], r[i]);
            }
        }
    }

    @Test void 열을_정하지_않으면_가로로_들어가는_만큼_크기는_높이로() {
        // 문라이트 페이지 위 잡기 띠: 한 줄, 타일 둘
        float[][] r = TileLayout.place(2, W, 300, 0, 1);
        float gap = TileLayout.gap(300);
        assertEquals(300 - 2 * gap, r[0][2], 0.01);
        assertEquals(r[0][1], r[1][1], 0.01);
    }

    @Test void 크기를_모르면_자리_없음() {
        assertEquals(0, TileLayout.place(3, 0, 0, 4, 3).length);
    }

    @Test void 끌던_타일은_가운데가_가장_가까운_칸에_놓인다() {
        float[][] r = TileLayout.place(12, W, H, 4, 3);
        float half = r[0][2] / 2f;
        assertEquals(0, TileLayout.nearest(r, r[0][0] + half, r[0][1] + half));
        assertEquals(5, TileLayout.nearest(r, r[5][0] + half * 0.3f, r[5][1] + half * 1.6f));
        assertEquals(0, TileLayout.nearest(r, r[0][0] - half * 0.5f, r[0][1]), "가장자리 밖으로 조금 넘어가도 그 칸");
        assertEquals(-1, TileLayout.nearest(r, r[3][0] + half * 5, r[3][1] + half), "격자에서 멀면 놓지 않는다");
        assertEquals(-1, TileLayout.nearest(new float[0][], 10, 10));
    }
}
