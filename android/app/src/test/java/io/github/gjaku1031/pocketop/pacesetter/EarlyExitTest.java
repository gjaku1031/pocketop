package io.github.gjaku1031.pocketop.pacesetter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

/** 상주가 띄운 직후 끝난 것을 로그 한 줄로 */
class EarlyExitTest {
    private static String sh(String run) throws Exception {
        Process p = new ProcessBuilder("/bin/sh", "-c", run + " </dev/null >/dev/null 2>&1" + EarlyExit.watch(1) + "; echo done").start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        p.waitFor();
        return out;
    }

    @Test void 셸이_끝_코드와_신호를_낸다() throws Exception {
        assertEquals("띄운 직후 끝남 (끝 코드 3)", EarlyExit.of(sh("sh -c 'exit 3'")));
        assertEquals("띄운 직후 신호 9 로 죽음", EarlyExit.of(sh("sh -c 'kill -9 $$'")));
        assertNull(EarlyExit.of(sh("sh -c 'exit 0'")), "같은 상주가 이미 떠 있어 물러났다");
        assertEquals("done\n", sh("sleep 3"), "살아 있으면 말이 없다");
    }

    @Test void 없거나_모르는_줄은_넘긴다() {
        assertNull(EarlyExit.of(""));
        assertNull(EarlyExit.of("경주 상태: 상주 pid 1\npocketop-exit ?\n"));
    }
}
