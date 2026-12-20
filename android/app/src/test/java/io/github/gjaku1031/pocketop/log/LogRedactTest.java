package io.github.gjaku1031.pocketop.log;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** log_read 의 답에서 토큰 같은 것은 가린다 (#231) */
class LogRedactTest {

    @Test
    void GitHub_토큰과_주소의_비밀_값을_가린다() {
        assertEquals("토큰 " + LogRedact.HIDDEN + " 저장",
                LogRedact.redact("토큰 github_pat_11ABCDEFG0123456789_abcdefghijklmnopqrstuvwxyz 저장"));
        assertEquals("classic " + LogRedact.HIDDEN, LogRedact.redact("classic ghp_0123456789abcdefghijABCDEFGHIJ"));
        assertEquals("web http://devbox:8123/?token=" + LogRedact.HIDDEN + "&x=1",
                LogRedact.redact("web http://devbox:8123/?token=s3cr3t&x=1"));
        assertEquals("a?password=" + LogRedact.HIDDEN, LogRedact.redact("a?password=hunter2"));
    }

    @Test
    void 보통_줄은_그대로() {
        String line = "11-30 12:00:00.000 I/PocketopUpdate( 123): 새 버전 482000 (깔린 것 481000)";
        assertEquals(line, LogRedact.redact(line));
    }
}
