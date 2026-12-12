package io.github.gjaku1031.pocketop.setup;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** 데스크탑 단계가 언제 막히는지 (#26, 결정 69) */
class DesktopStepTest {
    @Test void 페어링하지_않았으면_막힌다() {
        assertEquals(DesktopStep.NO_WIRELESS, DesktopStep.of(false, false, true, false, false, 100, 50));
        assertEquals(DesktopStep.INSTALL, DesktopStep.of(false, false, true, true, false, 100, 50));
        assertEquals(DesktopStep.NO_WIRELESS, DesktopStep.of(false, false, true, false, true, 100, 50), "깔다 끊긴 것도 이어서 하지 않는다");
    }

    @Test void 이미_깐_사람은_페어링이_없어도_된_것으로_보인다() {
        assertEquals(DesktopStep.READY, DesktopStep.of(false, true, true, false, false, 0, 50));
    }

    @Test void 도는_일이_먼저다() {
        assertEquals(DesktopStep.WORKING, DesktopStep.of(true, true, true, true, false, 100, 50));
    }

    @Test void 자리가_모자라면_이어서_하지도_못한다() {
        assertEquals(DesktopStep.SHORT, DesktopStep.of(false, false, true, true, true, 49, 50));
        assertEquals(DesktopStep.CONTINUE, DesktopStep.of(false, false, true, true, true, 50, 50));
    }

    @Test void 우분투가_먼저다() {
        assertEquals(DesktopStep.NO_UBUNTU, DesktopStep.of(false, false, false, true, false, 100, 50));
    }
}
