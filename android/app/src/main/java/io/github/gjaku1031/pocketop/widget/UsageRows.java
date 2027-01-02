package io.github.gjaku1031.pocketop.widget;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.moonlight.StreamUsage;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.usage.UsageSnapshot;
import io.github.gjaku1031.pocketop.widget.WidgetValue.Bar;
import io.github.gjaku1031.pocketop.widget.WidgetValue.Line;
import io.github.gjaku1031.pocketop.widget.WidgetValue.Tone;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 폰 사용량 패널의 막대와 줄: 표본({@link UsageSnapshot})과 문라이트 스트림 수({@link StreamUsage})를 보일 글·막대로.
 * 맨 위 한 줄에 CPU·GPU·메모리 막대 셋 ({@link #meters}, 사용자 12-08: 막대 안에 색과 숫자), 그 아래 온도·스트림·셸 권한 안내 줄 ({@link #of}).
 * 모니터 줄(fps·끊김)은 뺐다: 데스크탑이 화면이 바뀔 때만 그리는 것까지 끊김으로 세어 부정확했다 (12-08 '끊김 307/10초').
 * 배터리는 시계 줄 끝의 배터리 아이콘 ({@link io.github.gjaku1031.pocketop.usage.BatteryBadge}). 그리기({@code ui.UsageView})는 이 값을 그대로 그리기만 한다.
 * 안드로이드 API 를 쓰지 않는다 (JVM 시험).
 */
public final class UsageRows {
    private UsageRows() { }

    /**
     * 막대 셋: CPU · GPU · 메모리. 폰 전체의 GPU 를 읽을 길이 없으면 그 막대는 뺀다. 채움은 폰 전체, 겹친 몫은 Pocketop(+우분투) (메모리는 우분투). 글은 CPU·GPU 는 폰 전체 % ('46%', Pocketop 몫은
     * 진한 색 구간으로만), 메모리는 전체 사용량 ('6.7G')
     *
     * @param s 마지막으로 모은 사용량
     * @return 막대 둘이나 셋 (모르는 값은 NaN 과 '—')
     */
    public static List<Bar> meters(UsageSnapshot s) {
        List<Bar> out = new ArrayList<>();
        out.add(new Bar("CPU", frac(s.phoneCpu), frac(s.pocketopCpu), pct(s.phoneCpu), tone(s.phoneCpu)));
        if (!Float.isNaN(s.phoneGpu)) out.add(new Bar("GPU", frac(s.phoneGpu), frac(s.pocketopGpu), pct(s.phoneGpu), tone(s.phoneGpu)));
        boolean mem = s.memTotalKb > 0 && s.memUsedKb >= 0;
        out.add(new Bar(Texts.get(R.string.usage_memory), mem ? (float) s.memUsedKb / s.memTotalKb : Float.NaN,
                mem && s.ubuntuKb >= 0 ? Math.min(1f, (float) s.ubuntuKb / s.memTotalKb) : Float.NaN,
                mem ? gb(s.memUsedKb) + "G" : "—", mem ? Tone.NORMAL : Tone.MUTED));
        return out;
    }

    /**
     * 막대 아래 줄: 온도, 문라이트면 스트림(fps 를 붙인다: 디코더 값이라 정확하다), 셸이 없으면 그 까닭.
     * stream 은 문라이트가 영상을 받는 동안만 (아니면 null)
     *
     * @param s      마지막으로 모은 사용량
     * @param stream 스트림 값, 문라이트가 영상을 받지 않으면 null
     * @return 보일 줄들 (온도는 늘, 스트림·셸 줄은 있을 때만)
     */
    public static List<Line> of(UsageSnapshot s, StreamUsage stream) {
        List<Line> rows = new ArrayList<>();
        rows.add(new Line(Texts.get(R.string.usage_temperature), Texts.get(R.string.usage_temperatures, deg(s.apC), deg(s.skinC)),
                Float.isNaN(s.apC) && Float.isNaN(s.skinC) ? Tone.MUTED : Tone.NORMAL, thermal(s.thermalStatus), thermalTone(s.thermalStatus)));
        if (stream != null) rows.add(stream(stream));
        if (s.shellNote != null) rows.add(new Line("", Texts.get(R.string.usage_shell, s.shellNote), Tone.MUTED, "", Tone.MUTED));
        return rows;
    }

    private static Line stream(StreamUsage u) {
        float lat = u.latencyMs();
        String loss = Float.isNaN(u.lossPct()) ? "—" : String.format(Locale.US, "%.1f%%", u.lossPct());
        String fps = Float.isNaN(u.fps()) ? "— fps" : Math.round(u.fps()) + " fps";
        return new Line(Texts.get(R.string.usage_stream), Texts.get(R.string.usage_stream_value, fps, ms(lat)), Float.isNaN(lat) ? Tone.MUTED : Tone.NORMAL,
                Texts.get(R.string.usage_stream_note, ms(u.rttMs()), loss),
                Float.isNaN(u.lossPct()) ? Tone.MUTED : u.lossPct() >= 2 ? Tone.BAD : u.lossPct() > 0 ? Tone.WARN : Tone.NORMAL);
    }

    /** 막대 안 숫자: 폰 전체 % ('21%', 사용자 12-09: '21/8' 은 뜻을 알기 어렵다). Pocketop 몫은 진한 색 구간으로만. 모르면 '—' */
    static String pct(float v) { return Float.isNaN(v) ? "—" : Math.round(v) + "%"; }

    // ================= 글 =================
    static float frac(float pct) { return Float.isNaN(pct) ? Float.NaN : Math.max(0, Math.min(1, pct / 100)); }

    /** 쓰는 정도가 높으면 주의 (90% 이상) */
    static Tone tone(float pct) { return Float.isNaN(pct) ? Tone.MUTED : pct >= 90 ? Tone.WARN : Tone.NORMAL; }

    /** kB → GB 소수 한 자리 (1024 단위: 안드로이드 설정의 메모리와 같다) */
    static String gb(long kb) { return String.format(Locale.US, "%.1f", kb / 1024f / 1024f); }

    static String deg(float c) { return Float.isNaN(c) ? "—" : Math.round(c) + "°"; }

    static String ms(float v) { return Float.isNaN(v) ? "—" : Math.round(v) + "ms"; }

    /** PowerManager 의 열 상태 (THERMAL_STATUS_*): 0 이면 빈 글 */
    static String thermal(int status) {
        switch (status) {
            case 1: return Texts.get(R.string.usage_thermal_light);
            case 2: return Texts.get(R.string.usage_thermal_moderate);
            case 3: return Texts.get(R.string.usage_thermal_severe);
            case 4: case 5: case 6: return Texts.get(R.string.usage_thermal_critical);
            default: return "";
        }
    }

    static Tone thermalTone(int status) { return status >= 3 ? Tone.BAD : status >= 1 ? Tone.WARN : Tone.MUTED; }
}
