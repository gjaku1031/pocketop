package io.github.gjaku1031.pocketop.appstop;

import static io.github.gjaku1031.pocketop.appstop.StopRule.Do.LEAVE;
import static io.github.gjaku1031.pocketop.appstop.StopRule.Do.NOTHING;
import static io.github.gjaku1031.pocketop.appstop.StopRule.Do.SQUEEZE;
import static io.github.gjaku1031.pocketop.appstop.StopRule.Do.STOP;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 앱 하나를 언제 또 끄나: 끝없이 끄지 않고, 사람이 쓰는 앱은 끄지 않는다 */
class StopRuleTest {
    private static final int BACK = 900, SERVICE = 200;
    private final StopRule r = new StopRule();

    @Test void 끝없이_다시_뜨는_앱은_몇_번_끄고_막고_둔다() {
        int stops = 0, squeezes = 0;
        long left = -1;
        for (long now = 0; now < 3_600_000; now += StopDesk.SCAN_MS) {
            StopRule.Do d = r.running(now, SERVICE);
            if (d == SQUEEZE) {
                squeezes++;
                r.squeezed();
            }
            if (d == STOP || d == SQUEEZE) {
                stops++;
                r.stopped(now);
            }
            if (d == LEAVE) left = now;
        }
        assertEquals(1, squeezes);
        assertEquals(StopRule.SQUEEZE_AFTER + StopRule.LEAVE_AFTER, stops);
        assertTrue(left > 0 && left < StopRule.WINDOW_MS, "10분 안에 그만둔다: " + left);
        assertTrue(r.isLeft());
    }

    @Test void 끈_뒤_틈이_두_배씩_늘어난다() {
        assertEquals(STOP, r.running(0, BACK));
        r.stopped(0);
        assertEquals(NOTHING, r.running(StopRule.GAP_MS - 1, BACK));
        assertEquals(STOP, r.running(StopRule.GAP_MS, BACK));
        r.stopped(StopRule.GAP_MS);
        assertEquals(NOTHING, r.running(3 * StopRule.GAP_MS - 1, BACK));
        assertEquals(STOP, r.running(3 * StopRule.GAP_MS, BACK));
    }

    @Test void 드물게_뜨는_앱은_막지_않고_계속_끈다() {
        for (int i = 0; i < 20; i++) {
            long now = i * StopRule.WINDOW_MS / 2;
            assertEquals(STOP, r.running(now, BACK), "" + i);
            r.stopped(now);
        }
    }

    @Test void 화면의_앱은_끄지_않고_떠난_뒤에_끈다() {
        long now = 0;
        for (int i = 0; i < 100; i++) assertEquals(NOTHING, r.running(now += 5_000, 0));
        assertEquals(NOTHING, r.running(now += 5_000, SERVICE), "떠났지만 일하는 중");
        assertEquals(STOP, r.running(now += 5_000, StopRule.GONE));
        r.stopped(now);
        // 사람이 여닫은 것은 스스로 뜬 횟수로 치지 않는다
        for (int i = 0; i < 10; i++) {
            r.absent();
            r.running(now += 5_000, 0);
            r.running(now += 5_000, 0);
            assertEquals(STOP, r.running(now += 5_000, BACK), "" + i);
            r.stopped(now);
        }
    }

    @Test void 방송을_받느라_잠깐_앞인_것은_연_것이_아니다() {
        assertEquals(NOTHING, r.running(0, 0));
        assertEquals(STOP, r.running(5_000, SERVICE));
    }
}
