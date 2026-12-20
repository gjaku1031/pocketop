package io.github.gjaku1031.pocketop.update;

import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Locale;

/**
 * 업데이트 토큰의 만료 시각. GitHub 이 fine-grained 토큰 응답마다 github-authentication-token-expiration 머리로 준다
 * (예: "2026-12-27 10:00:00 UTC"). 만료가 가까우면 타일에 표시한다 (ADR-0013).
 */
public final class TokenExpiry {
    /** 남은 날이 이만큼 이하면 타일에 알린다 */
    public static final int WARN_DAYS = 7;

    private static final DateTimeFormatter[] FORMATS = {
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss z", Locale.ROOT),   // ... UTC
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss Z", Locale.ROOT),   // ... +0900
    };

    private TokenExpiry() { }

    /**
     * 머리 값 {@code github-authentication-token-expiration} 을 읽는다.
     *
     * @param header "yyyy-MM-dd HH:mm:ss UTC" 나 "… +0900" 꼴. null 이어도 된다
     * @return 만료 시각. 없거나 모양이 다르면 null
     */
    public static Instant parse(String header) {
        if (header == null) return null;
        for (DateTimeFormatter f : FORMATS) {
            try { return ZonedDateTime.parse(header.trim(), f).toInstant(); }
            catch (DateTimeParseException ignored) { }
        }
        return null;
    }

    /**
     * 만료까지 다 채운 날 수 (내림).
     *
     * @param expiry 만료 시각
     * @param now    지금
     * @return 날 수. 하루가 안 남았으면 0, 이미 지났으면 0 보다 작다
     */
    public static long daysLeft(Instant expiry, Instant now) {
        return Math.floorDiv(Duration.between(now, expiry).toMillis(), Duration.ofDays(1).toMillis());
    }
}
