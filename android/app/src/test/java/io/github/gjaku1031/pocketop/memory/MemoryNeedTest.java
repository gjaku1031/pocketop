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
        need.trimmed(2_000, 0);
        assertEquals(30, need.restMin(0));
        assertEquals(Look.RESTING, need.look(1_000, LINE, 30 * MIN - 1));
        assertEquals(Look.ENOUGH, need.look(4_000, LINE, 10 * MIN));
        assertEquals(Look.TRIM, need.look(1_000, LINE, 30 * MIN));
    }

    @Test void 늘었으면_아직_모자라도_30분만_쉰다() {
        // 8GB 폰: 정리마다 400 → 1100MB 를 얻지만 기준선 1250MB 에는 못 미친다
        for (long now = 0; now <= 480 * MIN; now += 30 * MIN) {
            assertEquals(Look.TRIM, need.look(400, 1_250, now));
            need.trimmed(700, now);
            assertEquals(Look.RESTING, need.look(1_100, 1_250, now + MIN));
        }
    }

    @Test void 정리해도_늘지_않으면_쉬는_시간이_두_배씩_2시간까지() {
        long now = 0;
        for (long min : new long[]{60, 120, 120}) {
            need.trimmed(MemoryNeed.MEANT_MB - 1, now);
            assertEquals(min, need.restMin(now));
            now += min * MIN;
            assertEquals(Look.TRIM, need.look(1_000, LINE, now));
        }
        need.trimmed(MemoryNeed.MEANT_MB, now);
        assertEquals(30, need.restMin(now), "정리가 들으면 처음으로");
    }

    @Test void 넉넉해진_것을_보면_늘어난_쉬는_시간을_버린다() {
        need.trimmed(0, 0);
        need.trimmed(0, 60 * MIN);   // 180분까지 쉰다
        assertEquals(Look.RESTING, need.look(1_500, LINE, 64 * MIN));
        assertEquals(Look.ENOUGH, need.look(LINE + MemoryNeed.MEANT_MB - 1, LINE, 65 * MIN), "기준선 언저리에서 오르내리는 것은 세지 않는다");
        assertEquals(Look.RESTING, need.look(1_500, LINE, 95 * MIN));
        assertEquals(Look.ENOUGH, need.look(6_000, LINE, 96 * MIN));
        assertEquals(Look.TRIM, need.look(1_500, LINE, 97 * MIN));
        need.trimmed(0, 97 * MIN);
        assertEquals(60, need.restMin(97 * MIN), "처음부터 다시 센다");
        assertEquals(Look.ENOUGH, need.look(6_000, LINE, 100 * MIN));
        assertEquals(Look.RESTING, need.look(1_500, LINE, 127 * MIN - 1), "그래도 마지막 정리에서 30분은 쉰다");
        assertEquals(Look.TRIM, need.look(1_500, LINE, 127 * MIN));
    }

    @Test void 못_했으면_5분만_쉬고_정리한_것으로_치지_않는다() {
        need.failed(0);
        assertEquals(5, need.restMin(0));
        need.failed(5 * MIN);
        assertEquals(Look.TRIM, need.look(1_000, LINE, 10 * MIN));
        need.trimmed(0, 10 * MIN);
        assertEquals(60, need.restMin(10 * MIN), "못 한 것은 횟수에 들지 않는다");
    }

    private static MemoryHost host(long spare, boolean clearing) {
        return new MemoryHost() {
            @Override public long spareMb() { return spare; }
            @Override public boolean clearing() { return clearing; }
        };
    }

    @Test void 판이_더_남기라면_기준선이_올라가고_내리지는_못한다() {
        assertEquals(LINE, MemoryNeed.lineMb(LINE, MemoryHost.NONE));
        assertEquals(3_072, MemoryNeed.lineMb(LINE, host(3_072, false)));
        assertEquals(LINE, MemoryNeed.lineMb(LINE, host(1_000, false)));
    }

    @Test void 다른_기능이_끄고_있으면_정리하지_않고_끝나면_바로_한다() {
        assertEquals(Look.ELSEWHERE, MemoryNeed.with(need.look(1_000, LINE, 0), host(0, true)));
        assertEquals(Look.TRIM, MemoryNeed.with(need.look(1_000, LINE, MIN), host(0, false)), "쉬는 시간이 생기지 않았다");
        assertEquals(Look.ENOUGH, MemoryNeed.with(need.look(4_000, LINE, 0), host(0, true)));
    }

    @Test void 로그_한_줄에_남은_양과_기준이_있다() {
        String s = MemoryKeeper.seen(Look.ENOUGH, 4_000, LINE, 216, 0);
        assertEquals("남은 메모리 4000MB, 기준 1938MB (안드로이드의 선 216MB): 넉넉해 정리하지 않음", s);
        assertTrue(MemoryKeeper.seen(Look.RESTING, 1_000, LINE, 216, 12).contains("12분 남음"));
    }
}
