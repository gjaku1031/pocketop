package io.github.gjaku1031.pocketop.connectrace;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** 화면보다 먼저 오는 삼성 sysfs 신호 읽기 (#271). 값은 12-05 실기 (SM-S928N + DELL S2725DC) */
class SamsungPlugHintTest {
    static final String DELL = "DEL,0x77f1,0x41374742";

    @Test void 아무것도_안_꽂힌_값() {
        RaceLoop.Hint.Seen s = SamsungPlugHint.of("UNKNOWN", "");
        assertFalse(s.monitor());
        assertEquals("otg_speed UNKNOWN · monitor_info 빈 값", s.text());
    }

    @Test void 모니터_값이_있으면_모니터가_붙은_것() {
        RaceLoop.Hint.Seen s = SamsungPlugHint.of("UNKNOWN", DELL);
        assertTrue(s.monitor());
        // 모니터 값(제품·일련번호)은 로그에 적지 않는다
        assertEquals("otg_speed UNKNOWN · monitor_info 있음", s.text());
    }

    @Test void 키보드만_꽂히면_모니터는_아니고_값은_달라진다() {
        RaceLoop.Hint.Seen none = SamsungPlugHint.of("UNKNOWN", ""), keyboard = SamsungPlugHint.of("HIGH", "");
        assertFalse(keyboard.monitor());
        assertNotEquals(none.raw(), keyboard.raw());
        assertEquals(keyboard.raw(), SamsungPlugHint.of("HIGH", "").raw());
        assertEquals("otg_speed HIGH · monitor_info 빈 값", keyboard.text());
    }

    @Test void 다른_모니터로_바뀌어도_값이_달라진다() {
        assertNotEquals(SamsungPlugHint.of("HIGH", DELL).raw(), SamsungPlugHint.of("HIGH", "SAM,0x1234,0x1").raw());
    }

    @Test void 한_파일만_읽혀도_쓰고_둘_다_못_읽으면_없는_신호다() {
        assertEquals("otg_speed 못 읽음 · monitor_info 있음", SamsungPlugHint.of(null, DELL).text());
        assertTrue(SamsungPlugHint.of(null, DELL).monitor());
        assertEquals("otg_speed HIGH · monitor_info 못 읽음", SamsungPlugHint.of("HIGH", null).text());
        assertFalse(SamsungPlugHint.of("HIGH", null).monitor());
        assertNull(SamsungPlugHint.of(null, null));
    }

    static void write(File f, String text) throws IOException { Files.write(f.toPath(), text.getBytes(StandardCharsets.UTF_8)); }

    @Test void 파일을_읽는다_줄바꿈은_뗀다(@TempDir File dir) throws IOException {
        File otg = new File(dir, "otg_speed"), monitor = new File(dir, "monitor_info");
        write(otg, "UNKNOWN\n");
        write(monitor, "\n");
        SamsungPlugHint hint = new SamsungPlugHint(otg, monitor);
        assertEquals(SamsungPlugHint.of("UNKNOWN", ""), hint.look());
        write(otg, "HIGH\n");
        write(monitor, DELL + "\n");
        assertEquals(SamsungPlugHint.of("HIGH", DELL), hint.look());
    }

    @Test void 파일이_없으면_없는_신호다(@TempDir File dir) {
        assertNull(new SamsungPlugHint(new File(dir, "otg_speed"), new File(dir, "monitor_info")).look());
    }

    @Test void 한_번_못_읽은_파일은_다시_읽지_않는다(@TempDir File dir) throws IOException {
        File otg = new File(dir, "otg_speed"), monitor = new File(dir, "monitor_info");
        write(otg, "UNKNOWN\n");
        SamsungPlugHint hint = new SamsungPlugHint(otg, monitor);
        assertEquals(SamsungPlugHint.of("UNKNOWN", null), hint.look());
        // 나중에 생겨도 읽지 않는다 (권한 거부를 50ms 마다 되풀이하지 않게)
        write(monitor, DELL + "\n");
        assertEquals(SamsungPlugHint.of("UNKNOWN", null), hint.look());
        write(otg, "HIGH\n");
        assertEquals(SamsungPlugHint.of("HIGH", null), hint.look());
    }
}
