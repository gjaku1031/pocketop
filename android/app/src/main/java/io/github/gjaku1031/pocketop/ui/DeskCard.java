package io.github.gjaku1031.pocketop.ui;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.widget.Widget.Shape;
import io.github.gjaku1031.pocketop.widget.WidgetEngine;
import io.github.gjaku1031.pocketop.widget.WidgetRows;
import io.github.gjaku1031.pocketop.widget.WidgetValue;
import io.github.gjaku1031.pocketop.widget.WidgetValue.Tone;

import java.util.ArrayList;
import java.util.List;

/**
 * 데스크탑 바탕 위 위젯 하나의 카드 (규격 3.6 의 {@code desktop}, #160). 막대의 칩({@link WidgetChip})과 같은 그리기 목록이고 게스트의 같은 위젯이 그린다.
 * 폭은 늘 {@link #W} 이고 높이는 값이 정한다. 줄과 막대는 칩의 창과 같은 모양이다. 안드로이드 API 를 쓰지 않는다 (DeskCardTest).
 *
 * @param press 누르면 할 일이 있다 (창이 있으면 창이 열린다)
 * @param panel 누르면 뜨는 창. 값이 {@code detail} 을 내지 않았으면 null
 */
public record DeskCard(String id, float h, PaintOps ops, boolean press, DesktopBar.PanelOps panel) {
    static final float W = 300, PAD = 14, RADIUS = 12;
    private static final float TITLE_H = 24, BIG = 22, BIG_H = 32, GRAPH_H = 56;
    private static final PocketopPaint.Weight REG = PocketopPaint.Weight.REGULAR, M = PocketopPaint.Weight.MEDIUM, B = PocketopPaint.Weight.BOLD;

    private interface Inner { float draw(PaintOps p); }

    /** @param tap 확장이 누르면 할 일을 적었다 */
    public static DeskCard of(PocketopPaint measure, WidgetEngine.Shown s, boolean tap) {
        DesktopBar.PanelOps panel = WidgetChip.panel(measure, s);
        return card(measure, s.widget().id(), p -> draw(p, s), tap || s.stopped() || panel != null, panel);
    }

    /** 놓았는데 보일 위젯이 없다: 어디서 고르는지 */
    public static DeskCard empty(PocketopPaint measure) {
        return card(measure, "", p -> {
            float y = PAD - 4;
            for (String line : Texts.get(R.string.desk_empty).split("\n")) {
                p.text(p.fit(line, W - 2 * PAD, 13, REG), PAD, y + 15, 13, REG, Palette.SUBTEXT0, false);
                y += WidgetChip.ROW_H;
            }
            return y + PAD - 4;
        }, false, null);
    }

    private static DeskCard card(PocketopPaint measure, String id, Inner inner, boolean press, DesktopBar.PanelOps panel) {
        float h = inner.draw(new PaintOps(measure));   // 바탕이 먼저 그려져야 해서 높이부터 잰다
        PaintOps p = new PaintOps(measure);
        p.fillRound(0, 0, W, h, RADIUS, Palette.BASE);
        inner.draw(p);
        return new DeskCard(id, h, p, press, panel);
    }

    /** 높이를 돌려준다 */
    private static float draw(PaintOps p, WidgetEngine.Shown s) {
        String label = s.widget().label() == null ? "" : s.widget().label();
        WidgetValue v = s.value();
        if (s.stopped()) return rows(p, label, List.of(hint(Texts.get(R.string.widget_stopped), Tone.WARN)));
        Shape shape = s.widget().shape();
        return switch (shape) {
            case BAR, BARS -> {
                List<WidgetValue.Bar> bars = WidgetRows.bars(s);
                List<WidgetValue.Item> items = new ArrayList<>();
                for (WidgetValue.Bar b : bars) items.add(new WidgetValue.Item(b.label(), b.total(), b.text(), b.tone(), ""));
                yield rows(p, shape == Shape.BARS && !v.bars().isEmpty() ? label : "", items);   // 막대 하나에는 이름이 이미 붙는다 (WidgetRows.bars)
            }
            case LIST -> {
                List<WidgetValue.Item> items = new ArrayList<>();
                for (WidgetValue.Line l : WidgetRows.lines(s, "")) items.add(l.label().isEmpty() ? hint(l.value(), l.valueTone()) : new WidgetValue.Item(l.label(), Float.NaN, l.value(), l.valueTone(), l.note()));
                yield rows(p, v.lines().isEmpty() ? "" : label, items);
            }
            case GRAPH -> graph(p, label, v, s.history());
            default -> big(p, label, v, shape != Shape.TEXT, shape != Shape.ICON);
        };
    }

    private static WidgetValue.Item hint(String text, Tone tone) { return new WidgetValue.Item(text, Float.NaN, "", tone, ""); }

    private static float rows(PaintOps p, String title, List<WidgetValue.Item> items) { return WidgetChip.detail(p, new WidgetValue.Detail(title, items), W); }

    /** 이름 아래에 큰 아이콘과 글 */
    private static float big(PaintOps p, String label, WidgetValue v, boolean icon, boolean text) {
        float x = PAD, y = PAD - 4;
        if (!label.isEmpty()) {
            p.text(p.fit(label, W - 2 * PAD, 13, M), x, y + 15, 13, M, Palette.OVERLAY0, false);
            y += TITLE_H;
        }
        boolean drawn = icon && v.icon() != null;
        if (drawn) {
            p.icon(v.icon(), x + BIG / 2, y + BIG_H / 2, BIG, WidgetChip.color(v.tone(), Palette.TEXT));
            x += BIG + 10;
        }
        if (text || !drawn) p.text(p.fit(v.text(), W - PAD - x, BIG, B), x, y + 24, BIG, B, WidgetChip.color(v.tone(), Palette.TEXT), false);
        return y + BIG_H + PAD - 4;
    }

    /** 이름과 지금 글, 그 아래 홈 안에 지난 값을 이은 선 (폰 화면의 GraphView 와 같은 규칙) */
    private static float graph(PaintOps p, String label, WidgetValue v, List<Float> history) {
        float l = PAD, r = W - PAD, y = PAD - 4, top = y + WidgetChip.ROW_H + 2, low = top + GRAPH_H - 6, high = top + 6;
        String now = p.fit(v.text(), (r - l) / 2, 13, M);
        p.text(now, r, y + 15, 13, M, WidgetChip.color(v.tone(), Palette.SUBTEXT0), true);
        p.text(p.fit(label, r - l - p.measure(now, 13, M) - 8, 13, M), l, y + 15, 13, M, Palette.TEXT, false);
        p.fillRound(l, top, r, top + GRAPH_H, 8, Palette.SURFACE0);
        // 가로는 늘 다 찼을 때의 칸 수로 나눈다: 값이 적을 때 선이 늘어나 보이지 않게
        float step = (r - l - 12) / (WidgetEngine.HISTORY - 1), x0 = r - 6 - step * (history.size() - 1);
        for (int i = 1; i < history.size(); i++)
            p.line(x0 + step * (i - 1), low - (low - high) * history.get(i - 1), x0 + step * i, low - (low - high) * history.get(i), 2, Palette.BLUE);
        return top + GRAPH_H + PAD;
    }
}
