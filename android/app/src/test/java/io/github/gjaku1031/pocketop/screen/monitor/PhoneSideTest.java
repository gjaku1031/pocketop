package io.github.gjaku1031.pocketop.screen.monitor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.screen.monitor.PhoneSide.Do;

import org.junit.jupiter.api.Test;

/** 모니터 쪽에서 열린 폰 화면을 옮기기와 포커스 되찾기: 오면 한 번, 끝없이 주고받지 않는다 */
class PhoneSideTest {
    private final PhoneSide side = new PhoneSide();

    @Test void 폰에_있으면_아무것도_하지_않는다() {
        assertEquals(Do.NOTHING, side.look(false, 0));
        assertEquals(Do.NOTHING, side.look(false, 1));
    }

    @Test void 모니터에_오면_한_번만_옮긴다() {
        assertEquals(Do.MOVE, side.look(true, 0));
        assertEquals(Do.NOTHING, side.look(true, 10));   // 옮겨지는 사이의 부름
        assertEquals(Do.NOTHING, side.look(false, 20));
        assertEquals(Do.MOVE, side.look(true, 5_000));   // 사람이 DeX 에서 다시 눌렀다
    }

    @Test void 안드로이드가_자꾸_돌려보내면_그만두고_알린다() {
        for (int i = 0; i < PhoneSide.LIMIT; i++) {
            assertEquals(Do.MOVE, side.look(true, i * 100));
            side.look(false, i * 100 + 50);
        }
        assertEquals(Do.TELL, side.look(true, 1_000));
        assertEquals(Do.NOTHING, side.look(true, 1_100));   // 알리는 것도 한 번
        side.look(false, 1_200);
        assertEquals(Do.MOVE, side.look(true, PhoneSide.WINDOW_MS * 2));
    }

    @Test void 닫힌_화면이_모니터에서_다시_열리면_새로_옮긴다() {
        assertEquals(Do.MOVE, side.look(true, 0));
        side.closed();
        assertEquals(Do.MOVE, side.look(true, 100));
    }

    @Test void 포커스_되찾기도_횟수를_넘지_않는다() {
        for (int i = 0; i < PhoneSide.LIMIT; i++) assertTrue(side.claim(i));
        assertFalse(side.claim(PhoneSide.LIMIT));
        assertTrue(side.claim(PhoneSide.WINDOW_MS + 100));
    }

    @Test void 화면을_닫을_때마다_잃어도_바로_되찾는다() {
        for (long t = 0; t < 30_000; t += 3_000) assertEquals(0, side.bring(t));
    }

    @Test void 되찾자마자_잃기를_되풀이하면_사이가_늘어난다() {
        long now = 0, last = 0;
        int calls = 0;
        for (; now < 600_000; now += 200) {   // 되찾으면 0.2초 만에 또 잃는다
            if (side.bring(now) > 0) continue;
            assertTrue(now - last <= PhoneSide.BRING_MAX_MS + 200);
            last = now;
            calls++;
        }
        assertTrue(calls < 20, "10분에 " + calls + "번");
        assertEquals(0, side.bring(last + PhoneSide.BRING_MAX_MS * 2));
        side.bring(last + PhoneSide.BRING_MAX_MS * 4);
        assertEquals(0, side.bring(last + PhoneSide.BRING_MAX_MS * 4 + PhoneSide.BRING_MS));   // 지킨 뒤에는 처음 사이로
    }
}
