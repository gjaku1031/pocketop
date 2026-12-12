package io.github.gjaku1031.pocketop.setup;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** 설치 가이드의 우분투 단계가 보일 것 (#24) */
class UbuntuStepTest {
    private static final long NEED = 700;

    @Test void 자리가_모자라면_시작할_수_없다() {
        assertEquals(UbuntuStep.SHORT, UbuntuStep.of(false, false, false, false, NEED - 1, NEED));
        assertEquals(UbuntuStep.INSTALL, UbuntuStep.of(false, false, false, false, NEED, NEED));
    }

    @Test void 도는_동안은_진행을_보인다() {
        assertEquals(UbuntuStep.WORKING, UbuntuStep.of(true, false, false, false, 0, NEED));
        assertEquals(UbuntuStep.WORKING, UbuntuStep.of(true, true, false, true, 0, NEED));
    }

    @Test void 우분투가_있으면_새로_깔지_않는다() {
        assertEquals(UbuntuStep.READY, UbuntuStep.of(false, true, true, false, 0, NEED));
        assertEquals(UbuntuStep.CONTINUE, UbuntuStep.of(false, true, false, true, 0, NEED));
        assertEquals(UbuntuStep.BROKEN, UbuntuStep.of(false, true, false, false, NEED * 10, NEED), "홈이 들어 있을 수 있다");
    }
}
