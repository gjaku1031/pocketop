package io.github.gjaku1031.pocketop.shellinput;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 본 고리의 지킴 (ADR-0037 결정 4): 장치를 쥔 채 고리가 서면 프로세스를 끝낼 때를 가린다 */
class LoopGuardTest {
    private boolean holding;
    private final LoopGuard guard = new LoopGuard(() -> holding, 0);

    @Test void 쥔_채_박자가_끊기면_선_것이다() {
        holding = true;
        guard.beat(1_000);
        assertFalse(guard.stalled(1_000 + LoopGuard.STALL_NS), "딱 그만큼은 기다린다");
        assertTrue(guard.stalled(1_001 + LoopGuard.STALL_NS));
        guard.beat(2_000 + LoopGuard.STALL_NS);
        assertFalse(guard.stalled(3_000 + LoopGuard.STALL_NS), "박자가 오면 되돌아간다");
    }

    @Test void 쥔_것이_없으면_박자가_없어도_선_것이_아니다() {
        guard.beat(0);
        assertFalse(guard.stalled(1_000 * LoopGuard.STALL_NS), "고리는 깨울 일이 올 때까지 잔다");
    }

    @Test void 오래_자다_깨어_쥐는_일을_하다_서면_잡는다() {
        long woke = 1_000 * LoopGuard.STALL_NS;
        guard.beat(woke);
        holding = true;
        assertFalse(guard.stalled(woke + 1), "깬 때부터 잰다: 잔 시간을 선 시간으로 치지 않는다");
        assertTrue(guard.stalled(woke + LoopGuard.STALL_NS + 1));
    }

    @Test void 앱의_침묵_시한보다_길다() {
        assertTrue(LoopGuard.STALL_NS > InputRelay.SILENCE_NS);
    }
}
