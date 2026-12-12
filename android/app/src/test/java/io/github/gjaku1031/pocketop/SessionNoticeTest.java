package io.github.gjaku1031.pocketop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 상시 알림의 글 (#24) */
class SessionNoticeTest {
    private static final SessionNotice IDLE = SessionNotice.of(false, null, "", 0, 0, null, false, true, null);

    @Test void 까는_동안은_단계와_몇_퍼센트인지() {
        assertEquals(new SessionNotice("우분투 설치", "우분투 받는 중", 42), SessionNotice.of(true, "우분투 설치", "우분투 받는 중", 42, 100, null, false, true, null));
        assertEquals(SessionNotice.UNKNOWN, SessionNotice.of(true, "우분투 설치", "고치는 중", 7, 0, null, false, true, null).percent());
        assertEquals(100, SessionNotice.of(true, "우분투 설치", "x", 120, 100, null, false, true, null).percent());
    }

    @Test void 앱을_나간_사이_끝났으면_볼_때까지_결과를_남긴다() {
        assertEquals("끝났어요", SessionNotice.of(false, "우분투 설치", "", 0, 0, null, true, false, null).text());
        assertTrue(SessionNotice.of(false, "우분투 설치", "", 0, 0, "자리가 모자라요", false, false, null).text().contains("자리가 모자라요"));
        assertEquals(IDLE, SessionNotice.of(false, "우분투 설치", "", 0, 0, null, true, true, null));
        assertEquals(IDLE, SessionNotice.of(false, "우분투 설치", "", 0, 0, "자리가 모자라요", false, true, null));
    }

    @Test void 우분투_일이_없으면_키보드와_마우스가_가는_곳() {
        String input = "키보드·마우스: 모니터";
        assertEquals(input, SessionNotice.of(false, null, "", 0, 0, null, false, true, input).text());
        assertEquals(IDLE.title(), SessionNotice.of(false, null, "", 0, 0, null, false, true, input).title());
        assertEquals("받는 중", SessionNotice.of(true, "우분투 설치", "받는 중", 1, 2, null, false, true, input).text(), "까는 동안은 진행이 먼저");
        assertEquals("끝났어요", SessionNotice.of(false, "우분투 설치", "", 0, 0, null, true, false, input).text(), "못 본 결과도");
    }
}
