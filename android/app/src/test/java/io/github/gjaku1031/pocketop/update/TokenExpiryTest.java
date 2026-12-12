package io.github.gjaku1031.pocketop.update;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

import java.time.Instant;

/** GitHub 응답 머리 github-authentication-token-expiration 을 읽는다 (fine-grained 토큰만 준다, ADR-0013) */
class TokenExpiryTest {
    private static final Instant NOW = Instant.parse("2026-11-27T12:00:00Z");

    @Test
    void UTC_로_적힌_만료_시각을_읽는다() {
        assertEquals(Instant.parse("2026-12-27T10:00:00Z"), TokenExpiry.parse("2026-12-27 10:00:00 UTC"));
    }

    @Test
    void 시차로_적힌_만료_시각도_읽는다() {
        assertEquals(Instant.parse("2026-12-27T01:00:00Z"), TokenExpiry.parse("2026-12-27 10:00:00 +0900"));
    }

    @Test
    void 머리가_없거나_모양이_다르면_모름() {
        assertNull(TokenExpiry.parse(null));
        assertNull(TokenExpiry.parse("never"));
    }

    @Test
    void 남은_날은_다_채운_날만_센다() {
        // 6일 22시간 남음 → 6일
        assertEquals(6, TokenExpiry.daysLeft(Instant.parse("2026-12-04T10:00:00Z"), NOW));
        // 한 시간 전에 지남 → 0 이 아니라 0 아래 (0 은 "오늘 안에 만료")
        assertEquals(-1, TokenExpiry.daysLeft(Instant.parse("2026-11-27T11:00:00Z"), NOW));
    }
}
