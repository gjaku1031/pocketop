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

    /**
     * 한 줄을 다 쓰는 모양인가.
     *
     * @param s 모양
     * @return 막대·목록이면 true
     */
    public static boolean wide(Shape s) { return s == Shape.BARS || s == Shape.LIST; }

    /**
     * 오른쪽 칸의 줄 나누기. 배터리는 작아서 바로 앞 글 위젯의 줄 끝에 붙는다 (시계 줄 끝의 배터리). 앞이 글이 아니면 새 줄을 연다.
     *
     * @param widgets 놓인 차례의 위젯
     * @return 줄마다의 위젯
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

    /**
     * {@link Shape#BARS} 의 막대. 막대를 내지 않은 값은 값 하나가 막대 하나다.
     *
     * @param s 위젯과 값
     * @return 그릴 막대. 목록이면 빈 것
     */
    public static List<Bar> bars(Shown s) {
        WidgetValue v = s.value();
        if (s.widget().shape() == Shape.LIST) return List.of();
        if (!v.bars().isEmpty()) return v.bars();
        return List.of(new Bar(label(s), v.value(), Float.NaN, v.text(), v.tone()));
    }

    /**
     * 막대 밖의 줄: {@link Shape#LIST} 의 줄.
     *
     * @param s 위젯과 값
     * @return 그릴 줄. 목록이 아니면 빈 것
     */
    public static List<Line> lines(Shown s) {
        WidgetValue v = s.value();
        if (s.widget().shape() != Shape.LIST) return List.of();
        return v.lines().isEmpty() ? List.of(new Line(label(s), v.text(), v.tone(), "", Tone.MUTED)) : v.lines();
    }

    private static String label(Shown s) { return s.widget().label() == null ? "" : s.widget().label(); }
}
