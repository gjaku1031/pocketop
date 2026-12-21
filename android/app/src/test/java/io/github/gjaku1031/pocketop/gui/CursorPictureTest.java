package io.github.gjaku1031.pocketop.gui;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

import org.junit.jupiter.api.Test;

/** 밖에서 받은 커서 그림의 레이어 상자 (#314, #354): 배율, 줄여 보낸 그림의 원래 크기, 기준점 */
class CursorPictureTest {
    private static CursorPicture pic(int w, int h, int hx, int hy, int drawW, int drawH) {
        return new CursorPicture(w, h, hx, hy, drawW, drawH, new int[w * h]);
    }

    @Test
    void 상자는_그림_크기에_배율을_곱한다() {
        assertArrayEquals(new int[]{32, 32, 0, 0}, pic(32, 32, 0, 0, 32, 32).box(1f));
        assertArrayEquals(new int[]{48, 48, 15, 24}, pic(32, 32, 10, 16, 32, 32).box(1.5f));
    }

    @Test
    void 줄여_보낸_그림은_원래_크기로_늘리고_기준점도_같이_늘린다() {
        // 256x256 커서(기준점 127,127)를 도우미가 127 로 줄여 보냄: 기준점도 63 으로 줄었다
        assertArrayEquals(new int[]{256, 256, 127, 127}, pic(127, 127, 63, 63, 256, 256).box(1f));
        assertArrayEquals(new int[]{128, 128, 63, 63}, pic(127, 127, 63, 63, 256, 256).box(0.5f));
    }

    @Test
    void 모르는_배율은_1_이고_기준점은_그림_안으로_당긴다() {
        assertArrayEquals(new int[]{4, 4, 3, 3}, pic(4, 4, 3, 3, 4, 4).box(0f));
        assertArrayEquals(new int[]{1, 1, 0, 0}, pic(2, 2, 1, 1, 2, 2).box(0.3f));
        assertArrayEquals(new int[]{0, 0, 0, 0}, pic(0, 0, 0, 0, 0, 0).box(1f), "그림 없음 (숨김)");
    }
}
