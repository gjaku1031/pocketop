package io.github.gjaku1031.pocketop.report;

import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 서버로 가는 크래시 보고 한 건 (#23, docs/report-api.md). 만드는 길은 {@link #of} 하나이고 글은 모두 {@link Redactor} 를 지난다.
 * 안드로이드 API 를 쓰지 않는다 (단위 시험).
 */
final class CrashReport {
    /** 서버가 받는 크기 */
    static final int MAX_BYTES = 512 << 10;
    /** 서버가 크다고 하면 한 번 더 보낼 크기 */
    static final int SMALL_BYTES = 64 << 10;
    /** 담는 로그의 줄 */
    static final int LOG_LINES = 300;

    private final JSONObject json;

    /** 가리지 않은 글로는 만들 수 없게 감춘다 */
    private CrashReport(JSONObject json) { this.json = json; }

    /**
     * 보고에 같이 담는 것.
     * @param channel 업데이트 채널
     * @param device  서버 규약의 칸 이름 → 값. 모르는 것(null)은 빼고 보낸다
     * @param log     죽기 전의 앱 로그 (오래된 것부터)
     */
    record Facts(String channel, Map<String, Object> device, List<String> log) { }

    /** 이 폰이 아는 이름을 다 모으지 못했으면({@link Redactor#complete}) 로그를 빼고 만든다: 사람이 보지 않고 나가는 글이다 */
    static CrashReport of(Crash c, Facts f, Redactor known) throws JSONException {
        Redactor r = known.and(LogPick.names(f.log));
        JSONObject app = new JSONObject().put("version", c.version().name()).put("code", c.version().code()).put("channel", f.channel);
        JSONObject device = new JSONObject();
        for (Map.Entry<String, Object> e : new LinkedHashMap<>(f.device).entrySet()) {
            Object v = e.getValue();
            if (v != null) device.put(e.getKey(), v instanceof String ? clean((String) v, r) : v);
        }
        List<String> log = r.complete() ? f.log.subList(Math.max(0, f.log.size() - LOG_LINES), f.log.size()) : List.of();
        return new CrashReport(new JSONObject().put("schema", 1).put("kind", c.kind().id).put("time", Instant.ofEpochMilli(c.at()).truncatedTo(ChronoUnit.SECONDS).toString())
                .put("app", app).put("device", device).put("process", clean(c.process().isEmpty() ? "main" : c.process(), r)).put("thread", clean(c.thread(), r))
                .put("stack", clean(c.stack(), r)).put("log", String.join("\n", Report.clean(log, r)))).fit(MAX_BYTES);
    }

    private static String clean(String text, Redactor r) { return String.join("\n", Report.clean(Arrays.asList(text.split("\n")), r)); }

    /** {@link #text} 로 저장해 둔 것 */
    static CrashReport saved(String text) throws JSONException { return new CrashReport(new JSONObject(text)); }

    String text() { return json.toString(); }

    byte[] bytes() { return text().getBytes(StandardCharsets.UTF_8); }

    String kind() { return json.optString("kind"); }

    long at() { return Instant.parse(json.optString("time")).toEpochMilli(); }

    /** 크기를 맞춘다: 로그의 오래된 앞쪽부터, 그래도 넘으면 스택의 아래쪽을 뺀다 */
    CrashReport fit(int max) throws JSONException {
        JSONObject o = new JSONObject(text());
        for (String key : new String[]{"log", "stack"}) {
            List<String> lines = new ArrayList<>(Arrays.asList(o.getString(key).split("\n")));
            while (o.toString().getBytes(StandardCharsets.UTF_8).length > max && !lines.isEmpty()) {
                int cut = lines.size() - lines.size() * 3 / 4;
                (key.equals("log") ? lines.subList(0, cut) : lines.subList(lines.size() - cut, lines.size())).clear();
                o.put(key, String.join("\n", lines));
            }
        }
        return new CrashReport(o);
    }
}
