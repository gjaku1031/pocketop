package io.github.gjaku1031.pocketop.pacesetter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import org.junit.jupiter.api.Test;

/** 기준 화면 상태 (#242, #276) */
class PacesetterStatusTest {
    @Test
    void 모니터가_꽂혔을_때_걸린_것만_모니터가_기준() {
        for (PacesetterStatus s : PacesetterStatus.values()) {
            assertFalse(s.missesMonitor(false), "모니터가 없으면 경고 없음: " + s);
            // 무선 디버깅을 쓰지 않기로 한 사람에게는 조르지 않는다 (#18)
            assertEquals(s != PacesetterStatus.APPLIED && s != PacesetterStatus.NOT_USED, s.missesMonitor(true), s.name());
        }
    }
}
