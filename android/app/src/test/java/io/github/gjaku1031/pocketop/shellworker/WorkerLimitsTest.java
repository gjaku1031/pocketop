package io.github.gjaku1031.pocketop.shellworker;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 일마다 받는 횟수: 메모리 정리는 1분에 한 번 */
class WorkerLimitsTest {
    @Test void 메모리_정리를_잇달아_부르지_못한다() {
        WorkerLimits l = new WorkerLimits();
        assertTrue(l.allow(WorkerVerb.TRIM, 0));
        assertFalse(l.allow(WorkerVerb.TRIM, 1_000));
        assertFalse(l.allow(WorkerVerb.TRIM, 59_999));
        assertTrue(l.allow(WorkerVerb.TRIM, 60_000));
    }

    @Test void 일마다_따로_센다() {
        WorkerLimits l = new WorkerLimits();
        assertTrue(l.allow(WorkerVerb.TRIM, 0));
        assertTrue(l.allow(WorkerVerb.SCHEDULER, 0), "정리를 막아도 기준 화면은 된다");
    }

    @Test void 사용량은_패널의_2초_주기를_넉넉히_받고_그_이상은_막는다() {
        WorkerLimits l = new WorkerLimits();
        for (int i = 0; i < 30; i++) assertTrue(l.allow(WorkerVerb.USAGE, i * 2_000L));
        int more = 0;
        while (l.allow(WorkerVerb.USAGE, 59_000)) more++;
        assertTrue(more > 0 && more < 20, "창 안에 " + (30 + more) + "번");
    }

    @Test void 기준_화면_걸기도_한도가_있다() {
        WorkerLimits l = new WorkerLimits();
        int n = 0;
        while (l.allow(WorkerVerb.FORCE, 0)) n++;
        assertTrue(n == WorkerVerb.FORCE.perWindow);
    }
}
