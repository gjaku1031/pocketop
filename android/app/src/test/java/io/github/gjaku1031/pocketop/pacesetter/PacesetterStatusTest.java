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

    @Test
    void 켜졌는지_모르면_꺼짐이나_켜져_있지만_이라고_하지_않는다() {
        for (PacesetterStatus s : PacesetterStatus.values()) {
            for (Known sure : new Known[]{Known.ON, Known.OFF}) assertEquals(s, PacesetterStatus.honest(s, sure), "알면 그대로");
            boolean about = s == PacesetterStatus.WIRELESS_OFF || s == PacesetterStatus.NO_PORT;
            assertEquals(about ? PacesetterStatus.WIRELESS_UNKNOWN : s, PacesetterStatus.honest(s, Known.UNKNOWN));
        }
        String said = PacesetterStatus.WIRELESS_UNKNOWN.message();
        assertFalse(said.contains("꺼짐") || said.contains("켜져 있지만"), said);
        assertTrue(PacesetterStatus.WIRELESS_UNKNOWN.missesMonitor(true, true, false), "꺼짐과 같은 무게로 알린다");
        assertEquals(PacesetterFlow.RETRY_MS[0], PacesetterFlow.retryDelay(PacesetterStatus.WIRELESS_UNKNOWN, true, 0), "못 붙은 것과 같이 다시 건다");
    }
}
