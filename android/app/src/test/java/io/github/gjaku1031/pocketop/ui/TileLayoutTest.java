package io.github.gjaku1031.pocketop.ui;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 타일 격자 자리 (#464, #129): 줄이 늘면 타일을 줄여 다 들어가게 */
class TileLayoutTest {
    // 폰 화면 왼쪽 절반쯤 (가로 폰 3120 의 절반, 머리줄 뺀 높이)
    private static final int W = 1500, H = 1250;

    @Test void 열이_넷이면_다섯째_타일은_둘째_줄_첫_칸() {
        float[][] r = TileLayout.place(5, W, H, 4, 3, false);
        assertEquals(r[0][0], r[4][0], 0.01, "같은 열");
        assertTrue(r[4][1] > r[0][1], "아래 줄");
        assertEquals(r[0][1], r[3][1], 0.01, "첫 넷은 한 줄");
    }

    @Test void 열두_개는_세_줄_안에_들어간다() {
        float[] last = TileLayout.place(12, W, H, 4, 3, false)[11];
        assertTrue(last[1] + last[2] <= H, "높이 안에");
    }

    @Test void 줄이_fitRows_보다_많으면_타일을_줄여_다_들어가게() {
        float three = TileLayout.place(12, W, H, 4, 3, false)[0][2];
        float[][] r = TileLayout.place(13, W, H, 4, 3, false);
        assertTrue(r[0][2] < three, "네 줄이면 더 작게");
        float[] last = r[12];
        assertTrue(last[1] + last[2] <= H + 0.01, "넷째 줄도 높이 안에: " + (last[1] + last[2]));
    }

    @Test void 좁으면_너비에_맞춘다() {
        float[][] r = TileLayout.place(4, 600, H, 4, 3, false);
        assertTrue(r[3][0] + r[3][2] <= 600 + 0.01);
        assertTrue(r[0][0] >= 0);
    }

    @Test void 타일이_몇_개든_세_줄까지는_홈과_같은_폭과_틈이다() {
        // 홈·데스크탑 페이지는 열두 칸, 마이크 목록은 둘 (#129)
        for (int[] page : new int[][]{{2080, 1270}, {1500, 1250}, {900, 1600}}) {
            float[][] home = TileLayout.place(12, page[0], page[1], 4, 3, false);
            for (int n : new int[]{2, 4, 7}) {
                float[][] r = TileLayout.place(n, page[0], page[1], 4, 3, false);
                for (int i = 0; i < n; i++) assertArrayEquals(home[i], r[i]);
            }
        }
    }

    /** 노트20 가로에서 홈 283, 데스크탑 페이지 277 이었다: '‹' 가 있는 머리줄이 그만큼 높았다 */
    @Test void 뒤로_단추가_있는_페이지의_타일도_홈과_같은_크기다() {
        int screen = 1080, title = 62;
        float home = TileLayout.place(12, 1544, screen - title, 4, 3, false)[0][2];
        for (int back : new int[]{40, 62, 63, 80, 81}) {
            int head = Math.max(title, back + 2 * TileLayout.tuck(back, title));
            assertEquals(home, TileLayout.place(12, 1544, screen - head, 4, 3, false)[0][2], "단추 높이 " + back);
            assertTrue(TileLayout.tuck(back, title) <= 0, "낮은 것을 벌리지 않는다");
        }
    }

    /**
     * 케이블 안내 "모니터가 보이지 않음 ›" 는 머리줄 안의 글이다. 예전에는 머리줄 아래 따로 된 줄(56dp)이라 격자가 그만큼 낮아져
     * 타일이 16~17% 작아졌다. 누름 칸 48dp 를 tuck 으로 겹치니 안내가 떠도 머리줄·격자·타일이 그대로다 (오른쪽 칸을 꺼도)
     */
    @Test void 케이블_안내가_떠도_타일은_같은_크기와_자리다() {
        // 노트20·S24U FHD+·S24U WQHD+ 가로: {화면 높이, 왼쪽 칸 너비, 화면 너비, 밀도, 제목 높이}
        float[][] phones = {{1080, 1600, 2400, 2.625f, 62}, {1080, 1560, 2340, 2.8125f, 62}, {1440, 2080, 3120, 3.75f, 83}};
        for (float[] p : phones) {
            int screen = (int) p[0], left = (int) p[1], full = (int) p[2], title = (int) p[4];
            int touch = Math.round(48 * p[3]);
            int head = Math.max(title, touch + 2 * TileLayout.tuck(touch, title));
            assertEquals(title, head, "머리줄은 제목의 높이");
            for (boolean wide : new boolean[]{false, true}) {
                int w = wide ? full : left;
                int across = TileLayout.columns(w, screen - title, 4, 3, wide);
                float[][] off = TileLayout.place(across * 3, w, screen - title, 4, 3, wide);
                float[][] on = TileLayout.place(across * 3, w, screen - head, 4, 3, wide);
                assertEquals(across, TileLayout.columns(w, screen - head, 4, 3, wide), "한 줄의 수 " + screen);
                for (int i = 0; i < off.length; i++) assertArrayEquals(off[i], on[i], 0.001f, screen + " 타일 " + i);
            }
        }
    }

    /** 오른쪽 칸을 끈 화면 (머리줄을 뺀 높이): 긴 폰, 조금 짧은 폰, 16:9, 접는 폰의 안쪽 */
    private static final int[][] SCREENS = {{3120, 1290}, {3088, 1290}, {2340, 960}, {1920, 960}, {2208, 1700}};

    @Test void 오른쪽_칸을_끄면_타일은_그_크기로_한_줄에_여섯_넘게() {
        for (int[] s : SCREENS) {
            int across = TileLayout.columns(s[0], s[1], 4, 3, true);
            assertTrue(across >= 6, s[0] + "x" + s[1] + ": " + across);
            float[][] on = TileLayout.place(12, s[0] * 2 / 3, s[1], 4, 3, false), off = TileLayout.place(across * 3, s[0], s[1], 4, 3, true);
            assertEquals(on[0][2], off[0][2], 0.01, "크기는 켰을 때와 같다");
            assertEquals(on[0][1], off[0][1], 0.01);
            assertEquals(off[0][1], off[across - 1][1], 0.01, "한 줄");
            assertTrue(off[across][1] > off[0][1], "그 다음은 둘째 줄");
            float left = off[0][0], right = off[across - 1][0] + off[across - 1][2];
            assertTrue(left >= 0 && right <= s[0], "화면 안: " + left + "~" + right);
            assertEquals(left, s[0] - right, 0.01, "가로 가운데");
        }
        assertEquals(7, TileLayout.columns(3120, 1290, 4, 3, true));
        assertEquals(4, TileLayout.columns(2080, 1290, 4, 3, false), "보일 때는 넷");
    }

    @Test void 끈_채로_줄이_넘쳐도_한_줄의_수는_그대로다() {
        int across = TileLayout.columns(3120, 1290, 4, 3, true);
        float[][] three = TileLayout.place(across * 3, 3120, 1290, 4, 3, true), four = TileLayout.place(across * 3 + 1, 3120, 1290, 4, 3, true);
        assertTrue(four[0][2] < three[0][2]);
        assertEquals(four[0][1], four[across - 1][1], 0.01);
        assertTrue(four[across][1] > four[0][1]);
    }

    @Test void 옮길_수_있는_격자는_줄을_꽉_채우고_적어도_세_줄() {
        assertEquals(12, TileLayout.cells(9, 4, 3));
        assertEquals(16, TileLayout.cells(13, 4, 3));
        assertEquals(21, TileLayout.cells(6, 7, 3));
        assertEquals(28, TileLayout.cells(22, 7, 3));
    }

    @Test void 자리를_잡는_중의_좁은_너비에서도_넷은_된다() {
        assertEquals(4, TileLayout.columns(0, 0, 4, 3, true));
        assertEquals(4, TileLayout.columns(10, 10, 4, 3, true));
    }

    @Test void 크기를_모르면_자리_없음() {
        assertEquals(0, TileLayout.place(3, 0, 0, 4, 3, false).length);
    }

    @Test void 끌던_타일은_가운데가_가장_가까운_칸에_놓인다() {
        float[][] r = TileLayout.place(12, W, H, 4, 3, false);
        float half = r[0][2] / 2f;
        assertEquals(0, TileLayout.nearest(r, r[0][0] + half, r[0][1] + half));
        assertEquals(5, TileLayout.nearest(r, r[5][0] + half * 0.3f, r[5][1] + half * 1.6f));
        assertEquals(0, TileLayout.nearest(r, r[0][0] - half * 0.5f, r[0][1]), "가장자리 밖으로 조금 넘어가도 그 칸");
        assertEquals(-1, TileLayout.nearest(r, r[3][0] + half * 5, r[3][1] + half), "격자에서 멀면 놓지 않는다");
        assertEquals(-1, TileLayout.nearest(new float[0][], 10, 10));
    }
}
