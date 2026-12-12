package io.github.gjaku1031.pocketop.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 폰 타일의 긴 글이 타일 안에서 옆으로 흐르는 자리 (#448) */
class TileMarqueeTest {
    @Test
    void 안쪽_너비에_들어가는_글은_흐르지_않고_자리는_늘_0() {
        assertFalse(TileMarquee.flows(80, 100));
        assertFalse(TileMarquee.flows(100, 100), "꼭 맞는 글도 흐르지 않는다");
        for (long ms : new long[]{0, 500, 1_500, 10_000, 123_456})
            assertEquals(0f, TileMarquee.shift(80, 100, 50, ms), 0f);
    }

    // 넘치는 양 100px, 50px/s → 흐르는 데 2초
    private static final long P = TileMarquee.PAUSE_MS;

    @Test
    void 넘치는_글은_처음에_잠깐_멈췄다가_시간에_따라_왼쪽으로_흐른다() {
        assertTrue(TileMarquee.flows(200, 100));
        assertEquals(0f, TileMarquee.shift(200, 100, 50, 0), 0f);
        assertEquals(0f, TileMarquee.shift(200, 100, 50, P), 0f, "처음 멈춤 동안은 첫 글자부터 보인다");
        assertEquals(25f, TileMarquee.shift(200, 100, 50, P + 500), 0.01f);
        assertEquals(50f, TileMarquee.shift(200, 100, 50, P + 1_000), 0.01f);
    }

    @Test
    void 끝까지_흐르면_멈췄다가_처음으로_돌아와_되풀이한다() {
        assertEquals(100f, TileMarquee.shift(200, 100, 50, P + 2_000), 0.01f, "마지막 글자가 오른쪽 끝에 닿음");
        assertEquals(100f, TileMarquee.shift(200, 100, 50, P + 2_000 + P - 1), 0.01f, "끝 멈춤 동안은 그대로");
        long cycle = P + 2_000 + P;
        assertEquals(0f, TileMarquee.shift(200, 100, 50, cycle), 0f, "다시 처음부터");
        assertEquals(50f, TileMarquee.shift(200, 100, 50, cycle + P + 1_000), 0.01f, "두 번째 바퀴도 같다");
        assertEquals(50f, TileMarquee.shift(200, 100, 50, 7 * cycle + P + 1_000), 0.01f);
    }

    @Test
    void 다음에_자리가_바뀔_때까지_남은_시간은_흐르는_동안_0_멈춤_동안은_멈춤이_끝날_때까지() {
        assertEquals(-1, TileMarquee.waitMs(80, 100, 50, 700), "흐르지 않는 글은 다시 그릴 일이 없다");
        assertEquals(P, TileMarquee.waitMs(200, 100, 50, 0));
        assertEquals(P - 500, TileMarquee.waitMs(200, 100, 50, 500));
        assertEquals(0, TileMarquee.waitMs(200, 100, 50, P + 1_000), "흐르는 중이면 매 프레임");
        assertEquals(P, TileMarquee.waitMs(200, 100, 50, P + 2_000), "끝 멈춤이 막 시작");
        assertEquals(100, TileMarquee.waitMs(200, 100, 50, P + 2_000 + P - 100));
        long cycle = P + 2_000 + P;
        assertEquals(P - 200, TileMarquee.waitMs(200, 100, 50, cycle + 200), "두 번째 바퀴의 처음 멈춤");
    }

    @Test
    void 조금_넘치는_글은_줄여서_다_보이고_많이_넘치면_본디_크기로_흐른다() {
        assertEquals(1f, TileMarquee.scale(80, 100), 0f);
        assertEquals(0.8f, TileMarquee.scale(125, 100), 0.001f);
        assertEquals(1f, TileMarquee.scale(200, 100), 0f);
        assertEquals(1f, TileMarquee.scale(0, 100), 0f);
    }
}
