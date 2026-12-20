package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.gjaku1031.pocketop.guest.WineFinish.Plan;
import org.junit.jupiter.api.Test;

class WineFinishTest {
    private static final String NEW = "fex-emu-wine 2612.1-1~r", OLD = "hangover 11.16~resolute+pocketop1";

    @Test void 켜짐_표시가_있고_마저_깔_것이_있을_때만_돌린다() {
        assertEquals(Plan.RUN, WineFinish.plan(true, false, null, false, false, true, 0, false), "앞 판에서 켠 Wine: 감싸개가 없다");
        assertEquals(Plan.RUN, WineFinish.plan(true, true, null, false, false, true, 0, false), "어느 FEX 인지 적힌 것이 없다");
        assertEquals(Plan.NONE, WineFinish.plan(false, false, null, false, false, true, 0, false), "Wine 이 꺼져 있다");
        assertEquals(Plan.NONE, WineFinish.plan(true, true, NEW, false, false, true, 0, false), "이미 마저 깔렸다");
    }

    @Test void Hangover_의_FEX_로_둔_것은_다음_앱_판에서_다시_본다() {
        assertEquals(Plan.RUN, WineFinish.plan(true, true, OLD, false, false, true, 0, false), "앞 판에서 받지 못했다");
        assertEquals(Plan.NONE, WineFinish.plan(true, true, OLD, true, false, true, 0, false), "이 판에서 이미 받아 보았다");
    }

    @Test void 망이_없거나_다른_일이_돌면_세지_않고_다음에() {
        assertEquals(Plan.LATER, WineFinish.plan(true, false, null, false, false, false, 0, false));
        assertEquals(Plan.LATER, WineFinish.plan(true, false, null, false, true, true, 1, false));
    }

    @Test void 판마다_세_번까지() {
        assertEquals(Plan.RUN, WineFinish.plan(true, false, null, false, false, true, WineFinish.MOST - 1, false));
        assertEquals(Plan.GAVE_UP, WineFinish.plan(true, false, null, false, false, true, WineFinish.MOST, false));
        assertEquals(Plan.GAVE_UP, WineFinish.plan(true, false, null, false, false, false, WineFinish.MOST, false), "그만둔 뒤에는 망을 보지 않는다");
    }

    @Test void 데스크톱이_이미_떠_있으면_닫지_않고_미룬다() {
        assertEquals(Plan.DESKTOP_RUNNING, WineFinish.plan(true, false, null, false, false, true, 0, true));
        assertEquals(Plan.NONE, WineFinish.plan(true, true, NEW, false, false, true, 0, true), "할 것이 없으면 데스크톱을 보지 않는다");
        assertEquals(Plan.LATER, WineFinish.plan(true, false, null, false, false, false, 0, true), "망이 없으면 그것이 먼저");
    }

    @Test void 할_수_없는_상태였으면_이_판에서는_다시_하지_않는다() {
        assertEquals(WineFinish.MOST, WineFinish.after(1, WineFinish.CANNOT));
        assertEquals(1, WineFinish.after(1, 1), "실패는 다음 실행에 다시");
        assertEquals(2, WineFinish.after(2, 0));
    }
}
