package io.github.gjaku1031.pocketop.moonlight;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import io.github.gjaku1031.pocketop.report.LogPick;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.TimeZone;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 문라이트 기록 폴더 (#340·#65): 날짜별 14일, 나빠진 때의 프레임 기록 20개 */
class StreamLogTest {
    private static final long DAY = 86_400_000L, START = 1_764_900_000_123L;   // 2025-12-05 02:00:00.123 UTC
    @TempDir File root;
    private TimeZone saved;
    private long now = START;

    @BeforeEach void utc() { saved = TimeZone.getDefault(); TimeZone.setDefault(TimeZone.getTimeZone("UTC")); }
    @AfterEach void back() { TimeZone.setDefault(saved); }

    private File dir() { return new File(root, "moonlight/log"); }   // 폴더가 없어도 만든다
    private StreamLog log(long maxDayBytes) { return new StreamLog(dir(), maxDayBytes, () -> now, Runnable::run); }

    private static List<String> lines(File f) throws IOException {
        return Files.readAllLines(f.toPath(), StandardCharsets.UTF_8);
    }

    private static List<String> names(File dir) {
        String[] n = dir.list();
        Arrays.sort(n);
        return List.of(n);
    }

    @Test
    void 줄마다_시각과_수준을_붙여_그날의_파일에_쓴다() throws IOException {
        StreamLog log = log(1 << 20);
        log.add('I', "연결 시작");
        log.add('W', "스트림 끝: 망 끊김");
        now += DAY;
        log.add('I', "다음 날");
        assertEquals(List.of("12-05 02:00:00.123 I 연결 시작", "12-05 02:00:00.123 W 스트림 끝: 망 끊김"), lines(new File(dir(), "2025-12-05.log")));
        assertEquals(List.of("12-06 02:00:00.123 I 다음 날"), lines(new File(dir(), "2025-12-06.log")));
    }

    @Test
    void 열나흘치만_두고_남의_파일은_건드리지_않는다() throws IOException {
        StreamLog log = log(1 << 20);
        log.add('I', "첫날");
        Files.writeString(new File(dir(), "메모.txt").toPath(), "x");
        for (int i = 1; i < 20; i++) {
            now += DAY;
            log.add('I', i + "일 뒤");
        }
        List<String> left = names(dir());
        assertEquals(StreamLog.KEEP_DAYS + 1, left.size(), left.toString());
        assertEquals("2025-12-11.log", left.get(0));
        assertEquals("2025-12-24.log", left.get(StreamLog.KEEP_DAYS - 1));
    }

    @Test
    void 하루_한도를_넘으면_그날은_더_쓰지_않고_다음_날_다시_쓴다() throws IOException {
        StreamLog log = log(40);
        for (int i = 0; i < 9; i++) log.add('I', "같은 줄");
        assertEquals(2, lines(new File(dir(), "2025-12-05.log")).size());
        now += DAY;
        log.add('I', "새날");
        assertEquals(1, lines(new File(dir(), "2025-12-06.log")).size());
    }

    /** 프레임을 받고 보내는 스레드가 부를 수 있다: 부른 자리에서는 파일도 만들지 않고 프레임 기록도 글로 바꾸지 않는다 */
    @Test
    void 부른_스레드는_줄만_세우고_쓰는_것은_기록_스레드가_한다() throws IOException {
        List<Runnable> queue = new ArrayList<>();
        StreamLog log = new StreamLog(dir(), 1 << 20, () -> now, queue::add);
        int[] made = {0};
        log.add('I', "한 줄");
        log.bad("net", () -> { made[0]++; return "frame\n"; });
        assertEquals(2, queue.size());
        assertEquals(0, made[0]);
        assertFalse(dir().exists());
        queue.forEach(Runnable::run);
        assertEquals(1, made[0]);
        assertEquals(List.of("2025-12-05.log", "bad"), names(dir()));
    }

    @Test
    void 문제_보고는_어제와_오늘의_파일에서_나빠진_때만_읽는다() throws IOException {
        StreamLog log = log(1 << 20);
        for (int d = 0; d < 3; d++) {
            log.add('W', "나빠짐: 망 " + d);
            log.add('I', "stats " + d);
            if (d < 2) now += DAY;
        }
        List<String> picked = new ArrayList<>();
        for (File f : StreamLog.lastTwoDays(dir(), now)) for (String l : lines(f)) if (LogPick.stream(l)) picked.add(l);
        assertEquals(List.of("12-06 02:00:00.123 W 나빠짐: 망 1", "12-07 02:00:00.123 W 나빠짐: 망 2"), picked);
    }

    @Test
    void 나빠진_때의_프레임_기록은_최근_스무_개만_둔다() throws IOException {
        StreamLog log = log(1 << 20);
        assertEquals("bad/20251205-020000-net.csv", log.bad("net", () -> "frame\n1\n"));
        assertEquals(List.of("frame", "1"), lines(new File(dir(), "bad/20251205-020000-net.csv")));
        for (int i = 0; i < 24; i++) {
            now += 60_000;
            log.bad("pc", () -> "frame\n");
        }
        List<String> left = names(new File(dir(), "bad"));
        assertEquals(StreamLog.KEEP_BAD, left.size());
        assertEquals("20251205-020500-pc.csv", left.get(0));
    }
}
