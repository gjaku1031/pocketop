package io.github.gjaku1031.pocketop;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** 진단용 로그 내보내기: 남에게 보낼 파일이라 토큰 같은 것은 가린다 (#231) */
class LogExportTest {

    @Test
    void GitHub_토큰과_주소의_비밀_값을_가린다() {
        assertEquals("토큰 " + LogExport.HIDDEN + " 저장",
                LogExport.redact("토큰 github_pat_11ABCDEFG0123456789_abcdefghijklmnopqrstuvwxyz 저장"));
        assertEquals("classic " + LogExport.HIDDEN, LogExport.redact("classic ghp_0123456789abcdefghijABCDEFGHIJ"));
        assertEquals("web http://devbox:8123/?token=" + LogExport.HIDDEN + "&x=1",
                LogExport.redact("web http://devbox:8123/?token=s3cr3t&x=1"));
        assertEquals("a?password=" + LogExport.HIDDEN, LogExport.redact("a?password=hunter2"));
    }

    @Test
    void 보통_줄은_그대로() {
        String line = "11-30 12:00:00.000 I/DeckUpdate( 123): 새 버전 482000 (깔린 것 481000)";
        assertEquals(line, LogExport.redact(line));
    }
}
