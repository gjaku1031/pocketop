package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.gjaku1031.pocketop.guest.WineFinish.Plan;
import org.junit.jupiter.api.Test;

class WineFinishTest {
    @Test void 켜짐_표시는_있고_감싸개가_없을_때만_돌린다() {
        assertEquals(Plan.RUN, WineFinish.plan(true, false, false, true, 0));
        assertEquals(Plan.NONE, WineFinish.plan(false, false, false, true, 0), "Wine 이 꺼져 있다");
        assertEquals(Plan.NONE, WineFinish.plan(true, true, false, true, 0), "이미 마저 깔렸다");
    }

    @Test void 망이_없거나_다른_일이_돌면_세지_않고_다음에() {
        assertEquals(Plan.LATER, WineFinish.plan(true, false, false, false, 0));
        assertEquals(Plan.LATER, WineFinish.plan(true, false, true, true, 1));
    }

    @Test void 판마다_세_번까지() {
        assertEquals(Plan.RUN, WineFinish.plan(true, false, false, true, WineFinish.MOST - 1));
        assertEquals(Plan.GAVE_UP, WineFinish.plan(true, false, false, true, WineFinish.MOST));
        assertEquals(Plan.GAVE_UP, WineFinish.plan(true, false, false, false, WineFinish.MOST), "그만둔 뒤에는 망을 보지 않는다");
    }

    @Test void 할_수_없는_상태였으면_이_판에서는_다시_하지_않는다() {
        assertEquals(WineFinish.MOST, WineFinish.after(1, WineFinish.CANNOT));
        assertEquals(1, WineFinish.after(1, 1), "실패는 다음 실행에 다시");
        assertEquals(2, WineFinish.after(2, 0));
    }
}
