package io.github.gjaku1031.pocketop.memory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.memory.MemoryNeed.Look;

import org.junit.jupiter.api.Test;

/** 뒤 앱을 언제 정리하나: 기준선과 쉬는 시간 */
class MemoryNeedTest {
    private static final long LINE = 1_938, MIN = 60_000;
    private final MemoryNeed need = new MemoryNeed();

    @Test void 기준선은_폰의_램을_따르고_안드로이드의_선보다_한참_위다() {
        assertEquals(1_250, MemoryNeed.lineMb(7_500, 216));
        assertEquals(1_938, MemoryNeed.lineMb(11_631, 216));
        assertEquals(2_560, MemoryNeed.lineMb(15_400, 216));
        assertEquals(2_560, MemoryNeed.lineMb(23_000, 216), "큰 폰에서 더 비워 두지 않는다");
        assertEquals(3_000, MemoryNeed.lineMb(11_631, 1_500), "제조사가 선을 높인 폰");
    }

    @Test void 넉넉하면_처음에도_정리하지_않는다() {
        assertEquals(Look.ENOUGH, need.look(LINE, LINE, 0));
        assertEquals(Look.TRIM, need.look(LINE - 1, LINE, 0));
    }

    @Test void 정리해서_넉넉해졌어도_30분은_다시_하지_않는다() {
        need.trimmed(true, 0);
        assertEquals(30, need.restMin(0));
        assertEquals(Look.RESTING, need.look(1_000, LINE, 30 * MIN - 1));
        assertEquals(Look.ENOUGH, need.look(4_000, LINE, 10 * MIN));
        assertEquals(Look.TRIM, need.look(1_000, LINE, 30 * MIN));
    }

    @Test void 정리해도_모자라면_쉬는_시간이_두_배씩_2시간까지() {
        long now = 0;
        for (long min : new long[]{60, 120, 120}) {
            need.trimmed(false, now);
            assertEquals(min, need.restMin(now));
            now += min * MIN;
            assertEquals(Look.TRIM, need.look(1_000, LINE, now));
        }
        need.trimmed(true, now);
        assertEquals(30, need.restMin(now), "정리가 들으면 처음으로");
    }

    @Test void 셸이_없으면_30분_쉬고_늘리지_않는다() {
        need.failed(0);
        need.failed(30 * MIN);
        assertEquals(30, need.restMin(30 * MIN));
        assertEquals(0, need.restMin(60 * MIN));
    }

    @Test void 로그_한_줄에_남은_양과_기준이_있다() {
        String s = MemoryKeeper.seen(Look.ENOUGH, 4_000, LINE, 216, 0);
        assertEquals("남은 메모리 4000MB, 기준 1938MB (안드로이드의 선 216MB): 넉넉해 정리하지 않음", s);
        assertTrue(MemoryKeeper.seen(Look.RESTING, 1_000, LINE, 216, 12).contains("12분 남음"));
    }
}
