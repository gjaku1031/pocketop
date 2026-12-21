package io.github.gjaku1031.pocketop.widget;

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

    @Test void 기기의_시간대로_한글_요일() {
        assertEquals("11.28 05:49 (토)", at("Asia/Seoul", SAT_0549));
        assertEquals("11.27 12:49 (금)", at("America/Los_Angeles", SAT_0549), "켜 둔 채 시간대가 바뀌면 다음에 그릴 때 따라간다 (#61)");
        assertEquals("11.28 05:49 (토)", at("Asia/Seoul", SAT_0549), "되돌리면 다시 한국 시간");
    }

    /** 뉴욕의 여름 시간: 2026-03-08 07:00 UTC 에 시작, 2026-11-01 06:00 UTC 에 끝 */
    private static final long SUMMER = 1772953200000L, WINTER = 1793512800000L;

    @Test void 여름_시간이_바뀌는_분에_맞춘다() {
        assertEquals("03.08 01:59 (일)", at("America/New_York", SUMMER - 60_000));
        assertEquals("03.08 03:00 (일)", at("America/New_York", SUMMER));
        assertEquals("11.01 01:59 (일)", at("America/New_York", WINTER - 60_000));
        assertEquals("11.01 01:00 (일)", at("America/New_York", WINTER));
        assertEquals("12.05 16:40 (토)", at("Asia/Kolkata", 1796469000000L), "30분 단위 시간대");
    }

    @Test void 오후는_24시간제_한자리_달은_0을_채움() {
        // 2026-03-02T14:05:00Z = 서울 2026-03-02 23:05 월요일
        assertEquals("03.02 23:05 (월)", at("Asia/Seoul", 1772460300000L));
    }
}
