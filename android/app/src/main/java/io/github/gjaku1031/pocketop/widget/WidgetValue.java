package io.github.gjaku1031.pocketop.widget;

import io.github.gjaku1031.pocketop.usage.BatteryBadge;

import java.util.List;

/**
 * 위젯이 보일 값. 모양마다 쓰는 것만 본다. 색은 값이 정하지 않고 뜻({@link Tone})만 준다: 색은 테마의 것이다.
 *
 * @param text  글
 * @param value 0~1, 모르면 NaN ({@code BAR}·{@code GRAPH})
 * @param icon  아이콘 글자 하나, 없으면 null
 * @param bars  {@code BARS} 의 막대
 * @param lines {@code LIST} 의 줄
 * @param badge {@code BATTERY} 의 그림, 없으면 null
 * @param detail 데스크탑 막대에서 누르면 뜨는 창, 없으면 null
 * @param busy  지금 바쁘다: 확장의 값이면 {@code spin} 을 켰다 (데스크탑 막대에서 아이콘이 돈다), 원천 {@code panes} 면 일하는 에이전트가 있다
 * @param bare  확장이 {@code "label": false} 를 냈다: 데스크탑 막대에서 위젯의 이름을 쓰지 않고 마우스를 올리면 보인다
 */
public record WidgetValue(String text, float value, String icon, Tone tone, List<Bar> bars, List<Line> lines, BatteryBadge badge, Detail detail, boolean busy, boolean bare) {
    /** 색의 뜻. 이름은 규격의 {@code tone} 과 같다 */
    public enum Tone { NORMAL, MUTED, OK, WARN, BAD }

    /**
     * 막대 하나. total 은 채우는 만큼 0~1, part 는 그 안에 진하게 겹칠 몫 0~1. 모르면 NaN.
     * text 는 막대 안 오른쪽의 글
     */
    public record Bar(String label, float total, float part, String text, Tone tone) { }

    /** 한 줄. value 는 이름 뒤의 주된 글, note 는 그 뒤의 덧붙임. 이름이 빈 줄은 안내다 (작게) */
    public record Line(String label, String value, Tone valueTone, String note, Tone noteTone) { }

    /** 창의 내용. title 은 적지 않았으면 빈 글 */
    public record Detail(String title, List<Item> items) {
        public Detail { items = List.copyOf(items); }
    }

    /** 창의 한 줄. value 는 0~1, 막대가 없으면 NaN. label 과 note 는 빈 글일 수 있다 */
    public record Item(String label, float value, String text, Tone tone, String note) { }

    public static final String DASH = "—";
    /** 아직 모르거나 낼 수 없는 값 (우분투가 꺼짐, 앱이 모르는 원천) */
    public static final WidgetValue NONE = new WidgetValue(DASH, Float.NaN, null, Tone.MUTED, List.of(), List.of(), null, null, false, false);

    /** 지금은 보일 것이 없다 (규격 3.6 의 {@code hidden}): 데스크탑 막대에서 칩이 빠진다. 다른 자리에서는 빈 글 */
    public static final WidgetValue HIDDEN = of("", Float.NaN, null, Tone.MUTED);

    public WidgetValue {
        bars = List.copyOf(bars);
        lines = List.copyOf(lines);
    }

    public boolean hidden() { return this == HIDDEN; }

    public static WidgetValue text(String text) { return of(text, Float.NaN, null, Tone.NORMAL); }

    public static WidgetValue of(String text, float value, String icon, Tone tone) {
        return new WidgetValue(text, value, icon, tone, List.of(), List.of(), null, null, false, false);
    }

    public static WidgetValue panel(List<Bar> bars, List<Line> lines) { return panel(bars, lines, false); }

    public static WidgetValue panel(List<Bar> bars, List<Line> lines, boolean busy) {
        return new WidgetValue("", Float.NaN, null, Tone.NORMAL, bars, lines, null, null, busy, false);
    }
}
