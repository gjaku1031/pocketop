package io.github.gjaku1031.pocketop.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** 게스트에 알릴 주사율은 모니터가 지금 도는 것 (#181, F-26) */
class OutputRefreshTest {

    @Test
    void 모드_목록에_120이_있어도_60으로_도는_모니터는_게스트에_60을_알린다() {
        // 11-29 실측: DELL S2725DC 는 모드 목록에 120·144 가 있지만 삼성이 60 에 묶는다 (F-01). 앱이 넘긴 값은 120.00001
        OutputRefresh r = new OutputRefresh(120.00001f, 60f);
        assertEquals(60f, r.guestHz);
        // 요청과 모니터 시계의 출발점은 그대로 바라는 주사율
        assertEquals(120.00001f, r.wantedHz);
    }

    @Test
    void 모니터가_바라는_주사율로_돌면_둘이_같다() {
        OutputRefresh r = new OutputRefresh(120f, 120f);
        assertEquals(120f, r.guestHz);
        assertEquals(120f, r.wantedHz);
    }

    @Test
    void 도는_주사율을_모르면_바라는_것으로_채우지_않고_60() {
        assertEquals(60f, new OutputRefresh(120f, 0f).guestHz);
        assertEquals(60f, new OutputRefresh(120f, -1f).guestHz);
        assertEquals(60f, OutputRefresh.guest(0f));
    }

    @Test
    void 바라는_주사율을_모르면_60() {
        assertEquals(60f, new OutputRefresh(0f, 59.94f).wantedHz);
        assertEquals(59.94f, new OutputRefresh(0f, 59.94f).guestHz);
    }
}
