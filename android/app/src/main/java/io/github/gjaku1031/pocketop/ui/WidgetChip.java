package io.github.gjaku1031.pocketop.ui;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.widget.Widget.Shape;
import io.github.gjaku1031.pocketop.widget.Widget.Slot;
import io.github.gjaku1031.pocketop.widget.WidgetEngine;
import io.github.gjaku1031.pocketop.widget.WidgetRows;
import io.github.gjaku1031.pocketop.widget.WidgetValue;
import io.github.gjaku1031.pocketop.widget.WidgetValue.Tone;

/**
 * 확장의 위젯을 데스크탑 막대의 칩과 창으로 (규격 3.6, #144). 앱의 칩({@link DesktopBar})과 같은 크기와 글꼴이고, 막대의 위젯은 누구 것인지 모르고
 * 그리기 목록을 그대로 그린다. 안드로이드 API 를 쓰지 않는다 (WidgetChipTest).
 *
 * @param id    위젯의 id ({@code <확장 id>/<위젯 id>}). 앱의 칩 이름에는 빗금이 없어 겹치지 않는다
 * @param start 막대의 앞쪽에 선다
 * @param spin  아이콘이 천천히 돈다 (값의 {@code spin}). 빠르기와 박자는 막대의 위젯이 정한다 (PocketopMotion.qml)
 * @param press 누르면 할 일이 있다 (창이 있으면 창이 열린다)
 * @param panel 누르면 뜨는 창. 값이 {@code detail} 을 내지 않았으면 null
 * @param tip   마우스를 올리면 보이는 글: 값이 {@code "label": false} 로 칩에서 뺀 위젯의 이름. 없으면 null
 */
public record WidgetChip(String id, boolean start, float w, PaintOps ops, boolean spin, boolean press, DesktopBar.PanelOps panel, String tip) {
    /** 이 아이콘은 글꼴의 것 대신 앱의 톱니바퀴 그림({@link MeterPaint#gear})으로 그린다 */
    private static final String GEAR = "\uf013";
    private static final PocketopPaint.Weight REG = PocketopPaint.Weight.REGULAR, M = PocketopPaint.Weight.MEDIUM, B = PocketopPaint.Weight.BOLD;
    /** 칩의 글이 차지하는 가장 넓은 폭: 한 확장이 막대를 다 쓰지 못하게 (열여섯 글자쯤) */
    static final float TEXT_MAX = 180;
    /** 창의 크기는 앱의 연결 목록 창과 같은 꼴 */
    static final float PANEL_W = 340, PAD = 14, TITLE_H = 26, ROW_H = 22, NOTE_H = 17, BAR_H = 10;

    /** @param tap 확장이 누르면 할 일을 적었다 */
    public static WidgetChip of(PocketopPaint measure, WidgetEngine.Shown s, boolean tap) {
        // 바탕이 먼저 그려져야 해서 폭부터 잰다
        float w = draw(new PaintOps(measure), s);
        PaintOps p = new PaintOps(measure);
        p.fillRound(0, TopBarLayout.pillTop(), w, TopBarLayout.pillBottom(), TopBarLayout.RADIUS, Palette.SURFACE0);
        draw(p, s);
        DesktopBar.PanelOps panel = panel(measure, s);
        return new WidgetChip(s.widget().id(), s.widget().slot() == Slot.BAR_START, w, p, icon(s) && s.value().busy(), tap || s.stopped() || panel != null, panel,
                bare(s) ? s.widget().label() : null);
    }

    /** 누르면 뜨는 창. 값이 {@code detail} 을 내지 않았거나 멈췄으면 null */
    static DesktopBar.PanelOps panel(PocketopPaint measure, WidgetEngine.Shown s) {
        WidgetValue.Detail d = s.stopped() ? null : s.value().detail();
        return d == null ? null : DesktopBar.panel(measure, PANEL_W, q -> detail(q, d, PANEL_W), 0);
    }

    /** 이름을 칩에 쓰지 않는다. 멈췄으면 무엇이 멈췄는지 보이게 쓴다 */
    private static boolean bare(WidgetEngine.Shown s) { return s.value().bare() && !s.stopped(); }

    /** 칩에 아이콘이 있나 */
    private static boolean icon(WidgetEngine.Shown s) { return !s.stopped() && s.widget().shape() != Shape.TEXT && s.value().icon() != null; }

    /** 아이콘은 돌릴 수 있게 한 조각으로 적는다. 오른쪽 끝을 돌려준다 */
    private static float icon(PaintOps p, WidgetValue v, float x) {
        float cx = x + TopBarLayout.ICON_W / 2, cy = TopBarLayout.HEIGHT / 2f;
        int color = color(v.tone(), Palette.SUBTEXT0);
        if (v.icon().equals(GEAR)) MeterPaint.gear(p, cx, cy, TopBarLayout.CHIP_TEXT, color);
        else {
            p.part(MeterPaint.SPIN, cx, cy);
            p.icon(v.icon(), cx, cy, TopBarLayout.CHIP_TEXT, color);
            p.part(null, 0, 0);
        }
        return x + TopBarLayout.ICON_W;
    }

