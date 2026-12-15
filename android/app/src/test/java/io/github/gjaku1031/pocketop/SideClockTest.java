package io.github.gjaku1031.pocketop;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Locale;
import java.util.TimeZone;

/** 폰 화면 오른쪽 칸 시계 글자 (#72) */
class SideClockTest {
    // 2026-11-27T20:49:00Z = 서울 2026-11-28 05:49 토요일
    private static final long SAT_0549 = 1795812540000L;

    private final TimeZone zone = TimeZone.getDefault();
    private final Locale locale = Locale.getDefault();

    @AfterEach void back() {
        TimeZone.setDefault(zone);
        Locale.setDefault(locale);
    }

    private static String at(String id, long ms) {
        TimeZone.setDefault(TimeZone.getTimeZone(id));
        return SideClock.format(ms);
    }

    @Test void 기기의_시간대로_한글_요일_상단_바와_같다() {
        assertEquals("11.28 05:49 (토)", at("Asia/Seoul", SAT_0549));
        assertEquals("11.27 12:49 (금)", at("America/Los_Angeles", SAT_0549), "켜 둔 채 시간대가 바뀌면 다음에 그릴 때 따라간다 (#61)");
        assertEquals("11.28 05:49 (토)", at("Asia/Seoul", SAT_0549), "되돌리면 다시 한국 시간");
    }

    @Test void 오후는_24시간제_한자리_달은_0을_채움() {
        // 2026-03-02T14:05:00Z = 서울 2026-03-02 23:05 월요일
        assertEquals("03.02 23:05 (월)", at("Asia/Seoul", 1772460300000L));
    }
}
