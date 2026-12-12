package io.github.gjaku1031.pocketop;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import java.util.Locale;
import java.util.TimeZone;

/** 폰 덱 오른쪽 칸 시계 글자 (#72) */
class SideClockTest {
    // 2026-11-27T20:49:00Z = 서울 2026-11-28 05:49 토요일
    private static final long SAT_0549 = 1795812540000L;

    @Test void 서울_시각과_한글_요일_상단_바와_같다() {
        assertEquals("11.28 05:49 (토)", SideClock.format(SAT_0549));
    }

    @Test void 오후는_24시간제_한자리_달은_0을_채움() {
        // 2026-03-02T14:05:00Z = 서울 2026-03-02 23:05 월요일
        assertEquals("03.02 23:05 (월)", SideClock.format(1772460300000L));
    }

    @Test void 폰_시간대와_언어가_달라도_같다() {
        TimeZone tz = TimeZone.getDefault();
        Locale loc = Locale.getDefault();
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("America/Los_Angeles"));
            Locale.setDefault(Locale.KOREA);
            assertEquals("11.28 05:49 (토)", SideClock.format(SAT_0549));
        } finally {
            TimeZone.setDefault(tz);
            Locale.setDefault(loc);
        }
    }
}
