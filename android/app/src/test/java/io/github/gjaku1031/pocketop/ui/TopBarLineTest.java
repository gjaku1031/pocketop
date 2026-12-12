package io.github.gjaku1031.pocketop.ui;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.connect.MachineStats;
import io.github.gjaku1031.pocketop.connect.MachineStatsTest;

import io.github.gjaku1031.pocketop.usage.ClaudeUsage;

import java.util.List;

import org.junit.jupiter.api.Test;

import java.util.TimeZone;

/** 모니터 상단 바 한 줄의 값 (#334, ADR-0029 결정 3, #372): 오른쪽의 머신 칩, Claude 사용량(5h·7d) 칩, 시계 */
class TopBarLineTest {
    private static ClaudeUsage usage(boolean failed, ClaudeUsage.Limit... ls) { return new ClaudeUsage(List.of(ls), 0, 0, "ok", 0, failed); }

    @Test
    void Claude_의_5h_7d_만_막대로_보이고_다른_한도는_뺀다() {
        ClaudeUsage u = usage(false,
                new ClaudeUsage.Limit("claude", "5h", 41.6, -1),
                new ClaudeUsage.Limit("claude", "Fable 7d", 90, -1),
                new ClaudeUsage.Limit("other", "5h", 12, -1),
                new ClaudeUsage.Limit("claude", "7d", 18.2, -1));
        TopBarMeter m = TopBarLine.usage(u);
        assertEquals("5h 42% 7d 18%", m.toString());
        assertEquals(41.6, m.gauges.get(0).pct, 0);
        assertNull(m.note);
        assertTrue(m.claude, "Claude 칩: 마스코트·주황 막대");
    }

    @Test
    void 받지_못했으면_없음_실패한_폴링은_옛_값에_물음표() {
        assertNull(TopBarLine.usage(null));
        assertNull(TopBarLine.usage(usage(false, new ClaudeUsage.Limit("other", "5h", 1, -1))));
        assertEquals("5h 42% ?", TopBarLine.usage(usage(true, new ClaudeUsage.Limit("claude", "5h", 42, -1))).toString());
        // 토큰을 갱신하지 못함(tools/usage "expired")·로그인 없음("no-token"): 값이 없어도 알린다 (노랑)
        TopBarMeter login = TopBarLine.usage(new ClaudeUsage(List.of(), 0, -1, "expired", 0, false));
        assertEquals("로그인 필요", login.toString());
        assertTrue(login.warn);
        assertEquals("로그인 필요", TopBarLine.usage(new ClaudeUsage(List.of(), 0, -1, "no-token", 0, false)).toString());
        assertEquals("5h 42% 로그인 필요", TopBarLine.usage(new ClaudeUsage(List.of(new ClaudeUsage.Limit("claude", "5h", 42, -1)), 0, 0, "expired", 0, false)).toString());
        assertNull(TopBarLine.usage(new ClaudeUsage(List.of(), 0, -1, "URLError", 0, false)), "다른 실패는 조용히");
    }

    @Test
    void 머신_칩은_붙은_머신이_있을_때만_CPU_RAM() {
        assertNull(TopBarLine.machine(null, null, false), "로컬 셸·로컬 herdr: 숨김");
        assertEquals("dev CPU — RAM —", TopBarLine.machine("dev", null, false).toString(), "값이 오기 전엔 빈 막대");
        MachineStats s = MachineStats.parse(MachineStatsTest.SAMPLE);
        assertEquals("dev CPU 20% RAM 41% ?", TopBarLine.machine("dev", s, true).toString());
    }

    @Test
    void 막대_색은_60_85_에서_넘어간다() {
        assertEquals(0, TopBarMeter.level(Double.NaN));
        assertEquals(0, TopBarMeter.level(59.9));
        assertEquals(1, TopBarMeter.level(60));
        assertEquals(1, TopBarMeter.level(84.9));
        assertEquals(2, TopBarMeter.level(85));
        assertEquals(2, TopBarMeter.level(120));
    }

    /** 기기의 시간대가 id 인 동안 */
    private static void in(String id, Runnable r) {
        TimeZone was = TimeZone.getDefault();
        TimeZone.setDefault(TimeZone.getTimeZone(id));
        try { r.run(); } finally { TimeZone.setDefault(was); }
    }

    @Test
    void 시계는_기기의_시간대로_월_일_24시간_요일() {
        in("Asia/Seoul", () -> {
            assertEquals("12.05 20:10 (토)", TopBarLine.clock(1796469000000L));   // 2026-12-05 11:10 UTC
            assertEquals("01.05 00:05 (월)", TopBarLine.clock(1767539100000L));   // 2026-01-04 15:05 UTC = 서울 01-05 00:05
            assertEquals("20:10:00", TopBarLine.time(1796469000000L));
        });
        in("America/New_York", () -> {
            assertEquals("12.05 06:10 (토)", TopBarLine.clock(1796469000000L));
            assertEquals("06:10:00", TopBarLine.time(1796469000000L));
        });
        in("Asia/Kolkata", () -> assertEquals("12.05 16:40 (토)", TopBarLine.clock(1796469000000L), "30분 단위 시간대"));
    }

    /** 뉴욕의 여름 시간: 2026-03-08 07:00 UTC 에 시작, 2026-11-01 06:00 UTC 에 끝 */
    private static final long SUMMER = 1772953200000L, WINTER = 1793512800000L;

    @Test
    void 여름_시간이_바뀌는_분에_맞춘다() {
        in("America/New_York", () -> {
            assertEquals("03.08 01:59 (일)", TopBarLine.clock(SUMMER - 60_000));
            assertEquals("03.08 03:00 (일)", TopBarLine.clock(SUMMER));
            assertEquals("11.01 01:59 (일)", TopBarLine.clock(WINTER - 60_000));
            assertEquals("11.01 01:00 (일)", TopBarLine.clock(WINTER));
        });
    }

    @Test
    void 데스크탑에는_지금_차이와_다음에_바뀌는_때를_준다() {
        long h = 3_600_000;
        in("America/New_York", () -> {
            assertArrayEquals(new long[]{-5 * h, SUMMER, -4 * h}, TopBarLine.zone(SUMMER - 1));
            assertArrayEquals(new long[]{-4 * h, WINTER, -5 * h}, TopBarLine.zone(SUMMER));
        });
        in("Asia/Seoul", () -> assertArrayEquals(new long[]{9 * h, 0, 9 * h}, TopBarLine.zone(SUMMER), "여름 시간이 없는 곳"));
    }
}
