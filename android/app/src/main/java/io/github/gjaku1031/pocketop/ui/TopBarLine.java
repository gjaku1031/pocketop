package io.github.gjaku1031.pocketop.ui;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.connect.MachineStats;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.usage.ClaudeUsage;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * 모니터 상단 바 한 줄의 값 (#334, ADR-0029 결정 3, #372): 오른쪽 [머신 CPU·RAM] [Claude 사용량 5h·7d] [시계].
 * 사용량은 Claude 의 5h·7d 두 막대 (모델별 주간 한도는 누르면 뜨는 창에). 안드로이드 API 를 쓰지 않는다 (TopBarLineTest).
 */
public final class TopBarLine {
    private TopBarLine() { }

    /**
     * 사용량 칩: Claude 5h·7d 막대. 보일 한도도 로그인 알림도 없으면 null (칩을 숨긴다).
     * 이번 폴링이 실패했으면 옛 값 뒤에 ?, 로그인이 풀렸으면 (있으면 마지막 값 뒤에) '로그인 필요'
     */
    public static TopBarMeter usage(ClaudeUsage u) {
        if (u == null) return null;
        List<TopBarMeter.Gauge> g = new ArrayList<>();
        for (String want : new String[]{"5h", "7d"}) {
            ClaudeUsage.Limit l = limit(u, want);
            if (l != null) g.add(new TopBarMeter.Gauge(want, l.pct));
        }
        // 로그인이 풀렸으면 알린다: 빈 상단 바로 두면 왜 비었는지 모른다 (#332)
        if (u.needsLogin()) return new TopBarMeter(null, g, Texts.get(R.string.bar_login), true, true);
        if (g.isEmpty()) return null;
        return new TopBarMeter(null, g, u.failed ? "?" : null, false, true);
    }

    /** Claude 한도 하나 (그 이름이 없으면 null) */
    public static ClaudeUsage.Limit limit(ClaudeUsage u, String label) {
        for (ClaudeUsage.Limit l : u.limits) if ("claude".equals(l.provider) && label.equals(l.label)) return l;
        return null;
    }

    /** 머신 칩: 붙은 머신 이름과 CPU·RAM 막대. 붙은 머신이 없으면 null (칩을 숨긴다). 값이 아직 없으면 빈 막대, 마지막 갱신이 실패면 ? */
    public static TopBarMeter machine(String target, MachineStats s, boolean failing) {
        if (target == null) return null;
        double cpu = s == null ? Double.NaN : s.cpu * 100, ram = s == null ? Double.NaN : s.memFrac() * 100;
        List<TopBarMeter.Gauge> g = new ArrayList<>();
        g.add(new TopBarMeter.Gauge("CPU", cpu));
        g.add(new TopBarMeter.Gauge("RAM", ram));
        return new TopBarMeter(target, g, failing ? "?" : null, false, false);
    }

    /** "12.05 20:10 (토)": 폰의 시간대로 월.일 24시간, 앱 언어의 짧은 요일 (#61). 모니터에서는 데스크탑의 위젯이 같은 꼴로 채운다 */
    public static String clock(long ms) {
        Calendar c = Calendar.getInstance(Locale.US);
        c.setTimeInMillis(ms);
        return String.format(Locale.US, "%02d.%02d %02d:%02d (%s)", c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH),
                c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), c.getDisplayName(Calendar.DAY_OF_WEEK, Calendar.SHORT, Texts.locale()));
    }

    /** 일요일부터 짧은 요일 일곱: 데스크탑의 시계가 {@link #clock} 과 같은 글을 쓰게 넘긴다 */
    public static List<String> days() {
        String[] names = new java.text.DateFormatSymbols(Texts.locale()).getShortWeekdays();
        return List.of(names).subList(Calendar.SUNDAY, Calendar.SATURDAY + 1);
    }

    /**
     * 폰 시간대의 UTC 와의 차이 [지금(ms), 다음에 바뀌는 때(벽시계 ms, 없으면 0), 그 뒤의 차이(ms)] (#61). 데스크탑의 시계가 이것으로
     * 셈한다: 떠 있는 plasmashell 은 시간대가 바뀐 것을 모른다. 다음 것까지 주어 여름 시간이 바뀌는 분에도 맞는다
     */
    public static long[] zone(long ms) {
        TimeZone z = TimeZone.getDefault();
        java.time.zone.ZoneOffsetTransition next = z.toZoneId().getRules().nextTransition(java.time.Instant.ofEpochMilli(ms));
        long now = z.getOffset(ms);
        return next == null ? new long[]{now, 0, now}
                : new long[]{now, next.toEpochSecond() * 1000, next.getOffsetAfter().getTotalSeconds() * 1000L};
    }

    /** "20:10:05" (확인·갱신 시각) */
    public static String time(long ms) {
        Calendar c = Calendar.getInstance(Locale.US);
        c.setTimeInMillis(ms);
        return String.format(Locale.US, "%02d:%02d:%02d", c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), c.get(Calendar.SECOND));
    }
}
