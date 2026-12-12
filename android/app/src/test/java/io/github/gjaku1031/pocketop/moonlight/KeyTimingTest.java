package io.github.gjaku1031.pocketop.moonlight;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 키 지연 재기 (#325): 켠 동안만 적고, 요약은 사건→받음·받음→보냄의 중앙·최대 */
class KeyTimingTest {
    @Test
    void 꺼져_있으면_적지_않는다() {
        KeyTiming t = new KeyTiming();
        t.down(100, 101_000_000L, 101_500_000L, 1);
        assertTrue(t.report().contains("꺼짐"), t.report());
    }

    @Test
    void 켜면_사건에서_받음과_받음에서_보냄을_잰다() {
        KeyTiming t = new KeyTiming();
        t.setOn(true);
        t.down(100, 104_000_000L, 104_200_000L, 1);   // 사건 100ms, 받음 104ms (4ms), 보냄 0.2ms 뒤
        t.down(200, 210_000_000L, 210_600_000L, 2);   // 10ms, 0.6ms
        t.down(300, 306_000_000L, 306_400_000L, 3);   // 6ms, 0.4ms
        assertEquals("키 시각 3번 (켜짐): 사건→받음 중앙 6.0 · 최대 10.0 ms | 받음→보냄 중앙 0.40 · 최대 0.60 ms", t.report());
    }

    @Test
    void 다시_켜면_앞의_기록을_비운다() {
        KeyTiming t = new KeyTiming();
        t.setOn(true);
        t.down(100, 104_000_000L, 104_200_000L, 1);
        t.setOn(true);
        assertTrue(t.report().contains("아직 보낸 키 없음"), t.report());
    }
}
