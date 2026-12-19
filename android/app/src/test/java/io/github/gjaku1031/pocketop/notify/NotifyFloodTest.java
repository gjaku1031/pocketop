package io.github.gjaku1031.pocketop.notify;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** 알림 쏟아짐: 1분에 다섯은 저마다, 서른까지 묶음, 그 뒤 거절 */
class NotifyFloodTest {
    long now = 1_000_000;
    final NotifyFlood f = new NotifyFlood(() -> now);

    @Test void 다섯까지_띄우고_서른까지_묶고_그_뒤_거절() {
        for (int i = 0; i < NotifyFlood.SHOWN; i++) assertEquals(NotifyFlood.Decision.SHOW, f.next());
        for (int i = NotifyFlood.SHOWN; i < NotifyFlood.FOLDED; i++) assertEquals(NotifyFlood.Decision.FOLD, f.next());
        assertEquals(NotifyFlood.FOLDED - NotifyFlood.SHOWN, f.folded());
        assertEquals(NotifyFlood.Decision.REFUSE, f.next());
        assertEquals(60, f.waitSeconds());
        now += 30_000;
        assertEquals(30, f.waitSeconds());
        now += 30_000;
        assertEquals(NotifyFlood.Decision.SHOW, f.next(), "창이 지나면 다시 띄운다");
    }

    @Test void 띄엄띄엄_오면_늘_띄운다() {
        for (int i = 0; i < 100; i++) {
            assertEquals(NotifyFlood.Decision.SHOW, f.next());
            now += 13_000;
        }
    }
}
