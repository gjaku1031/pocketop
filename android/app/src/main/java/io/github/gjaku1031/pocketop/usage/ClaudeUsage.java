package io.github.gjaku1031.pocketop.usage;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Claude 사용량 한도들 (이슈 #35). 출처는 게스트에서 도는 사용량 스크립트의 {@code json} 출력 ({@link GuestClaudeUsage}, 원본 tools/usage).
 * 한도는 제공자(claude)·이름(5h·7d·"Fable 7d")·사용률·리셋 시각. 모니터 상단 바에는 Claude 5h·7d 한 줄로 보인다 (#337).
 * 리셋 시각은 스크립트를 돌린 기기 시계의 절대 시각이고, 남은 시간은 서버의 "now" 에서 받은 뒤 흐른 시간(단조 시계)을 더해 잰다.
 * 그래서 폰·서버 시계가 달라도 어긋나지 않고, 같은 창이면 폴링마다 값이 같다.
 * 시간 기준은 늘 부르는 쪽이 넘기는 nowMs (단조 시계 ms) 하나다.
 * 안드로이드 API 를 쓰지 않는 순수 로직 (단위 테스트 대상). JSON 글자 → Map 바꾸기만
 * 부르는 쪽({@link Decoder})이 맡는다: org.json 은 JVM 단위 테스트에서 동작하지 않는 껍데기라서.
 */
public final class ClaudeUsage {
    /** 한도 하나: 제공자(claude), 짧은 이름(5h·7d), 사용률 %, 리셋 시각 (서버 epoch 초, 모르거나 지났으면 -1) */
    public static final class Limit {
        public final String provider, label;
        public final double pct;
        public final long resetsAt;
        public Limit(String provider, String label, double pct, long resetsAt) {
            this.provider = provider; this.label = label; this.pct = pct; this.resetsAt = resetsAt;
        }
        @Override public boolean equals(Object o) {
            if (!(o instanceof Limit)) return false;
            Limit l = (Limit) o;
            return pct == l.pct && resetsAt == l.resetsAt && provider.equals(l.provider) && label.equals(l.label);
        }
        @Override public int hashCode() { return Objects.hash(provider, label, pct, resetsAt); }
    }

    /** 제공자와 그 한도들 (스크립트가 준 순서) */
    public static final class Provider {
        public final String name;
        public final List<Limit> limits;
        Provider(String name, List<Limit> limits) {
            this.name = name; this.limits = Collections.unmodifiableList(limits);
        }
        @Override public boolean equals(Object o) {
            return o instanceof Provider && name.equals(((Provider) o).name) && limits.equals(((Provider) o).limits);
        }
        @Override public int hashCode() { return Objects.hash(name, limits); }
    }

    /** JSON 글자 → Map (JSON null 은 Java null, 배열은 List, 숫자는 Number). 깨진 글자면 예외 */
    public interface Decoder { Map<String, Object> decode(String json) throws Exception; }

    public final List<Limit> limits;
    /** 스크립트가 출력한 때의 서버 시각 (epoch 초) */
    public final long serverNow;
    /** 그때 마지막 동기화 후 지난 초 (모르면 -1) */
    public final long syncedAgoSec;
    /** 스크립트의 마지막 API 조회 결과 ("ok", "429", 예외 이름 …, 모르면 빈 글자) */
    public final String status;
    /** 받은 시각 (단조 시계 ms) */
    public final long receivedMs;
    /** 이번 폴링이 실패함 (스크립트 실패·빈 출력·깨진 출력). 값은 이전 것을 그대로 보인다 */
    public final boolean failed;

    public ClaudeUsage(List<Limit> limits, long serverNow, long syncedAgoSec, String status, long receivedMs, boolean failed) {
        this.limits = Collections.unmodifiableList(new ArrayList<>(limits));
        this.serverNow = serverNow;
        this.syncedAgoSec = syncedAgoSec;
        this.status = status == null ? "" : status;
        this.receivedMs = receivedMs;
        this.failed = failed;
    }

    /**
     * 스크립트 출력 해석. 빈 출력(스크립트가 실패하면 빈 줄을 낸다)은 null, 깨진 JSON 은 decoder 의 예외.
     * 둘 다 부르는 쪽이 {@link #failedAfter} 로 실패를 표시한다.
     * 제공자·이름·사용률이 빠진 한도는 건너뛴다. synced_ago 가 음수(저장소 시계가 앞섬)면 0 으로 본다.
     * now 가 없으면(예전 스크립트) resets_in 을 now=0 기준 리셋 시각으로 쓴다.
     */
    public static ClaudeUsage parse(String out, long receivedMs, Decoder decoder) throws Exception {
        if (out == null || out.trim().isEmpty()) return null;
        Map<String, Object> d = decoder.decode(out.trim());
        Object nowV = d.get("now");
        boolean hasNow = nowV instanceof Number;
        long serverNow = hasNow ? ((Number) nowV).longValue() : 0;
        List<Limit> limits = new ArrayList<>();
        Object a = d.get("limits");
        if (a instanceof List) for (Object o : (List<?>) a) {
            if (!(o instanceof Map)) continue;
            Map<?, ?> l = (Map<?, ?>) o;
            Object provider = l.get("provider"), label = l.get("label"), pct = l.get("pct");
            if (!nonEmpty(provider) || !nonEmpty(label) || !(pct instanceof Number)) continue;
            double p = ((Number) pct).doubleValue();
            if (Double.isNaN(p)) continue;
            Object rst = hasNow ? l.get("resets_at") : l.get("resets_in");
            limits.add(new Limit((String) provider, (String) label, p, rst instanceof Number ? ((Number) rst).longValue() : -1));
        }
        Object ago = d.get("synced_ago"), status = d.get("status");
        return new ClaudeUsage(limits, serverNow, ago instanceof Number ? Math.max(0, ((Number) ago).longValue()) : -1,
                status instanceof String ? (String) status : "", receivedMs, false);
    }

    private static boolean nonEmpty(Object o) { return o instanceof String && !((String) o).isEmpty(); }

    /** 폴링 실패: 이전 값(없으면 빈 값)을 그대로 두고 실패 표시만 붙인다 */
    public static ClaudeUsage failedAfter(ClaudeUsage prev, long nowMs) {
        if (prev == null) return new ClaudeUsage(Collections.emptyList(), 0, -1, "", nowMs, true);
        if (prev.failed) return prev;
        return new ClaudeUsage(prev.limits, prev.serverNow, prev.syncedAgoSec, prev.status, prev.receivedMs, true);
    }

    /** 제공자마다 묶음. 제공자 순서는 처음 나온 순서 */
    public List<Provider> providers() {
        Map<String, List<Limit>> by = new LinkedHashMap<>();
        for (Limit l : limits) {
            List<Limit> list = by.get(l.provider);
            if (list == null) by.put(l.provider, list = new ArrayList<>());
            list.add(l);
        }
        List<Provider> out = new ArrayList<>();
        for (Map.Entry<String, List<Limit>> e : by.entrySet()) out.add(new Provider(e.getKey(), e.getValue()));
        return out;
    }

    /** 받은 뒤 흐른 초 */
    private long elapsedSec(long nowMs) { return Math.max(0, nowMs - receivedMs) / 1000; }

    /** nowMs 기준 리셋까지 남은 시간 글자 (리셋 시각을 모르면 —) */
    public String resetAt(Limit l, long nowMs) {
        if (l.resetsAt < 0) return "—";
        return remaining(Math.max(0, l.resetsAt - (serverNow + elapsedSec(nowMs))));
    }

    /**
     * 리셋 시각을 벽시계로 (#421 B6: 데스크탑 위젯이 남은 시간을 스스로 센다). 모르면 -1.
     * nowMs = elapsedRealtime, wallNow = 그때의 벽시계 ms
     */
    public long resetWall(Limit l, long nowMs, long wallNow) {
        if (l.resetsAt < 0) return -1;
        return wallNow + (l.resetsAt - (serverNow + elapsedSec(nowMs))) * 1000;
    }

    /** 마지막 동기화를 벽시계로 (#421 B6). 기록이 없으면 -1 */
    public long syncedWall(long nowMs, long wallNow) {
        return syncedAgoSec < 0 ? -1 : wallNow - (syncedAgoSec + elapsedSec(nowMs)) * 1000;
    }

    /** 동기화 줄의 앞 (실패면 "실패 · ")·뒤 (스크립트 쪽 조회 실패면 " · 429" 등): {@link #syncedAt} 의 'n분 전' 둘레 */
    public String syncedBefore() { return failed ? Texts.get(R.string.synced_failed) + " · " : ""; }
    public String syncedAfter() { return failed ? "" : statusNote(status); }

    /** nowMs 기준 동기화 줄: "3분 전" · 실패면 "실패 · 3분 전" (보이는 값이 얼마나 묵었는지) */
    public String syncedAt(long nowMs) {
        long ago = syncedAgoSec < 0 ? -1 : syncedAgoSec + elapsedSec(nowMs);
        if (failed) return Texts.get(R.string.synced_failed) + (ago < 0 ? "" : " · " + ago(ago));
        return synced(ago, status);
    }

    /** 리셋까지 남은 시간: 12m · 3h12m · 1d2h (1분 미만은 <1m) */
    public static String remaining(long sec) {
        long m = Math.max(0, sec) / 60;
        if (m < 1) return "<1m";
        if (m < 60) return m + "m";
        long h = m / 60;
        if (h < 24) return h + "h" + (m % 60) + "m";
        return (h / 24) + "d" + (h % 24) + "h";
    }

    /**
     * 사람이 Claude Code 로 다시 로그인해야 하는지: 사용량 스크립트가 토큰을 갱신하지 못했다("expired", tools/usage #332)
     * 또는 로그인 기록이 없다("no-token")
     */
    public boolean needsLogin() { return "expired".equals(status) || "no-token".equals(status); }

    /** 지난 시간: 방금 · 3분 전 · 2시간 전 · 1일 전 */
    public static String ago(long sec) {
        if (sec < 60) return Texts.get(R.string.synced_now);
        if (sec < 3600) return Texts.get(R.string.synced_minutes, sec / 60);
        if (sec < 86400) return Texts.get(R.string.synced_hours, sec / 3600);
        return Texts.get(R.string.synced_days, sec / 86400);
    }

    /** 마지막 동기화 글자: "방금" · "3분 전", 스크립트 쪽 조회 실패면 뒤에 " · 429" 등 (사용자 12-05: 설명 없이 짧게) */
    public static String synced(long agoSec, String status) {
        return (agoSec < 0 ? Texts.get(R.string.synced_never) : ago(agoSec)) + statusNote(status);
    }

    private static String statusNote(String status) {
        return status != null && !status.isEmpty() && !"ok".equals(status) ? " · " + status : "";
    }
}
