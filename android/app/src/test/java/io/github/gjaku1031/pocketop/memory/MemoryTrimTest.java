package io.github.gjaku1031.pocketop.memory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 뒤 앱 정리의 셸 명령과 출력 읽기 (#312) */
class MemoryTrimTest {
    @Test
    void 명령은_kill_all_만_쓰고_전후_MemAvailable_을_읽는다() {
        assertTrue(MemoryTrim.COMMAND.contains("am kill-all"));
        // force-stop 은 앱의 예약 작업·알림까지 막는다 (Pocketop 자신을 죽이면 폰 접속도 끊긴다)
        assertTrue(!MemoryTrim.COMMAND.contains("force-stop"));
        assertTrue(MemoryTrim.COMMAND.startsWith("grep MemAvailable /proc/meminfo;"));
        assertTrue(MemoryTrim.COMMAND.endsWith("grep MemAvailable /proc/meminfo"));
    }

    @Test
    void 첫_줄과_마지막_줄의_MemAvailable() {
        MemoryTrim.Result r = MemoryTrim.parse("MemAvailable:    2331648 kB\r\nMemAvailable:    4379648 kB\r\n");
        assertEquals(2331648, r.beforeKb());
        assertEquals(4379648, r.afterKb());
        assertEquals(2000, r.gainedMb());
        assertEquals("kill-all (기준 2560MB): MemAvailable 2277MB → 4277MB (+2000MB)", MemoryTrim.describe("기준 2560MB", r));
    }

    @Test
    void 줄어들면_음수로() {
        MemoryTrim.Result r = MemoryTrim.parse("MemAvailable: 4096000 kB\nsome noise\nMemAvailable: 3993600 kB\n");
        assertEquals("kill-all (기준 2560MB): MemAvailable 4000MB → 3900MB (-100MB)", MemoryTrim.describe("기준 2560MB", r));
    }

    @Test
    void 둘이_없으면_null() {
        assertNull(MemoryTrim.parse(""));
        assertNull(MemoryTrim.parse(null));
        assertNull(MemoryTrim.parse("MemAvailable: 100 kB\n/system/bin/sh: am: not found"));
    }
}
