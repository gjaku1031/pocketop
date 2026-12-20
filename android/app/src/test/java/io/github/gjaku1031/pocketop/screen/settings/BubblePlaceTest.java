package io.github.gjaku1031.pocketop.screen.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** ⓘ 말풍선의 자리: 칸 밖으로 나가지 않고, 빈 쪽에 뜨고, 꼬리는 ⓘ 를 가리킨다 */
class BubblePlaceTest {
    // 칸 1000×800, ⓘ 는 오른쪽 끝 (900..948), 꼬리 16, 가장자리 16
    private static BubblePlace at(int top, int h) { return BubblePlace.of(1000, 800, 900, top, 948, top + 48, 400, h, 16, 16); }

    @Test
    void 아래가_넉넉하면_아래에_뜬다() {
        BubblePlace p = at(100, 200);
        assertTrue(p.below());
        assertEquals(100 + 48 + 16, p.y());
        assertEquals(200, p.height());
    }

    @Test
    void 아래가_모자라면_위에_뜬다() {
        BubblePlace p = at(700, 200);
        assertFalse(p.below());
        assertEquals(700 - 16 - 200, p.y());
        assertEquals(200, p.height());
    }

    @Test
    void 위아래_다_모자라면_넓은_쪽에서_줄여_굴린다() {
        BubblePlace p = at(300, 1000);
        assertTrue(p.below());   // 아래 800-348-32=420, 위 300-32=268
        assertEquals(800 - 348 - 32, p.height());
        assertTrue(p.y() + p.height() <= 800 - 16);
    }

    @Test
    void 가로로_칸_안에_있고_꼬리는_설명_단추_가운데를_가리킨다() {
        BubblePlace p = at(100, 100);
        assertTrue(p.x() >= 16 && p.x() + 400 <= 1000 - 16);
        assertEquals(924, p.tailX());
        // 좁은 칸 (폰 세로): 풍선이 칸만큼 넓어도 왼쪽 가장자리를 지킨다
        BubblePlace narrow = BubblePlace.of(432, 800, 380, 100, 428, 148, 400, 100, 16, 16);
        assertEquals(16, narrow.x());
        assertTrue(narrow.tailX() <= 16 + 400 - 32);
    }
}
