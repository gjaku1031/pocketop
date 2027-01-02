package io.github.gjaku1031.pocketop.vm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class RoomAskTest {
    private static final long MIN = 60_000;
    private final RoomAsk ask = new RoomAsk();

    private void ask(long now, int gained) {
        ask.asked(now);
        ask.answered(gained);
    }

    @Test void 넉넉하면_부탁하지_않고_처음은_바로() {
        assertFalse(ask.due(RoomAsk.SOON_MB, 0));
        assertTrue(ask.due(RoomAsk.SOON_MB - 1, 0));
    }

    @Test void 급하지_않으면_오래_쉬고_급하면_곧_다시_한다() {
        ask(0, 900);
        assertFalse(ask.due(RoomAsk.URGENT_MB, 29 * MIN));
        assertTrue(ask.due(RoomAsk.URGENT_MB, 30 * MIN));
        assertFalse(ask.due(RoomAsk.URGENT_MB - 1, 2 * MIN - 1));
        assertTrue(ask.due(RoomAsk.URGENT_MB - 1, 2 * MIN));
    }

    @Test void 들지_않으면_사이를_늘리고_들으면_되돌린다() {
        long gap = 2 * MIN, now = 0;
        for (int i = 0; i < 8; i++) {
            ask(now, i % 2 == 0 ? 10 : -1);
            gap = Math.min(RoomAsk.GAP_MS, gap * 2);
            assertFalse(ask.due(1600, now + gap - 1));
            assertTrue(ask.due(1600, now += gap));
        }
        ask(now, RoomAsk.MEANT_MB);
        assertTrue(ask.due(1600, now + 2 * MIN));
    }

    @Test void 급하지_않을_때도_들지_않으면_2시간까지_늘린다() {
        long now = 0;
        for (long gap : new long[] {60 * MIN, 120 * MIN, 120 * MIN}) {
            ask(now, RoomAsk.MEANT_MB - 1);
            assertFalse(ask.due(RoomAsk.URGENT_MB, now + gap - 1));
            assertTrue(ask.due(RoomAsk.URGENT_MB, now += gap));
        }
        assertFalse(ask.due(RoomAsk.SOON_MB + RoomAsk.MEANT_MB - 1, now), "언저리에서 오르내리는 것은 넉넉해진 것이 아니다");
        ask(now, 0);
        assertFalse(ask.due(RoomAsk.URGENT_MB, now + 119 * MIN));
        ask.due(RoomAsk.SOON_MB + RoomAsk.MEANT_MB, now);
        assertTrue(ask.due(RoomAsk.URGENT_MB, now + 30 * MIN), "넉넉해진 것을 봤으면 다시 30분이다");
    }

    @Test void 정리하지_못했으면_5분_뒤_다시_하고_사이는_늘리지_않는다() {
        for (int undone : new int[] {-1, RoomAsk.NOT_YET}) {
            ask(0, undone);
            assertFalse(ask.due(RoomAsk.URGENT_MB, 5 * MIN - 1));
            assertTrue(ask.due(RoomAsk.URGENT_MB, 5 * MIN));
        }
        ask(0, 0);
        assertTrue(ask.due(RoomAsk.URGENT_MB, 60 * MIN));
    }

    @Test void 방금_정리해_하지_않은_것은_헛일로_세지_않는다() {
        assertEquals(io.github.gjaku1031.pocketop.memory.MemoryKeeper.NOT_YET, RoomAsk.NOT_YET);
        ask(0, RoomAsk.NOT_YET);
        assertTrue(ask.due(1600, 2 * MIN));
    }

    @Test void 선들은_정리_스왑_그림_끄기_차례다() {
        assertTrue(RoomAsk.SOON_MB > RoomAsk.URGENT_MB && RoomAsk.URGENT_MB > SwapPlan.STOP_MB);
        assertTrue(SwapPlan.STOP_MB > GpuRoom.STOP_MB && GpuRoom.STOP_MB > VmEngine.LOW_MB);
        assertTrue(GpuRoom.OWN_STOP_MB > GpuRoom.OWN_LEAST_MB && GpuRoom.OWN_LEAST_MB > VmEngine.LOW_MB);
        assertEquals(1536, VmEngine.LOW_MB);
    }
}
