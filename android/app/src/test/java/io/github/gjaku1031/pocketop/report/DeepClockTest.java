package io.github.gjaku1031.pocketop.report;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

/** 깊은 진단은 켠 지 10분이면 꺼진다 (#29) */
class DeepClockTest {
    private final Map<String, Long> stored = new HashMap<>();
    private long now = 5_000;
    private int boot = 7;

    /** 새 프로세스: 남는 것은 저장한 값뿐이다 */
    private DeepClock process() {
        return new DeepClock(new DeepClock.Store() {
            @Override public long get(String key) { return stored.getOrDefault(key, 0L); }
            @Override public void put(int b, long until) { stored.put(DeepClock.BOOT, (long) b); stored.put(DeepClock.UNTIL, until); }
            @Override public void clear() { stored.clear(); }
        }, new DeepClock.Phone() {
            @Override public long elapsedMs() { return now; }
            @Override public int boot() { return boot; }
        });
    }

    @Test void 십분_뒤_꺼진다() {
        DeepClock c = process();
        assertEquals(0, c.leftMs());
        c.start();
        now += DeepClock.LENGTH_MS - 1;
        assertEquals(1, c.leftMs());
        now++;
        assertEquals(0, c.leftMs());
    }

    @Test void 앱이_죽었다_살아나도_시간이_이어진다() {
        process().start();
        now += 4 * 60_000;
        assertEquals(6 * 60_000, process().leftMs());
        now += 6 * 60_000;
        assertEquals(0, process().leftMs());
    }

    @Test void 켜진_채_또_켜도_늘어나지_않는다() {
        DeepClock c = process();
        c.start();
        now += 60_000;
        c.start();
        assertEquals(9 * 60_000, c.leftMs());
    }

    @Test void 폰을_다시_켜면_꺼진_것이다() {
        process().start();
        boot++;
        now = 1_000;
        assertEquals(0, process().leftMs());
        process().start();
        assertEquals(DeepClock.LENGTH_MS, process().leftMs());
    }

    @Test void 끄면_바로_꺼진다() {
        DeepClock c = process();
        c.start();
        c.stop();
        assertEquals(0, c.leftMs());
    }
}
