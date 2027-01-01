package io.github.gjaku1031.pocketop.memory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.shellworker.WorkerDoor;

import org.junit.jupiter.api.Test;

/** 일꾼 상주가 한 메모리 정리의 로그 (ADR-0073) */
class MemoryKeeperWorkerTest {
    @Test void 상주의_출력을_셸_길과_같이_읽는다() {
        String out = "MemAvailable: 2048000 kB\nMemAvailable: 4096000 kB\n";
        assertEquals("kill-all (기준 2560MB): MemAvailable 2000MB → 4000MB (+2000MB) · 일꾼 상주",
                MemoryKeeper.byWorker("기준 2560MB", new WorkerDoor.Reply(true, 0, out, null)));
    }

    @Test void 횟수를_넘었으면_건너뛰었다고만() {
        assertTrue(MemoryKeeper.byWorker("기준 2560MB", new WorkerDoor.Reply(true, 0, "", WorkerDoor.LIMIT)).startsWith("kill-all 건너뜀"));
    }
}
