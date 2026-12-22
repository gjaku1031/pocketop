package io.github.gjaku1031.pocketop.panel;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** 진동의 표본에서 울림을 알아보기: 전화·알람은 되풀이해 떨고, 알림은 짧게 떨고 그친다 */
class BuzzTest {
    /** 켬·끔(ms)을 되풀이하는 진동을 20초 동안 본다. 울림이라고 안 때(ms), 아니면 -1 */
    private static long heard(long on, long off, int times) {
        Buzz b = new Buzz();
        for (long t = 0; t < 20_000; t += Buzz.SAMPLE_MS) {
            boolean vibrating = t / (on + off) < times && t % (on + off) < on;
            if (b.sample(vibrating)) return t;
        }
        return -1;
    }

    @Test void 되풀이해_떨면_몇_초_안에_안다() {
        for (long[] p : new long[][]{{1_000, 1_000}, {500, 1_000}, {2_000, 2_000}, {400, 600}, {10_000, 0}}) {
            long at = heard(p[0], p[1], 100);
            assertEquals(true, at >= 0 && at <= 6_000, p[0] + "/" + p[1] + " → " + at);
        }
    }

    @Test void 드문드문_떠는_것은_모른다() {
        // ADR-0080 의 남는 틈: 5초에 1.5초가 안 된다
        for (long[] p : new long[][]{{500, 2_000}, {250, 1_000}}) assertEquals(-1, heard(p[0], p[1], 100), p[0] + "/" + p[1]);
    }

    @Test void 알림_하나의_짧은_진동은_울림이_아니다() {
        assertEquals(-1, heard(300, 200, 2));
        assertEquals(-1, heard(800, 0, 1));
        assertEquals(-1, heard(50, 5_000, 100));
    }
}
