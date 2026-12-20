package io.github.gjaku1031.pocketop.connectrace;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Date;

/** 상주의 경주 기록: 앱이 꽂은 뒤 읽어 앱 로그에 옮긴다 (상주의 logcat 은 셸 uid 라 앱 로그에 없다) */
class RaceRecordTest {
    @TempDir File dir;

    @Test void 앱이_읽게_모두_읽기로_쓰고_마지막_한_줄을_읽는다() throws Exception {
        File f = new File(dir, "race.status");
        RaceRecord.write(f, "짐: 연결 감지 (느린 폴링, 직전 폴링 980 ms 전)", new Date(0));
        RaceRecord.write(f, "이김: 모드 2 = 2560x1440 120.00Hz", new Date(0));
        assertEquals("rw-r--r--", PosixFilePermissions.toString(Files.getPosixFilePermissions(f.toPath())), "셸이 쓰고 앱 uid 가 읽는다");
        String r = RaceRecord.read(f);
        assertTrue(r.endsWith("이김: 모드 2 = 2560x1440 120.00Hz"), r);
        assertTrue(!r.contains("짐"), "갈아 쓴다: " + r);
        assertTrue(!new File(dir, "race.status.tmp").exists(), "옆 파일을 남기지 않는다");
    }

    @Test void 없거나_비었으면_null() throws Exception {
        assertNull(RaceRecord.read(new File(dir, "none")));
        File empty = new File(dir, "empty");
        Files.write(empty.toPath(), new byte[0]);
        assertNull(RaceRecord.read(empty));
    }

    @Test void 앱_로그_줄은_못_읽은_까닭과_기록을_말한다() {
        assertTrue(ConnectRace.recordLine(null).contains("읽지 못함"));
        assertEquals("상주의 경주 기록 → 12-20 22:38:51 짐", ConnectRace.recordLine("12-20 22:38:51 짐"));
    }
}
