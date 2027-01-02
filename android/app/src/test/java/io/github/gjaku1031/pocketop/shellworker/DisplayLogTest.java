package io.github.gjaku1031.pocketop.shellworker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.door.ResidentLog;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

/** 일꾼 상주가 모니터 문제의 기록을 모으는 일 */
class DisplayLogTest {
    private final Map<String, String> files = new HashMap<>();
    private String system = "", dump = "";
    private int systemExit;

    private final WorkerJobs.Phone phone = new WorkerJobs.Phone() {
        @Override public WorkerDoor.Done exec(List<String> argv) { throw new AssertionError("고르지 않은 출력을 받지 않는다: " + argv); }
        @Override public WorkerDoor.Done lines(List<String> argv, long ms, UnaryOperator<String> line, int max) {
            assertTrue(ms * 2 < WorkerDoor.READ_MS, "둘을 다 기다려도 앱의 시한 안이다");
            return argv.get(0).equals(DisplayLog.LOGCAT) ? new WorkerDoor.Done(systemExit, DisplayLog.tail(system, line, max))
                    : new WorkerDoor.Done(0, DisplayLog.tail(dump, line, max));
        }
        @Override public String read(String path) { return files.get(path); }
        @Override public boolean exists(String path) { return false; }
        @Override public void sleep(long ms) { }
    };

    private Map<DisplayLog.Part, List<String>> collect() {
        return DisplayLog.parse(new WorkerJobs(phone, "/a.apk", "io.example.app", 10123, 34, () -> { }, null, null, null).run(WorkerRequest.of(WorkerVerb.DISPLAY_LOG)).out());
    }

    private static String line(int n, String tag, String text) { return String.format("12-22 10:20:30.%03d  1000  12  12 I %s: %s\n", n, tag, text); }

    @Test void 고른_줄만_끝에서부터_사백_줄() {
        StringBuilder b = new StringBuilder("--------- beginning of main\n");
        for (int n = 0; n < 500; n++) b.append(line(n, "SDM", "HWCSession:: " + n)).append(line(n, "ChatApp", "지어낸 채팅 " + n));
        system = b.toString();
        List<String> got = collect().get(DisplayLog.Part.SYSTEM);
        assertEquals(400, got.size());
        assertTrue(got.get(399).endsWith("HWCSession:: 499"));
        assertFalse(got.toString().contains("채팅"));
    }

    @Test void 상주의_기록과_지난_실행을_담는다() {
        files.put(ResidentLog.RACE, "12-22 10:00:00.000 상주 시작\n12-22 10:01:00.000 이김\n");
        files.put(ResidentLog.previous(ResidentLog.RACE), "12-21 09:00:00.000 짐\n");
        Map<DisplayLog.Part, List<String>> got = collect();
        assertEquals(List.of("12-22 10:00:00.000 상주 시작", "12-22 10:01:00.000 이김"), got.get(DisplayLog.Part.RACE));
        assertEquals(List.of("12-21 09:00:00.000 짐"), got.get(DisplayLog.Part.RACE_BEFORE));
        assertNull(got.get(DisplayLog.Part.WORKER), "없는 기록은 빈 것과 가른다");
        assertEquals(List.of(), got.get(DisplayLog.Part.SYSTEM));
    }

    @Test void logcat_을_실행하지_못하면_읽지_못한_것이다() {
        systemExit = 127;
        assertNull(collect().get(DisplayLog.Part.SYSTEM));
    }

    @Test void 덤프에서는_타이밍의_수만_꺼낸다() {
        dump = "Layer com.example.bank/com.example.bank.Main fps=60\nmode: 2560x1440 h_total: 2720 v_total: 1525 clk: 497750 fps: 119.88 name: FAKE\n";
        assertEquals(List.of("h_total=2,720 v_total=1,525 clk=497,750 fps=119.88"), collect().get(DisplayLog.Part.TIMING));
        assertEquals("lanes=2 bpp=18", DisplayLog.timing("link lanes: 2, bpp: 18"));
        assertNull(DisplayLog.timing("buffer bpp: 32 fps: 60"));
        // 여섯 자리 수를 그대로 두면 보고가 페어링 코드로 보고 지운다
        String clock = DisplayLog.timing("clk=497750");
        assertEquals(clock, new io.github.gjaku1031.pocketop.report.Redactor(List.of()).clean(clock));
    }
}
