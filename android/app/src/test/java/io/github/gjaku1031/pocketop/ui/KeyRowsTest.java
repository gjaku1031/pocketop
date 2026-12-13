package io.github.gjaku1031.pocketop.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** 폰 터미널의 아래 키 줄: 좁으면 두 줄 (값은 density 3 의 48dp = 144px) */
class KeyRowsTest {
    @Test
    void 가로로_들면_열_개가_한_줄() {
        assertEquals(10, KeyRows.perRow(2340, 10, 144));
        assertEquals(10, KeyRows.perRow(1440, 10, 144));
    }

    @Test
    void 세로로_들면_다섯_개씩_두_줄() {
        assertEquals(5, KeyRows.perRow(1439, 10, 144));
        assertEquals(5, KeyRows.perRow(1080, 10, 144));
    }

    @Test
    void 홀수면_윗줄이_하나_더() {
        assertEquals(5, KeyRows.perRow(1080, 9, 144));
    }
}
