package io.github.gjaku1031.pocketop.connectrace;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 시작할 때 dumpable 을 보는 한 줄 (ADR-0074): release 에서 기대가 깨지면 경고 */
class DumpableCheckTest {
    @Test void release_에서_dumpable_이면_경고() {
        assertTrue(DumpableCheck.line(10123, 10123, false).startsWith("경고:"));
        assertFalse(DumpableCheck.line(10123, 10123, true).startsWith("경고:"), "debuggable 은 원래 그렇다");
        assertTrue(DumpableCheck.line(10123, 10123, true).contains("무력"));
        assertTrue(DumpableCheck.line(0, 10123, false).contains("dumpable 이 아님"));
        assertFalse(DumpableCheck.line(-1, 10123, false).startsWith("경고:"));
    }
}
