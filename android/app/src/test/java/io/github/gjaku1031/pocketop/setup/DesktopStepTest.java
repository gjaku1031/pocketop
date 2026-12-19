package io.github.gjaku1031.pocketop.setup;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.gjaku1031.pocketop.childlimit.ChildProcessLimit.Gate;

import org.junit.jupiter.api.Test;

/** 데스크탑 단계가 언제 막히는지 (결정 69): 문턱은 "한도가 풀렸나" (페어링했으면 꽂을 때 풀리므로 연다) */
class DesktopStepTest {
    @Test void 한도가_켜져_있으면_막힌다() {
        assertEquals(DesktopStep.LIMITED, DesktopStep.of(false, false, true, Gate.LIMITED, false, 100, 50));
        assertEquals(DesktopStep.LIMITED, DesktopStep.of(false, false, true, Gate.LIMITED, true, 100, 50), "깔다 끊긴 것도 이어서 하지 않는다");
    }

    @Test void 확인하지_못하면_막되_까닭을_가른다() {
        assertEquals(DesktopStep.UNCONFIRMED, DesktopStep.of(false, false, true, Gate.UNCONFIRMED, false, 100, 50));
    }

    @Test void 열리면_설치() {
        assertEquals(DesktopStep.INSTALL, DesktopStep.of(false, false, true, Gate.OPEN, false, 100, 50));
    }

    @Test void 이미_깐_사람은_한도와_상관없이_된_것으로_보인다() {
        assertEquals(DesktopStep.READY, DesktopStep.of(false, true, true, Gate.LIMITED, false, 0, 50));
    }

    @Test void 도는_일이_먼저다() {
        assertEquals(DesktopStep.WORKING, DesktopStep.of(true, true, true, Gate.OPEN, false, 100, 50));
    }

    @Test void 자리가_모자라면_이어서_하지도_못한다() {
        assertEquals(DesktopStep.SHORT, DesktopStep.of(false, false, true, Gate.OPEN, true, 49, 50));
        assertEquals(DesktopStep.CONTINUE, DesktopStep.of(false, false, true, Gate.OPEN, true, 50, 50));
    }

    @Test void 우분투가_먼저다() {
        assertEquals(DesktopStep.NO_UBUNTU, DesktopStep.of(false, false, false, Gate.OPEN, false, 100, 50));
    }
}
