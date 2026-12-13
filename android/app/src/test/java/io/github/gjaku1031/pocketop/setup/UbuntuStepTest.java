package io.github.gjaku1031.pocketop.setup;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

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

    @Test void 더_비울_양은_보이는_자리로_올린다() {
        long mb = 1L << 20, gb = 1L << 30;
        assertEquals(mb, UbuntuStep.more(700 * mb, 700 * mb - 1), "0 MB 라고 하지 않는다");
        assertEquals(600 * mb, UbuntuStep.more(700 * mb, 100 * mb));
        assertEquals("1.1", String.format(java.util.Locale.ROOT, "%.1f", UbuntuStep.more(gb + 40 * mb, 0) / (double) gb));
        assertEquals(gb, UbuntuStep.more(gb, 0));
        for (long need = mb; need < 6 * gb; need += 37 * mb) assertTrue(UbuntuStep.more(need, 0) >= need);
    }
}
