package io.github.gjaku1031.pocketop.door;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;

/** 상주의 기록 파일: 지난 실행 한 벌, 셸만 읽기, 크기 */
class ResidentLogTest {
    @TempDir Path dir;

    @Test void 새로_뜨면_지난_실행을_한_벌_남긴다() throws IOException {
        Path f = dir.resolve("a.log"), before = Path.of(ResidentLog.previous(f.toString()));
        for (String run : new String[]{"첫째", "둘째", "셋째"}) {
            ResidentLog log = new ResidentLog(f.toString());
            log.add(run);
            log.flush();
        }
        assertTrue(Files.readString(f).endsWith(" 셋째\n") && Files.readAllLines(f).size() == 1);
        assertTrue(Files.readString(before).endsWith(" 둘째\n") && Files.readAllLines(before).size() == 1);
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(f)));
    }

    @Test void 커지면_뒤쪽을_줄_머리부터_남긴다() throws IOException {
        Path f = dir.resolve("a.log");
        ResidentLog log = new ResidentLog(f.toString());
        for (int n = 0; n < 2_000; n++) log.add("줄 " + n + " " + "x".repeat(60));
        log.flush();
        List<String> lines = Files.readAllLines(f);
        assertTrue(Files.size(f) <= ResidentLog.MAX_BYTES);
        assertTrue(lines.get(0).matches("\\d\\d-\\d\\d \\d\\d:\\d\\d:\\d\\d\\.\\d{3} 줄 \\d+ x+"), lines.get(0));
        assertTrue(lines.get(lines.size() - 1).contains("줄 1999 "));
        assertFalse(lines.get(0).contains("줄 0 "));
    }
}
