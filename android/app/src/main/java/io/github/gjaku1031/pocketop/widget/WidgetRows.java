package io.github.gjaku1031.pocketop.widget;

import io.github.gjaku1031.pocketop.widget.Widget.Shape;
import io.github.gjaku1031.pocketop.widget.WidgetEngine.Shown;
import io.github.gjaku1031.pocketop.widget.WidgetValue.Bar;
import io.github.gjaku1031.pocketop.widget.WidgetValue.Line;
import io.github.gjaku1031.pocketop.widget.WidgetValue.Tone;

import java.util.ArrayList;
import java.util.List;

/** 위젯을 화면의 줄과 막대로 옮기는 규칙. 그리기({@code PhoneWidgets}·{@code ui})는 이 값을 그대로 그린다 */
public final class WidgetRows {
    private WidgetRows() { }

    /** 한 줄을 다 쓰는 모양 */
    public static boolean wide(Shape s) { return s == Shape.BAR || s == Shape.BARS || s == Shape.LIST || s == Shape.GRAPH; }

    /** 그 자리에 그릴 수 있나 (규격 3.6). 머리줄은 한 줄이라 막대·그래프·목록은 못 그리고, 데스크탑 막대는 짧은 막대까지 그린다. 바탕은 모두 그린다 */
    public static boolean fits(Widget w) {
        return switch (w.slot()) {
            case PHONE_SIDE, DESKTOP -> true;
            case PHONE_TOP -> !wide(w.shape());
            case BAR_START, BAR_END -> w.shape() != Shape.GRAPH && w.shape() != Shape.LIST;
        };
    }

    /**
     * 오른쪽 칸의 줄 나누기. 아이콘·칩·배터리는 작아서 바로 앞 글 위젯의 줄 끝에 붙는다 (시계 줄 끝의 배터리). 앞이 글이 아니면 새 줄을 연다
     */
    public static List<List<Widget>> of(List<Widget> widgets) {
        List<List<Widget>> rows = new ArrayList<>();
        boolean joins = false;
        for (Widget w : widgets) {
            boolean small = !wide(w.shape()) && w.shape() != Shape.TEXT;
            if (!small || !joins) rows.add(new ArrayList<>());
            rows.get(rows.size() - 1).add(w);
            joins = !wide(w.shape());
        }
        return rows;
    }

    /** {@link Shape#BAR}·{@link Shape#BARS} 의 막대. 막대를 내지 않은 명령은 값 하나가 막대 하나다 */
    public static List<Bar> bars(Shown s) {
        WidgetValue v = s.value();
        if (s.stopped() || s.widget().shape() == Shape.LIST) return List.of();
        if (s.widget().shape() == Shape.BARS && !v.bars().isEmpty()) return v.bars();
        return List.of(new Bar(label(s), v.value(), Float.NaN, v.text(), v.tone()));
    }

    /**
     * 막대 밖의 줄: {@link Shape#LIST} 의 줄, 멈춘 위젯의 경고.
     *
     * @param stopped 멈춘 위젯에 보일 글
     */
    public static List<Line> lines(Shown s, String stopped) {
        WidgetValue v = s.value();
        if (s.stopped()) return List.of(new Line(label(s), stopped, Tone.WARN, "", Tone.MUTED));
        if (s.widget().shape() != Shape.LIST) return List.of();
        return v.lines().isEmpty() ? List.of(new Line(label(s), v.text(), v.tone(), "", Tone.MUTED)) : v.lines();
    }

    private static String label(Shown s) { return s.widget().label() == null ? "" : s.widget().label(); }
}