    /** 이름(흐리게) · 아이콘 · 글. 막대가 있는 칩은 앱의 칩처럼 아이콘이 맨 앞이다: 아이콘 · 이름 · 막대들. 멈췄으면 값 대신 경고. 폭을 돌려준다 */
    private static float draw(PaintOps p, WidgetEngine.Shown s) {
        Shape shape = s.widget().shape();
        WidgetValue v = s.value();
        boolean bars = shape == Shape.BAR || shape == Shape.BARS;
        float pad = TopBarLayout.CHIP_PAD / 2, gap = TopBarLayout.METER_INNER, x = pad;
        String label = bare(s) ? null : s.widget().label();
        if (bars && icon(s)) x = icon(p, v, x) + gap;
        // 막대 하나에는 이름이 이미 붙는다 (WidgetRows.bars)
        if (label != null && (!bars || !v.bars().isEmpty() && shape == Shape.BARS || s.stopped())) x = text(p, label, x, TopBarLayout.METER_TEXT, REG, Palette.OVERLAY0) + gap;
        if (s.stopped()) return text(p, "!", x, TopBarLayout.CHIP_TEXT, B, Palette.YELLOW) + pad;
        if (!bars && icon(s)) {
            x = icon(p, v, x);
            if (shape == Shape.ICON) return x + pad;
            x += gap;
        }
        if (!bars) return Math.max(TopBarLayout.CHIP_MIN_W, text(p, v.text(), x, TopBarLayout.CHIP_TEXT, B, color(v.tone(), Palette.SUBTEXT0)) + pad);
        boolean first = true;
        for (WidgetValue.Bar b : WidgetRows.bars(s)) {
            if (!first) x += TopBarLayout.METER_GAP;
            first = false;
            x = bar(p, b, x);
        }
        // 막대를 따로 냈으면 text 는 그 뒤의 덧붙임이다 ("?" 처럼)
        if (shape == Shape.BARS && !v.bars().isEmpty() && !v.text().equals(WidgetValue.DASH)) x = text(p, v.text(), x + 2 * gap, TopBarLayout.METER_TEXT, REG, color(v.tone(), Palette.OVERLAY0));
        return x + pad;
    }

    private static float bar(PaintOps p, WidgetValue.Bar b, float x) {
        float size = TopBarLayout.METER_TEXT, gap = TopBarLayout.METER_INNER, h = TopBarLayout.METER_BAR_H;
        if (!b.label().isEmpty()) x = text(p, b.label(), x, size, REG, Palette.OVERLAY0) + gap;
        MeterPaint.bar(p, x, (TopBarLayout.HEIGHT - h) / 2, x + TopBarLayout.METER_BAR_W, h, b.total() * 100, color(b.tone(), Palette.BLUE));
        x += TopBarLayout.METER_BAR_W + gap;
        // 퍼센트는 "100%" 의 폭에 오른쪽 맞춤: 값이 바뀌어도 칩의 폭이 그대로
        float w = Math.max(p.measure("100%", size, M), Math.min(TEXT_MAX, p.measure(b.text(), size, M)));
        p.text(p.fit(b.text(), w, size, M), x + w, TopBarPaint.base(p, size, M), size, M, Float.isNaN(b.total()) ? Palette.OVERLAY0 : Palette.TEXT, true);
        return x + w;
    }

    private static float text(PaintOps p, String s, float x, float size, PocketopPaint.Weight w, int color) {
        String fit = p.fit(s, TEXT_MAX, size, w);
        p.text(fit, x, TopBarPaint.base(p, size, w), size, w, color, false);
        return x + p.measure(fit, size, w);
    }

    /** 폭 w 의 창이나 카드의 안쪽: 제목, 그 아래 줄마다 이름 · 글 · 막대 · 덧붙임. 높이를 돌려준다 */
    static float detail(PaintOps p, WidgetValue.Detail d, float w) {
        float l = PAD, r = w - PAD, y = PAD - 4;
        if (!d.title().isEmpty()) {
            p.text(p.fit(d.title(), r - l, 14, B), l, y + 15, 14, B, Palette.TEXT, false);
            y += TITLE_H;
        }
        if (d.items().isEmpty()) {
            p.text(Texts.get(R.string.bar_widget_empty), l, y + 15, 13, REG, Palette.OVERLAY0, false);
            y += ROW_H;
        }
        for (WidgetValue.Item i : d.items()) {
            String text = p.fit(i.text(), (r - l) / 2, 13, M);
            p.text(text, r, y + 15, 13, M, color(i.tone(), Palette.SUBTEXT0), true);
            p.text(p.fit(i.label(), r - l - p.measure(text, 13, M) - 8, 13, M), l, y + 15, 13, M, i.tone() == Tone.MUTED ? Palette.OVERLAY0 : Palette.TEXT, false);
            y += ROW_H;
            if (!Float.isNaN(i.value())) {
                MeterPaint.bar(p, l, y, r, TopBarLayout.METER_BAR_H, i.value() * 100, color(i.tone(), Palette.BLUE));
                y += BAR_H;
            }
            if (!i.note().isEmpty()) {
                p.text(p.fit(i.note(), r - l, 12, REG), l, y + 12, 12, REG, Palette.OVERLAY0, false);
                y += NOTE_H;
            }
            y += 4;
        }
        return y + PAD - 4;
    }

    static int color(Tone t, int normal) {
        return switch (t) {
            case OK -> Palette.GREEN;
            case WARN -> Palette.YELLOW;
            case BAD -> Palette.RED;
            case MUTED -> Palette.OVERLAY0;
            case NORMAL -> normal;
        };
    }
}
