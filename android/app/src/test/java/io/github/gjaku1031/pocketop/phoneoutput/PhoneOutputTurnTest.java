package io.github.gjaku1031.pocketop.phoneoutput;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 폰 화면이 없어졌다 돌아와도 둘째 모니터의 방향이 그대로인지 */
class PhoneOutputTurnTest {
    private final PhoneOutputTurn turn = new PhoneOutputTurn();

    @Test void 보이는_동안은_돌린_대로_바로_바뀐다() {
        assertFalse(turn.shown(1080, 2340));
        assertEquals(0, turn.wait(2340, 1080));
        assertFalse(turn.shown(2340, 1080));
        assertEquals(0, turn.wait(1080, 2340));
    }

    @Test void 가로로_떠났으면_가로가_될_때까지_기다린다() {
        turn.shown(2340, 1080);
        assertTrue(turn.left());
        assertTrue(turn.wide());
        assertEquals(PhoneOutputTurn.BACK_MS, turn.wait(1080, 2340));
        assertTrue(turn.left());   // 그사이 화면이 또 꺼졌다
        assertEquals(0, turn.wait(2340, 1080));
        assertTrue(turn.shown(2340, 1080));
        assertEquals(0, turn.wait(1080, 2340));
    }

    @Test void 끝내_돌아가지_않으면_온_대로_쓴다() {
        turn.shown(1080, 2340);
        turn.left();
        assertFalse(turn.wide());
        assertTrue(turn.shown(2340, 1080));
        assertTrue(turn.wide());
    }

    @Test void 켤_때마다_크기가_멎기를_기다린다() {
        assertEquals(PhoneOutputTurn.SETTLE_MS, turn.wait(2340, 1080));
        assertEquals(PhoneOutputTurn.SETTLE_MS, turn.wait(1080, 2340));
        turn.shown(1080, 2340);
        turn.forget();
        assertEquals(PhoneOutputTurn.SETTLE_MS, turn.wait(2340, 1080));
    }

    @Test void 보인_적이_없거나_껐으면_붙들지_않는다() {
        assertFalse(turn.left());
        turn.shown(2340, 1080);
        turn.forget();
        assertFalse(turn.left());
    }
}
