package io.github.gjaku1031.pocketop.moonlight;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.TimeZone;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 문라이트 기록 파일 (#340): 줄마다 시각·수준, 한도를 넘으면 .1 로 한 번 돌린다 */
class StreamLogTest {
    @TempDir File dir;
    private TimeZone saved;

    @BeforeEach void utc() { saved = TimeZone.getDefault(); TimeZone.setDefault(TimeZone.getTimeZone("UTC")); }
    @AfterEach void back() { TimeZone.setDefault(saved); }

    private static List<String> lines(File f) throws IOException {
        return Files.readAllLines(f.toPath(), StandardCharsets.UTF_8);
    }

    @Test
    void 줄마다_시각과_수준을_붙인다() throws IOException {
        File f = new File(dir, "moonlight/stream.log");   // 폴더가 없어도 만든다
        StreamLog log = new StreamLog(f, 1 << 20, () -> 1_764_900_000_123L, Runnable::run);
        log.add('I', "연결 시작: win-pc");
        log.add('W', "스트림 끝: 망 끊김");
        assertEquals(List.of("12-05 02:00:00.123 I 연결 시작: win-pc", "12-05 02:00:00.123 W 스트림 끝: 망 끊김"), lines(f));
    }

    @Test
    void 한도를_넘으면_앞_파일을_돌리고_새로_쓴다() throws IOException {
        File f = new File(dir, "stream.log");
        StreamLog log = new StreamLog(f, 60, () -> 0L, Runnable::run);   // 줄 하나 35바이트: 파일마다 한 줄씩만 든다
        log.add('I', "하나 aaaaaa");
        log.add('I', "둘 bbbbbbbb");
        log.add('I', "셋 cccccccc");
        log.add('I', "넷 dddddddd");
        // 가장 새 줄은 stream.log, 그 앞은 .1, 더 앞의 줄은 버려져 둘 합쳐 한도의 두 배를 넘지 않는다
        assertEquals(List.of("01-01 00:00:00.000 I 넷 dddddddd"), lines(f));
        assertEquals(List.of("01-01 00:00:00.000 I 셋 cccccccc"), lines(new File(dir, "stream.log.1")));
        assertFalse(new File(dir, "stream.log.2").exists());
    }
}
