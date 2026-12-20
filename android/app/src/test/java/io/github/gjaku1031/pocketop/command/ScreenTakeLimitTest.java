package io.github.gjaku1031.pocketop.command;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

/** 화면을 빼앗는 명령의 되풀이 한도: 창 안에서 MAX 번, 넘으면 PAUSE_MS 동안 받지 않는다 (보안 리뷰 cmd-more R2) */
class ScreenTakeLimitTest {
    long now = 1_000;
    final ScreenTakeLimit limit = new ScreenTakeLimit(() -> now);

    @Test void 창_안에서_한도까지_받고_넘으면_쉰다() {
        for (int i = 0; i < ScreenTakeLimit.MAX; i++) assertNull(limit.take(), "번째 " + i);
        assertNotNull(limit.take());
        now += ScreenTakeLimit.PAUSE_MS - 1;
        assertNotNull(limit.take(), "쉬는 동안");
        now += 1;
        assertNull(limit.take(), "쉰 뒤");
    }

    @Test void 창이_지나면_다시_센다() {
        for (int i = 0; i < ScreenTakeLimit.MAX; i++) { assertNull(limit.take()); now += ScreenTakeLimit.WINDOW_MS / ScreenTakeLimit.MAX; }
        assertNull(limit.take(), "처음 것이 창 밖으로 나갔다");
    }
}
