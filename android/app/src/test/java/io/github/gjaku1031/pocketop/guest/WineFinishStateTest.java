package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.guest.WineFinish.Plan;
import io.github.gjaku1031.pocketop.guest.WineFinishState.Wait;
import org.junit.jupiter.api.Test;

/** Windows 프로그램 준비가 이 프로세스에서 기다리는 것 */
class WineFinishStateTest {
    private final WineFinishState s = new WineFinishState();

    @Test void 다른_일이_줄을_잡았으면_그_일이_끝날_때_한_번_다시_본다() {
        s.planned(Plan.LATER, true);
        assertTrue(s.needed(), "기다리는 동안에도 '다시 시도' 를 권한다");
        assertFalse(s.jobEnded(true), "자기 자신이 끝난 것은 세지 않는다");
        assertTrue(s.jobEnded(false));
        assertFalse(s.jobEnded(false), "한 번만: 그 뒤의 일까지 남지 않는다");
        assertEquals(Wait.NONE, s.now());
    }

    @Test void 시작하려는데_줄을_빼앗기면_다음_일이_끝날_때() {
        s.refused();
        assertTrue(s.jobEnded(false));
    }

    @Test void 안_됐거나_망이_없으면_권하되_저절로_다시_돌지_않는다() {
        s.finished(false);
        assertTrue(s.needed());
        assertFalse(s.auto());
        assertFalse(s.jobEnded(false), "다른 일이 끝나도 다시 돌지 않는다");
        s.planned(Plan.LATER, false);
        assertFalse(s.auto());
        s.finished(true);
        assertTrue(s.auto());
        assertFalse(s.needed());
    }

    @Test void 이_판에서_그만뒀으면_권한다() {
        s.planned(Plan.GAVE_UP, false);
        assertTrue(s.needed());
    }

    @Test void 데스크탑이_떠_있어_미룬_것은_다시_띄우기_직전에_한_번() {
        s.planned(Plan.DESKTOP_RUNNING, false);
        assertFalse(s.needed());
        assertTrue(s.auto());
        assertTrue(s.desktopStarting());
        assertFalse(s.desktopStarting());
    }

    @Test void 할_것이_없거나_돌리면_기다리는_것이_없다() {
        s.planned(Plan.LATER, true);
        s.planned(Plan.RUN, false);
        assertEquals(Wait.NONE, s.now());
        s.planned(Plan.NONE, false);
        assertEquals(Wait.NONE, s.now());
    }
}
