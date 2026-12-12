package io.github.gjaku1031.pocketop.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 타일 격자 자리 (#464): 한 줄에 셋, 줄이 늘면 타일을 줄여 다 들어가게 */
class TileLayoutTest {
    // 폰 덱 왼쪽 절반쯤 (가로 폰 3120 의 절반, 머리줄 뺀 높이)
    private static final int W = 1500, H = 1250;

    @Test void 열이_셋이면_넷째_타일은_둘째_줄_첫_칸() {
        float[][] r = TileLayout.place(4, W, H, 3, 3);
        assertEquals(r[0][0], r[3][0], 0.01, "같은 열");
        assertTrue(r[3][1] > r[0][1], "아래 줄");
        assertEquals(r[0][1], r[2][1], 0.01, "첫 셋은 한 줄");
    }

    @Test void 일곱_개는_세_줄_안에_들어간다() {
        float[][] r = TileLayout.place(7, W, H, 3, 3);
        float[] last = r[6];
        assertEquals(r[0][0], last[0], 0.01, "[데스크탑 끄기] 는 셋째 줄 첫 칸");
        assertTrue(last[1] + last[2] <= H, "높이 안에");
    }

    @Test void 줄이_fitRows_보다_많으면_타일을_줄여_다_들어가게() {
        float three = TileLayout.place(9, W, H, 3, 3)[0][2];
        float[][] r = TileLayout.place(10, W, H, 3, 3);
        assertTrue(r[0][2] < three, "네 줄이면 더 작게");
        float[] last = r[9];
        assertTrue(last[1] + last[2] <= H + 0.01, "넷째 줄도 높이 안에: " + (last[1] + last[2]));
    }

    @Test void 좁으면_너비에_맞춘다() {
        float[][] r = TileLayout.place(3, 600, H, 3, 3);
        assertTrue(r[2][0] + r[2][2] <= 600 + 0.01);
        assertTrue(r[0][0] >= 0);
    }

    @Test void 열을_정하지_않으면_가로로_들어가는_만큼_크기는_높이로() {
        // 문라이트 페이지 위 잡기 띠: 한 줄, 타일 둘
        float[][] r = TileLayout.place(2, W, 300, 0, 1);
        float gap = TileLayout.gap(300);
        assertEquals(300 - 2 * gap, r[0][2], 0.01);
        assertEquals(r[0][1], r[1][1], 0.01);
    }

    @Test void 크기를_모르면_자리_없음() {
        assertEquals(0, TileLayout.place(3, 0, 0, 3, 3).length);
    }
}
