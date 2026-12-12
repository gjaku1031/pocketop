package io.github.gjaku1031.pocketop.usage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 상단 바 사용량의 해석·제공자 묶기·리셋·동기화 글자 (이슈 #35) */
class ClaudeUsageTest {
    private static final long NOW = 1_000_000;   // 서버 epoch 초

    /** 테스트용 decoder: 글자 대신 미리 만든 Map 을 돌려준다 */
    private static ClaudeUsage.Decoder returns(Map<String, Object> doc) { return json -> doc; }

    private static Map<String, Object> limit(String provider, String label, Object pct, Object resetsAt) {
        Map<String, Object> m = new HashMap<>();
        m.put("provider", provider);
        m.put("label", label);
        m.put("pct", pct);
        m.put("resets_at", resetsAt);
        return m;
    }

    private static Map<String, Object> doc(Object syncedAgo, String status, Object... limits) {
        Map<String, Object> d = new HashMap<>();
        d.put("now", NOW);
        d.put("limits", Arrays.asList(limits));
        d.put("synced_ago", syncedAgo);
        d.put("status", status);
        return d;
    }

    private static ClaudeUsage parse(long receivedMs, Map<String, Object> doc) throws Exception {
        return ClaudeUsage.parse("{}", receivedMs, returns(doc));
    }

    @Test
    void 빈_출력은_null() throws Exception {
        assertNull(ClaudeUsage.parse("", 0, returns(doc(0, "ok"))));
        assertNull(ClaudeUsage.parse("  \n", 0, returns(doc(0, "ok"))));
    }

    @Test
    void 제공자마다_한_줄로_묶는다() throws Exception {
        ClaudeUsage u = parse(0, doc(92L, "ok", limit("claude", "5h", 49.0, NOW + 4005),
                limit("other", "5h", 3.0, NOW + 900), limit("claude", "7d", 99.0, NOW + 97004), limit("other", "7d", 12.0, NOW + 9000)));
        List<ClaudeUsage.Provider> ps = u.providers();
        assertEquals(2, ps.size());
        assertEquals("claude", ps.get(0).name);
        assertEquals(Arrays.asList(new ClaudeUsage.Limit("claude", "5h", 49.0, NOW + 4005), new ClaudeUsage.Limit("claude", "7d", 99.0, NOW + 97004)), ps.get(0).limits);
        assertEquals("other", ps.get(1).name);
        assertEquals(2, ps.get(1).limits.size());
    }

    @Test
    void 모델별_주간_한도는_Claude_한도로_받는다() throws Exception {
        ClaudeUsage u = parse(0, doc(10L, "ok", limit("claude", "5h", 95.0, NOW + 100), limit("claude", "7d", 36.0, NOW + 200),
                limit("claude", "Fable 7d", 21.0, NOW + 3600)));
        assertEquals(1, u.providers().size());
        assertEquals(new ClaudeUsage.Limit("claude", "Fable 7d", 21.0, NOW + 3600), u.providers().get(0).limits.get(2));
        assertEquals("1h0m", u.resetAt(u.limits.get(2), 0));
    }

    @Test
    void 다른_제공자가_없으면_Claude_한_줄() throws Exception {
        ClaudeUsage u = parse(0, doc(92L, "ok", limit("claude", "5h", 43.0, NOW + 4005), limit("claude", "7d", 99.0, NOW + 97004)));
        assertEquals(1, u.providers().size());
    }

    @Test
    void 제공자_이름_사용률이_빠진_한도는_건너뛴다() throws Exception {
        ClaudeUsage u = parse(0, doc(null, null, limit("claude", "5h", null, NOW + 10), limit(null, "7d", 1.0, null),
                limit("claude", "", 1.0, null), limit("claude", "7d", 0.0, null)));
        assertEquals(Arrays.asList(new ClaudeUsage.Limit("claude", "7d", 0.0, -1)), u.limits);
        assertEquals("기록 없음", u.syncedAt(0));
    }

    @Test
    void 리셋_시각을_모르면_대시() throws Exception {
        ClaudeUsage u = parse(0, doc(0L, "ok", limit("claude", "7d", 0.0, null)));
        assertEquals("—", u.resetAt(u.limits.get(0), 0));
    }

    @Test
    void 같은_창이면_폴링마다_한도가_같다() throws Exception {
        Map<String, Object> first = doc(10L, "ok", limit("claude", "5h", 10.0, NOW + 3630));
        Map<String, Object> later = doc(40L, "ok", limit("claude", "5h", 10.0, NOW + 3630));
        later.put("now", NOW + 30);
        assertEquals(parse(0, first).limits, parse(30_000, later).limits);
    }

    @Test
    void 받은_뒤_흐른_시간만큼_리셋은_줄고_동기화는_늘어난다() throws Exception {
        ClaudeUsage u = parse(1_000, doc(30L, "ok", limit("claude", "5h", 10.0, NOW + 3630)));
        assertEquals("1h0m", u.resetAt(u.limits.get(0), 1_000));
        assertEquals("59m", u.resetAt(u.limits.get(0), 1_000 + 60_000));
        assertEquals("<1m", u.resetAt(u.limits.get(0), 1_000 + 4_000_000));
        assertEquals("1분 전", u.syncedAt(1_000 + 60_000));
    }

    @Test
    void 한도가_없어도_동기화_줄은_남는다() throws Exception {
        ClaudeUsage u = parse(0, doc(30L, "429"));
        assertEquals(0, u.providers().size());
        assertEquals("방금 · 429", u.syncedAt(0));
    }

    @Test
    void 음수_synced_ago_는_방금() throws Exception {
        assertEquals("방금", parse(0, doc(-40L, "ok")).syncedAt(0));
    }

    @Test
    void 실패하면_이전_값을_두고_동기화_줄에_실패와_묵은_시간() throws Exception {
        ClaudeUsage prev = parse(0, doc(30L, "ok", limit("claude", "5h", 10.0, NOW + 3630)));
        ClaudeUsage f = ClaudeUsage.failedAfter(prev, 120_000);
        assertTrue(f.failed);
        assertEquals(prev.limits, f.limits);
        assertEquals("실패 · 2분 전", f.syncedAt(120_000));
        assertSame(f, ClaudeUsage.failedAfter(f, 150_000));   // 계속 실패해도 묵은 시간은 처음 값 기준
    }

    @Test
    void 이전_값_없이_실패하면_실패만() {
        ClaudeUsage f = ClaudeUsage.failedAfter(null, 5_000);
        assertEquals(0, f.providers().size());
        assertEquals("실패", f.syncedAt(9_000));
    }

    @Test
    void now_가_없는_예전_출력은_resets_in_으로() throws Exception {
        Map<String, Object> d = doc(0L, "ok");
        d.remove("now");
        Map<String, Object> l = limit("claude", "5h", 1.0, null);
        l.put("resets_in", 3600L);
        d.put("limits", Arrays.asList(l));
        ClaudeUsage u = parse(0, d);
        assertEquals("1h0m", u.resetAt(u.limits.get(0), 0));
    }

    @ParameterizedTest
    @CsvSource({"-5, <1m", "30, <1m", "60, 1m", "3599, 59m", "3600, 1h0m", "4020, 1h7m", "86399, 23h59m", "93600, 1d2h"})
    void 남은_시간은_분_시간_일로_줄인다(long sec, String text) {
        assertEquals(text, ClaudeUsage.remaining(sec));
    }

    @ParameterizedTest
    @CsvSource({"-1, ok, 기록 없음", "12, ok, 방금", "125, ok, 2분 전",
            "7300, '', 2시간 전", "200000, ok, 2일 전", "90, 429, 1분 전 · 429",
            "90, URLError, 1분 전 · URLError"})
    void 동기화_글자(long ago, String status, String text) {
        assertEquals(text, ClaudeUsage.synced(ago, status));
    }
}
