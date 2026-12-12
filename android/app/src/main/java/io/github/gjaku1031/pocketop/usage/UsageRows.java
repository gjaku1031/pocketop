package io.github.gjaku1031.pocketop.usage;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.moonlight.StreamUsage;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 폰 사용량 패널(#283)의 막대와 줄: 표본({@link UsageSnapshot})과 문라이트 스트림 수({@link StreamUsage})를 보일 글·막대로.
 * 맨 위 한 줄에 CPU·GPU·메모리 막대 셋 ({@link #meters}, #464 사용자 12-08: 막대 안에 색과 숫자), 그 아래 온도·스트림·셸 권한 안내 줄 ({@link #of}).
 * 모니터 줄(fps·끊김)은 #464 에서 뺐다: 데스크탑이 화면이 바뀔 때만 그리는 것까지 끊김으로 세어 부정확했다 (12-08 '끊김 307/10초').
 * 배터리는 시계 줄 끝의 배터리 아이콘 ({@link BatteryBadge}). 그리기({@code ui.UsageView})는 이 값을 그대로 그리기만 한다.
 * 안드로이드 API 를 쓰지 않는다 (JVM 시험).
 */
public final class UsageRows {
    private UsageRows() { }

    /** 글 색의 뜻 (그리는 쪽이 색으로): 보통, 주의, 나쁨, 흐림(모름·없음) */
    public enum Tone { TEXT, WARN, BAD, DIM }

    /**
     * 막대 하나 (CPU·GPU·메모리). total 은 폰 전체 0~1, part 는 그 안의 Deck(+우분투) 몫 0~1 (메모리는 우분투), 모르면 NaN.
     * text 는 막대 안 숫자: CPU·GPU 는 폰 전체 % ('46%', Deck 몫은 진한 색 구간으로만, #474), 메모리는 전체 사용량 ('6.7G'). 모르면 '—'
     */
    public record Meter(String label, float total, float part, String text, Tone tone) { }

    /**
     * 막대 밖의 한 줄 (온도·스트림·안내). value 는 이름 바로 뒤의 주된 글, note 는 그 뒤의 덧붙임. 이름이 빈 줄은 안내 (작게)
     */
    public record Row(String label, String value, Tone valueTone, String note, Tone noteTone) { }

    /** 맨 위 한 줄의 막대 셋: CPU · GPU · 메모리 */
    public static List<Meter> meters(UsageSnapshot s) {
        List<Meter> out = new ArrayList<>();
        out.add(new Meter("CPU", frac(s.phoneCpu), frac(s.deckCpu), pct(s.phoneCpu), tone(s.phoneCpu)));
        out.add(new Meter("GPU", frac(s.phoneGpu), frac(s.deckGpu), pct(s.phoneGpu), tone(s.phoneGpu)));
        boolean mem = s.memTotalKb > 0 && s.memUsedKb >= 0;
        out.add(new Meter(Texts.get(R.string.usage_memory), mem ? (float) s.memUsedKb / s.memTotalKb : Float.NaN,
                mem && s.ubuntuKb >= 0 ? Math.min(1f, (float) s.ubuntuKb / s.memTotalKb) : Float.NaN,
                mem ? gb(s.memUsedKb) + "G" : "—", mem ? Tone.TEXT : Tone.DIM));
        return out;
    }

    /**
     * 막대 아래 줄: 온도, 문라이트면 스트림(fps 를 붙인다: 디코더 값이라 정확, #464 결정 11), 셸이 없으면 그 까닭.
     * stream 은 문라이트가 영상을 받는 동안만 (아니면 null)
     */
    public static List<Row> of(UsageSnapshot s, StreamUsage stream) {
        List<Row> rows = new ArrayList<>();
        rows.add(new Row(Texts.get(R.string.usage_temperature), Texts.get(R.string.usage_temperatures, deg(s.apC), deg(s.skinC)),
                Float.isNaN(s.apC) && Float.isNaN(s.skinC) ? Tone.DIM : Tone.TEXT, thermal(s.thermalStatus), thermalTone(s.thermalStatus)));
        if (stream != null) rows.add(stream(stream));
        if (s.shellNote != null) rows.add(new Row("", Texts.get(R.string.usage_shell, s.shellNote), Tone.DIM, "", Tone.DIM));
        return rows;
    }

    private static Row stream(StreamUsage u) {
        float lat = u.latencyMs();
        String loss = Float.isNaN(u.lossPct()) ? "—" : String.format(Locale.US, "%.1f%%", u.lossPct());
        String fps = Float.isNaN(u.fps()) ? "— fps" : Math.round(u.fps()) + " fps";
        return new Row(Texts.get(R.string.usage_stream), Texts.get(R.string.usage_stream_value, fps, ms(lat)), Float.isNaN(lat) ? Tone.DIM : Tone.TEXT,
                Texts.get(R.string.usage_stream_note, ms(u.rttMs()), loss),
                Float.isNaN(u.lossPct()) ? Tone.DIM : u.lossPct() >= 2 ? Tone.BAD : u.lossPct() > 0 ? Tone.WARN : Tone.TEXT);
    }

    /** 막대 안 숫자: 폰 전체 % ('21%', #474 사용자 12-09: '21/8' 은 뜻을 알기 어렵다). Deck 몫은 진한 색 구간으로만. 모르면 '—' */
    static String pct(float v) { return Float.isNaN(v) ? "—" : Math.round(v) + "%"; }

    // ================= 글 =================
    static float frac(float pct) { return Float.isNaN(pct) ? Float.NaN : Math.max(0, Math.min(1, pct / 100)); }

    /** 쓰는 정도가 높으면 주의 (90% 이상) */
    static Tone tone(float pct) { return Float.isNaN(pct) ? Tone.DIM : pct >= 90 ? Tone.WARN : Tone.TEXT; }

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

    static Tone thermalTone(int status) { return status >= 3 ? Tone.BAD : status >= 1 ? Tone.WARN : Tone.DIM; }
}
