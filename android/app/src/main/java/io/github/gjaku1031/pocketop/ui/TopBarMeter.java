package io.github.gjaku1031.pocketop.ui;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * 상단 바 오른쪽 막대 칩 하나의 모양 (#372): [아이콘] [이름 ▰▰▱ 42%] [이름 ▰▱▱ 18%] [덧붙임]. 아이콘은 머신 = 톱니바퀴, 사용량 = Claude 마스코트 (사용자 12-05).
 * 머신 칩(dev · CPU · RAM)과 사용량 칩(5h · 7d)이 쓴다. 막대 색은 {@link #level} 로 초록 → 노랑 → 빨강.
 * 안드로이드 API 를 쓰지 않는다 (TopBarLineTest). 그리기는 {@link TopBarPaint}.
 */
public final class TopBarMeter {
    /** 이름 · 사용률 % (모르면 NaN: 빈 막대와 —) */
    public static final class Gauge {
        public final String name;
        public final double pct;
        public Gauge(String name, double pct) { this.name = name; this.pct = pct; }
        /** "42%" · "—" */
        public String text() { return Double.isNaN(pct) ? "—" : Math.round(pct) + "%"; }
        @Override public String toString() { return name + " " + text(); }
    }

    /** 머신 이름 (없으면 null). 칩에는 그리지 않고 디버그 글({@link #toString})에만 (사용자 12-05: 칩은 아이콘 하나) */
    public final String title;
    public final List<Gauge> gauges;
    /** 막대 뒤 짧은 글 ("?" = 이번 갱신 실패, "로그인 필요" …, 없으면 null) */
    public final String note;
    /** 덧붙임이 경고인가 (노랑) */
    public final boolean warn;
    /** Claude 사용량 칩: 맨 앞 Claude 마스코트, 막대는 Claude 주황 (85% 부터 빨강, 사용자 12-05) */
    public final boolean claude;

    public TopBarMeter(String title, List<Gauge> gauges, String note, boolean warn, boolean claude) {
        this.title = title;
        this.gauges = Collections.unmodifiableList(gauges);
        this.note = note;
        this.warn = warn;
        this.claude = claude;
    }

    public TopBarMeter(String title, Gauge... gauges) { this(title, Arrays.asList(gauges), null, false, false); }

    /** 막대 색 단계: 0 초록 (60% 미만), 1 노랑 (85% 미만), 2 빨강. Claude 칩은 2 만 빨강이고 나머지는 Claude 주황 */
    public static int level(double pct) {
        if (Double.isNaN(pct) || pct < 60) return 0;
        return pct < 85 ? 1 : 2;
    }

    /** 시험·로그용: "dev CPU 12% RAM 43% ?" */
    @Override public String toString() {
        StringBuilder b = new StringBuilder();
        if (title != null) b.append(title);
        for (Gauge g : gauges) b.append(b.length() > 0 ? " " : "").append(g);
        if (note != null) b.append(b.length() > 0 ? " " : "").append(note);
        return b.toString();
    }
}
