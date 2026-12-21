package io.github.gjaku1031.pocketop.session;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.guest.GuestWork;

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
        assertEquals("완료", SessionNotice.of(false, "우분투 설치", "", 0, 0, null, true, false, null).text());
        assertTrue(SessionNotice.of(false, "우분투 설치", "", 0, 0, new GuestWork.Failure("우분투 설치", "자리가 모자라요"), false, false, null).text().contains("자리가 모자라요"));
        assertEquals(IDLE, SessionNotice.of(false, "우분투 설치", "", 0, 0, null, true, true, null));
        assertEquals(IDLE, SessionNotice.of(false, "우분투 설치", "", 0, 0, new GuestWork.Failure("우분투 설치", "자리가 모자라요"), false, true, null));
    }

    @Test void 우분투_일이_없으면_키보드와_마우스가_가는_곳() {
        String input = "키보드·마우스: 모니터";
        assertEquals(input, SessionNotice.of(false, null, "", 0, 0, null, false, true, input).text());
        assertEquals(IDLE.title(), SessionNotice.of(false, null, "", 0, 0, null, false, true, input).title());
        assertEquals("받는 중", SessionNotice.of(true, "우분투 설치", "받는 중", 1, 2, null, false, true, input).text(), "까는 동안은 진행이 먼저");
        assertEquals("완료", SessionNotice.of(false, "우분투 설치", "", 0, 0, null, true, false, input).text(), "못 본 결과도");
    }

    /** 백업이 안 됐다. 앞서 한 설치가 됐다고 적으면 안 된다 (#128) */
    @Test void 안_된_백업은_앞서_된_설치보다_먼저다() {
        GuestWork.Failure failed = new GuestWork.Failure("Pocketop 백업 가져오기", "자리가 모자라요");
        SessionNotice n = SessionNotice.of(false, "우분투 설치", "", 0, 0, failed, true, false, null);
        assertEquals(new SessionNotice("Pocketop 백업 가져오기", "완료할 수 없습니다: 자리가 모자라요", SessionNotice.NONE), n);
        assertEquals("Pocketop 백업 가져오기", SessionNotice.of(false, null, "", 0, 0, failed, false, false, null).title(), "설치를 한 적이 없어도");
    }

    /** 1초 안에 끝난 일은 알림을 고칠 때 이미 돌고 있지 않다 */
    @Test void 세션_서비스는_일이_시작될_때_바로_못_본_것으로_적는다() throws Exception {
        String s = java.nio.file.Files.readString(java.nio.file.Path.of("src/main/java/io/github/gjaku1031/pocketop/PocketopService.java"));
        assertTrue(s.contains("GuestWork.PROCESS.addObserver(workListener)") && s.contains("if (GuestWork.PROCESS.now() != null) seen = false;"));
    }
}
