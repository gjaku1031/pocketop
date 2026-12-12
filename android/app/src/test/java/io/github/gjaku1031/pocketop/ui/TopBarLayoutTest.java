package io.github.gjaku1031.pocketop.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 얇은 상단 바 한 줄의 크기: 칩이 바 가운데이고 글자가 칩 안에 들어가는지 (이슈 #176, #334) */
class TopBarLayoutTest {
    @Test void 높이는_얇은_값이고_칩은_바_가운데() {
        assertEquals(34, TopBarLayout.HEIGHT);
        assertEquals(26, TopBarLayout.pillBottom() - TopBarLayout.pillTop(), 0);
        assertEquals(TopBarLayout.pillTop(), TopBarLayout.HEIGHT - TopBarLayout.pillBottom(), 0);
    }

    @Test void 글자는_칩_안에_들어간다() {
        float pill = TopBarLayout.pillBottom() - TopBarLayout.pillTop();
        // 글꼴 줄 높이(ascent+descent) ≈ 글자 크기 × 1.2 가 칩 높이보다 작아야 위아래가 잘리지 않는다
        for (float size : new float[]{TopBarLayout.TEXT, TopBarLayout.CHIP_TEXT})
            assertTrue(size * 1.2f < pill, "글자 " + size + " 가 칩 " + pill + " 에 안 들어감");
    }

    @Test void 칩_너비는_최소_너비_또는_글자에_여백() {
        assertEquals(TopBarLayout.CHIP_MIN_W, TopBarLayout.chipWidth(8), 0);   // 한 글자는 최소 너비
        assertEquals(30 + TopBarLayout.CHIP_PAD, TopBarLayout.chipWidth(30), 0);
    }
}
