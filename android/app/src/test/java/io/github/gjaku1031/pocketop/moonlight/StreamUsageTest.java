package io.github.gjaku1031.pocketop.moonlight;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 폰 사용량 패널(#283)의 문라이트 수: 어림 지연 */
class StreamUsageTest {
    @Test
    void 어림_지연은_PC_처리_더하기_왕복의_절반_더하기_폰_안() {
        assertEquals(2.8f + 2 + 18, new StreamUsage(60, 0, 4, 2.8f, 18).latencyMs(), 0.001);
        assertEquals(2 + 18, new StreamUsage(60, 0, 4, Float.NaN, 18).latencyMs(), 0.001, "PC 처리를 모르면 0 으로");
        assertTrue(Float.isNaN(new StreamUsage(60, 0, Float.NaN, 2.8f, 18).latencyMs()), "망을 모르면 모른다");
        assertTrue(Float.isNaN(new StreamUsage(60, 0, 4, 2.8f, Float.NaN).latencyMs()));
    }
}
