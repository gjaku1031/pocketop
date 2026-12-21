package io.github.gjaku1031.pocketop.shellworker;

import io.github.gjaku1031.pocketop.door.ResidentLog;
import io.github.gjaku1031.pocketop.log.DisplayPick;
import io.github.gjaku1031.pocketop.text.NotShown;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 모니터 문제의 기록을 일꾼 상주가 모으는 일 ({@link WorkerVerb#DISPLAY_LOG}, 문제 보고와 {@code log read display}). 부탁이 왔을 때만 한 번 모은다.
 * 고르고 가리는 것({@link DisplayPick})을 상주 안에서 한다: 다른 앱의 로그 줄과 SurfaceFlinger 의 전체 덤프는 앱에도 넘기지 않는다.
 * 출력은 {@code @이름} 줄과 그 묶음의 줄들이고 {@link #parse} 가 되읽는다. 읽지 못한 묶음은 이름 줄이 없다.
 * 안드로이드 클래스를 쓰지 않는다 (JVM 시험).
 */
@NotShown("상주가 앱에 넘기는 출력")
public final class DisplayLog {
    /** 묶음. 차례가 출력의 차례다 */
    public enum Part {
        /** 시스템 로그에서 고른 줄 */ SYSTEM,
        /** 경주 상주의 지난 실행 */ RACE_BEFORE,
        /** 경주 상주의 이번 실행 */ RACE,
        /** 일꾼 상주의 지난 실행 */ WORKER_BEFORE,
        /** 일꾼 상주의 이번 실행 */ WORKER,
        /** 디스플레이 HAL 이 적은 화면 타이밍·클럭·DP 레인 수·bpp */ TIMING;

        private String mark() { return "@" + name().toLowerCase(Locale.ROOT); }
    }

    static final String LOGCAT = "/system/bin/logcat";
    /** 프로그램 하나의 시한: 둘을 더해도 앱이 기다리는 {@link WorkerDoor#READ_MS} 안이다 */
    static final long EXEC_MS = 3_000;
    /** 상주의 기록 한 벌에서 담는 줄, 타이밍 줄의 상한 */
    static final int RECORD_LINES = 200, TIMING_LINES = 40;

    /** SurfaceFlinger 전체 덤프의 HAL 칸. 수만 꺼낸다: 같은 덤프에 앱의 이름과 창의 제목이 있다 */
    private static final Pattern TIMING = Pattern.compile("(?i)(?<![a-z_])(h_total|v_total|clk(?:_?khz)?|pixel_?clock(?:_?khz)?|(?:num_?)?lanes?(?:_?(?:count|num))?|bpp|fps)\\s*[:=]\\s*(\\d+(?:\\.\\d+)?)(?![\\w])");

    private DisplayLog() { }

    /**
     * 모은다.
     *
     * @param phone 상주가 폰에 닿는 길
     * @return 묶음들을 이은 글
     */
    static String collect(WorkerJobs.Phone phone) {
        StringBuilder b = new StringBuilder();
        List<String> logcat = new ArrayList<>(List.of(LOGCAT, "-d", "-b", "main,system,crash", "-v", "threadtime", "-v", "uid"));
        logcat.addAll(DisplayPick.filter());
        WorkerDoor.Done system = phone.lines(logcat, EXEC_MS, DisplayPick::pick, DisplayPick.MAX_LINES);
        // 시한에 끊겼어도 그때까지 고른 줄은 쓴다
        if (system.exit() == 0 || !system.out().isEmpty()) put(b, Part.SYSTEM, system.out());
        record(b, Part.RACE_BEFORE, phone.read(ResidentLog.previous(ResidentLog.RACE)));
        record(b, Part.RACE, phone.read(ResidentLog.RACE));
        record(b, Part.WORKER_BEFORE, phone.read(ResidentLog.previous(ResidentLog.WORKER)));
        record(b, Part.WORKER, phone.read(ResidentLog.WORKER));
        WorkerDoor.Done sf = phone.lines(List.of(WorkerJobs.DUMPSYS, "-t", String.valueOf(EXEC_MS / 1000), "SurfaceFlinger"), EXEC_MS, DisplayLog::timing, TIMING_LINES);
        if (!sf.out().isEmpty()) put(b, Part.TIMING, sf.out());
        return b.toString();
    }

    private static void record(StringBuilder b, Part p, String text) {
        if (text != null) put(b, p, tail(text, UnaryOperator.identity(), RECORD_LINES));
    }

    private static void put(StringBuilder b, Part p, String text) {
        b.append(p.mark()).append('\n').append(text);
        if (!text.isEmpty() && !text.endsWith("\n")) b.append('\n');
    }

    /**
     * 덤프 한 줄에서 타이밍의 수만.
     *
     * @param line SurfaceFlinger 덤프의 한 줄
     * @return {@code h_total=2720 clk=497,750} 꼴, 타이밍 줄이 아니면 null. 여섯 자리 수는 보고가 페어링 코드로 보고 지우므로 세 자리마다 끊는다
     */
    static String timing(String line) {
        Matcher m = TIMING.matcher(line);
        StringBuilder b = new StringBuilder();
        boolean clock = false;
        while (m.find()) {
            String key = m.group(1).toLowerCase(Locale.ROOT);
            clock |= !key.equals("fps") && !key.equals("bpp");   // 이 둘은 앱의 창 줄에도 있다
            b.append(b.length() > 0 ? " " : "").append(key).append('=').append(DisplayPick.grouped(m.group(2)));
        }
        return clock ? b.toString() : null;
    }

    /** 글의 줄마다 고쳐(null 이면 버림) 끝의 max 줄 */
    static String tail(String text, UnaryOperator<String> line, int max) {
        Tail t = new Tail(line, max);
        for (String l : text.split("\n")) t.add(l);
        return t.text();
    }

    /** 흘러오는 줄에서 고른 것의 끝쪽만 쥔다: 로그 버퍼 전체를 메모리에 두지 않는다 */
    static final class Tail {
        private final UnaryOperator<String> line;
        private final int max;
        private final java.util.ArrayDeque<String> kept = new java.util.ArrayDeque<>();

        Tail(UnaryOperator<String> line, int max) { this.line = line; this.max = max; }

        void add(String l) {
            String s = l.isEmpty() ? null : line.apply(l);
            if (s == null) return;
            if (kept.size() == max) kept.pollFirst();
            kept.addLast(s);
        }

        String text() { return kept.isEmpty() ? "" : String.join("\n", kept) + "\n"; }
    }

    /**
     * 상주의 출력을 묶음으로 되읽는다.
     *
     * @param out {@link #collect} 의 글
     * @return 묶음 → 줄들. 읽지 못한 묶음은 없고, 읽었는데 빈 묶음은 빈 목록이다
     */
    public static Map<Part, List<String>> parse(String out) {
        Map<Part, List<String>> parts = new EnumMap<>(Part.class);
        List<String> at = null;
        for (String l : out.split("\n")) {
            Part head = null;
            for (Part p : Part.values()) if (p.mark().equals(l)) head = p;
            if (head != null) parts.put(head, at = new ArrayList<>());
            else if (at != null && !l.isEmpty()) at.add(l);
        }
        return parts;
    }
}
