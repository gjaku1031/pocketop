package io.github.gjaku1031.pocketop.command;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 폰 허용 창의 쏟아짐 막기 (리뷰 R2) */
class ApprovalLimitTest {
    long now = 1_000;
    final ApprovalLimit limit = new ApprovalLimit(() -> now);

    @Test void 한_번에_하나만_기다린다() {
        assertNull(limit.take("초기화"));
        String busy = limit.take("초기화");
        assertNotNull(busy);
        assertTrue(busy.contains("‘초기화’의 허용을 기다리는 중"), busy);
        limit.done(true);
        assertNull(limit.take("초기화"));
        limit.done(null);
        assertNull(limit.take("초기화"), "묻다 끊긴 것은 자리만 놓는다");
        limit.done(null);
    }

    @Test void 잇단_거절_뒤에는_잠깐_묻지_않고_허용하면_다시_센다() {
        for (int i = 0; i < ApprovalLimit.DENIALS - 1; i++) { assertNull(limit.take("초기화")); limit.done(false); }
        assertNull(limit.take("초기화"));
        limit.done(true);   // 허용하면 처음부터
        for (int i = 0; i < ApprovalLimit.DENIALS; i++) { assertNull(limit.take("초기화")); limit.done(false); }
        String paused = limit.take("초기화");
        assertNotNull(paused);
        assertTrue(paused.contains("60초"), paused);
        now += ApprovalLimit.PAUSE_MS - 1;
        assertNotNull(limit.take("초기화"));
        now += 1;
        assertNull(limit.take("초기화"));
    }
}
