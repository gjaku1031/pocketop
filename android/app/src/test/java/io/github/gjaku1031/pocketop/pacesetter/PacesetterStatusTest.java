package io.github.gjaku1031.pocketop.pacesetter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 기준 화면 상태 (#242, #276) */
class PacesetterStatusTest {
    @Test
    void 모니터가_꽂혔을_때_걸린_것만_모니터가_기준() {
        for (PacesetterStatus s : PacesetterStatus.values()) {
            assertFalse(s.missesMonitor(false), "모니터가 없으면 경고 없음: " + s);
            // 무선 디버깅을 쓰지 않기로 한 사람(#18)과 안 되는 폰(#101)에는 조르지 않는다
            assertEquals(s != PacesetterStatus.APPLIED && s != PacesetterStatus.NOT_USED && s != PacesetterStatus.UNSUPPORTED, s.missesMonitor(true), s.name());
        }
    }

    @Test
    void 이_폰에서_안_되는_일은_알리지_않는다() {
        assertFalse(PacesetterStatus.FAILED.missesMonitor(true, true, false));
        assertTrue(PacesetterStatus.WIRELESS_OFF.missesMonitor(true, true, false), "무선 디버깅은 꽂는 순간 고주사율에도 쓴다");
        assertFalse(PacesetterStatus.WIRELESS_OFF.missesMonitor(true, true, true));
        assertTrue(PacesetterStatus.FAILED.missesMonitor(true, false, true));
    }
}
