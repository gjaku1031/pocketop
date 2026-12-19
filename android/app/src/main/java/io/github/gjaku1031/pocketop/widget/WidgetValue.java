package io.github.gjaku1031.pocketop.widget;

import io.github.gjaku1031.pocketop.usage.BatteryBadge;

import java.util.List;

/**
 * 위젯이 보일 값. 모양마다 쓰는 것만 본다. 색은 값이 정하지 않고 뜻({@link Tone})만 준다: 색은 테마의 것이다.
 *
 * @param text  글
 * @param value 0~1, 모르면 NaN (막대 하나로 그릴 때, 배터리)
 * @param bars  {@code BARS} 의 막대
 * @param lines {@code LIST} 의 줄
 * @param badge {@code BATTERY} 의 그림, 없으면 null
 */
public record WidgetValue(String text, float value, Tone tone, List<Bar> bars, List<Line> lines, BatteryBadge badge) {
    /** 색의 뜻 */
    public enum Tone { NORMAL, MUTED, OK, WARN, BAD }

    /**
     * 막대 하나. total 은 채우는 만큼 0~1, part 는 그 안에 진하게 겹칠 몫 0~1. 모르면 NaN.
     * text 는 막대 안 오른쪽의 글
     */
    public record Bar(String label, float total, float part, String text, Tone tone) { }

    /** 한 줄. value 는 이름 뒤의 주된 글, note 는 그 뒤의 덧붙임. 이름이 빈 줄은 안내다 (작게) */
    public record Line(String label, String value, Tone valueTone, String note, Tone noteTone) { }

    public static final String DASH = "—";
    /** 아직 모르거나 낼 수 없는 값 (앱이 모르는 원천) */
    public static final WidgetValue NONE = new WidgetValue(DASH, Float.NaN, Tone.MUTED, List.of(), List.of(), null);

    public WidgetValue {
        bars = List.copyOf(bars);
        lines = List.copyOf(lines);
    }

    /**
     * 글 하나.
     *
     * @param text 글
     * @return 보통 색의 글
     */
    public static WidgetValue text(String text) { return of(text, Float.NaN, Tone.NORMAL); }

    /**
     * 글과 값 하나.
     *
     * @param text  글
     * @param value 0~1, 모르면 NaN
     * @param tone  색의 뜻
     * @return 값
     */
    public static WidgetValue of(String text, float value, Tone tone) {
        return new WidgetValue(text, value, tone, List.of(), List.of(), null);
    }

    /**
     * 막대와 줄.
     *
     * @param bars  막대
     * @param lines 줄
     * @return 값
     */
    public static WidgetValue panel(List<Bar> bars, List<Line> lines) {
        return new WidgetValue("", Float.NaN, Tone.NORMAL, bars, lines, null);
    }
}
