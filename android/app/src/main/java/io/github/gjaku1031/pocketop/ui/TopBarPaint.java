package io.github.gjaku1031.pocketop.ui;

/**
 * 상단 바 칩 그리기 (#372, #421): 왼쪽 글 칩, 오른쪽 막대 칩(아이콘 · 이름 막대 %), 시계. 크기는 {@link TopBarLayout}.
 * 데스크탑 위 막대({@link DesktopBar})의 칩을 그린다 (옛 모니터 상단 바와 같은 모양, #421). 안드로이드 API 를 쓰지 않는다.
 */
public final class TopBarPaint {
    private TopBarPaint() { }

    private static final PocketopPaint.Weight R = PocketopPaint.Weight.REGULAR, M = PocketopPaint.Weight.MEDIUM, B = PocketopPaint.Weight.BOLD;

    /** 글 칩 너비 */
    public static float chipWidth(PocketopPaint p, String s) { return TopBarLayout.chipWidth(p.measure(s, TopBarLayout.CHIP_TEXT, B)); }

    /** 글 칩 하나를 x 에서: 켜짐이면 초록 바탕. 너비를 돌려준다 */
    public static float chip(PaintOps p, float x, String s, boolean on) {
        float w = chipWidth(p, s);
        p.fillRound(x, TopBarLayout.pillTop(), x + w, TopBarLayout.pillBottom(), TopBarLayout.RADIUS, on ? Palette.GREEN : Palette.SURFACE0);
        float tw = p.measure(s, TopBarLayout.CHIP_TEXT, B);
        p.text(s, x + (w - tw) / 2f, base(p, TopBarLayout.CHIP_TEXT, B), TopBarLayout.CHIP_TEXT, B, on ? Palette.CRUST : Palette.SUBTEXT0, false);
        return w;
    }

    /** 시계 칩 안 글 너비 */
    public static float clockWidth(PocketopPaint p, String clock) { return p.measure(clock, TopBarLayout.TEXT, M); }

    /** 막대 칩 너비: 여백 + 머리 아이콘 + (이름 막대 %) 들 + 덧붙임 + 여백. % 칸은 "100%" 폭으로 고정 (값이 바뀌어도 칩 폭이 그대로) */
    public static float meterWidth(PocketopPaint p, TopBarMeter m) {
        float w = TopBarLayout.METER_PAD * 2 + TopBarLayout.ICON_W + TopBarLayout.METER_INNER * 2;
        for (int i = 0; i < m.gauges.size(); i++) {
            TopBarMeter.Gauge g = m.gauges.get(i);
            w += p.measure(g.name, TopBarLayout.METER_TEXT, R) + TopBarLayout.METER_INNER + TopBarLayout.METER_BAR_W + TopBarLayout.METER_INNER;
            w += p.measure("100%", TopBarLayout.METER_TEXT, M);
            if (i > 0) w += TopBarLayout.METER_GAP;
        }
        if (m.note != null) w += TopBarLayout.METER_INNER * 2 + p.measure(m.note, TopBarLayout.METER_TEXT, R);
        return w;
    }

    /** 막대 칩을 가로 l~r 에 */
    public static void meter(PaintOps p, float l, float r, TopBarMeter m) {
        p.fillRound(l, TopBarLayout.pillTop(), r, TopBarLayout.pillBottom(), TopBarLayout.RADIUS, Palette.SURFACE0);
        float x = l + TopBarLayout.METER_PAD;
        // 맨 앞 아이콘 하나 (사용자 12-05): 사용량은 Claude 마스코트(주황), 머신은 톱니바퀴(12-07). 머신 이름은 창에만
        float cy = TopBarLayout.HEIGHT / 2f;
        if (m.claude) {
            float iw = TopBarLayout.ICON_H * MeterPaint.MASCOT_ASPECT;
            MeterPaint.claudeMascot(p, x + (TopBarLayout.ICON_W - iw) / 2f, cy, TopBarLayout.ICON_H, MeterPaint.CLAUDE);
        } else {
            MeterPaint.gear(p, x + TopBarLayout.ICON_W / 2f, cy, 14, Palette.SUBTEXT0);
        }
        x += TopBarLayout.ICON_W + TopBarLayout.METER_INNER * 2;
        float barTop = (TopBarLayout.HEIGHT - TopBarLayout.METER_BAR_H) / 2f, size = TopBarLayout.METER_TEXT;
        for (int i = 0; i < m.gauges.size(); i++) {
            TopBarMeter.Gauge g = m.gauges.get(i);
            if (i > 0) x += TopBarLayout.METER_GAP;
            p.text(g.name, x, base(p, size, R), size, R, Palette.OVERLAY0, false);
            x += p.measure(g.name, size, R) + TopBarLayout.METER_INNER;
            MeterPaint.bar(p, x, barTop, x + TopBarLayout.METER_BAR_W, TopBarLayout.METER_BAR_H, g.pct,
                    m.claude ? MeterPaint.claudeColor(g.pct) : MeterPaint.color(g.pct));
            x += TopBarLayout.METER_BAR_W + TopBarLayout.METER_INNER;
            float pw = p.measure("100%", size, M);
            p.text(g.text(), x + pw, base(p, size, M), size, M, Double.isNaN(g.pct) ? Palette.OVERLAY0 : Palette.TEXT, true);
            x += pw;
        }
        if (m.note != null) p.text(m.note, x + TopBarLayout.METER_INNER * 2, base(p, size, R), size, R, m.warn ? Palette.YELLOW : Palette.OVERLAY0, false);
    }

    /** 바 높이의 세로 가운데 기준선 */
    public static float base(PocketopPaint p, float size, PocketopPaint.Weight w) { return p.middle(TopBarLayout.HEIGHT, size, w); }
}
