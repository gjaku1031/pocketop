package io.github.gjaku1031.pocketop.ui;

import org.json.JSONArray;

import java.util.Locale;

/**
 * 그리기 목록 (#421): 데스크탑 위 막대의 칩·창을 그리는 코드가 그리는 대신 JSON 배열로 적는다. 게스트 위 막대 위젯(io.github.gjaku1031.pocketop.bar
 * main.qml 의 PocketopOps)이 이 목록을 차례대로 그대로 그린다. 글 너비·글꼴 높이는 재는 붓({@link PocketopPaint})에 묻는다:
 * 기기는 위젯과 같은 Pretendard 로 재므로 칩 너비·자른 글이 위젯이 그린 것과 맞는다.
 * 그리는 곳은 이것 하나다 (옛 모니터 상단 바의 Canvas 붓은 #443 에서 지웠다).
 * 한 항목 = 배열 하나, 맨 앞이 종류:
 * <pre>
 * ["t", 글, x, 기준선, 크기, 굵기 0·1·2, 색, 오른쪽맞춤 0·1]     글
 * ["c", x, 기준선, 크기, 굵기, 색, 오른쪽맞춤]                  시계 글 (위젯이 지금 시각 {@link TopBarLine#clock} 꼴로 채움)
 * ["r", l, t, r, b, 반지름, 색]                                 채운 둥근 사각형
 * ["s", l, t, r, b, 반지름, 두께, 색]                           테두리
 * ["l", x1, y1, x2, y2, 두께, 색]                               선
 * ["p", [[x,y,…],…], dx, dy, 배율, 색]                          다각형 (evenodd)
 * ["a", "ago"|"left", 벽시계 ms, 앞, 뒤, x, 기준선, 크기, 굵기, 색, 오른쪽]  지난·남은 시간 글 (위젯이 매초 채움, {@link #since})
 * ["k", 조각, cx, cy]                                          이 뒤는 그 조각 (#429, 위젯이 따로 그려 움직인다). 조각 "" = 다시 움직이지 않는 그림
 * </pre>
 * 색은 "#rrggbb" 또는 "rgba(r,g,b,a)". 수는 소수 둘째 자리까지.
 */
public final class PaintOps implements PocketopPaint {
    private final PocketopPaint measure;
    private final JSONArray ops = new JSONArray();

    /** measure = 글을 재는 붓 (기기에서는 {@link CanvasPaint}, 시험에서는 가짜) */
    public PaintOps(PocketopPaint measure) { this.measure = measure; }

    public JSONArray ops() { return ops; }

    @Override public float measure(String s, float size, Weight w) { return measure.measure(s, size, w); }
    @Override public float ascent(float size, Weight w) { return measure.ascent(size, w); }
    @Override public float descent(float size, Weight w) { return measure.descent(size, w); }

    /** 글 한 줄. right = x 가 오른쪽 끝 */
    public void text(String s, float x, float base, float size, Weight w, int color, boolean right) {
        if (s.isEmpty()) return;
        ops.put(new JSONArray().put("t").put(s).put(n(x)).put(n(base)).put(n(size)).put(w.ordinal()).put(color(color)).put(right ? 1 : 0));
    }

    /** 시계 자리: 글은 위젯이 매분 채운다 (Pocketop 이 쓰는 박자와 상관없이 시계가 가게) */
    public void clock(float x, float base, float size, Weight w, int color, boolean right) {
        ops.put(new JSONArray().put("c").put(n(x)).put(n(base)).put(n(size)).put(w.ordinal()).put(color(color)).put(right ? 1 : 0));
    }

    /** 채운 둥근 사각형 (rad 0 = 각진 사각형) */
    public void fillRound(float l, float t, float r, float b, float rad, int color) {
        ops.put(new JSONArray().put("r").put(n(l)).put(n(t)).put(n(r)).put(n(b)).put(n(rad)).put(color(color)));
    }

    /** 둥근 사각형 테두리 */
    public void strokeRound(float l, float t, float r, float b, float rad, float width, int color) {
        ops.put(new JSONArray().put("s").put(n(l)).put(n(t)).put(n(r)).put(n(b)).put(n(rad)).put(n(width)).put(color(color)));
    }

    /** 끝이 둥근 선 */
    public void line(float x1, float y1, float x2, float y2, float width, int color) {
        ops.put(new JSONArray().put("l").put(n(x1)).put(n(y1)).put(n(x2)).put(n(y2)).put(n(width)).put(color(color)));
    }

    /** 다각형들 (꼭짓점 x,y 차례, evenodd 로 구멍): 각 점을 (x·scale + dx, y·scale + dy) 로 */
    public void polygons(float[][] polys, float dx, float dy, float scale, int color) {
        JSONArray all = new JSONArray();
        for (float[] poly : polys) {
            JSONArray p = new JSONArray();
            for (float v : poly) p.put(n(v));
            all.put(p);
        }
        ops.put(new JSONArray().put("p").put(all).put(n(dx)).put(n(dy)).put(n(scale)).put(color(color)));
    }

    @Override public float[][] icon(String glyph, float size) { return measure.icon(glyph, size); }

    /** 아이콘 글리프 하나, 가운데가 (cx, cy). 게스트에는 아이콘 글꼴이 없어 윤곽을 다각형으로 보낸다 */
    public void icon(String glyph, float cx, float cy, float size, int color) {
        float[][] shape = icon(glyph, size);
        if (shape.length > 0) polygons(shape, cx, cy, 1, color);
    }

    /** {@link #since} 의 셈 */
    public enum Since { AGO, LEFT }

    /**
     * 시각과 지금의 차이로 바뀌는 글 (#421 B6): before + (AGO = 지난 시간 '방금·3분 전', LEFT = 남은 시간 '12m·3h12m·1d2h') + after.
     * 벽시계 시각째 적어 위젯이 제 시계로 매초 채운다: 그래서 시간만 흐를 때 목록이 바뀌지 않는다 (같은 값이면 파일을 다시 쓰지 않음, B11)
     */
    public void since(Since kind, long wallMs, String before, String after, float x, float base, float size, Weight w,
                                int color, boolean right) {
        ops.put(new JSONArray().put("a").put(kind == Since.AGO ? "ago" : "left").put(wallMs).put(before).put(after).put(n(x)).put(n(base))
                .put(n(size)).put(w.ordinal()).put(color(color)).put(right ? 1 : 0));
    }

    /**
     * 움직일 조각의 시작 (#429): 이 뒤의 그리기는 name 조각이고, null 이면 조각이 끝나 다시 움직이지 않는 그림이다.
     * cx·cy = 그 조각을 돌릴 가운데. 위젯이 조각마다 따로 그려 움직인다
     */
    public void part(String name, float cx, float cy) {
        ops.put(new JSONArray().put("k").put(name == null ? "" : name).put(n(cx)).put(n(cy)));
    }

    /** 소수 둘째 자리 (정수면 정수로) */
    static Number n(float v) {
        double d = Math.round(v * 100.0) / 100.0;
        return d == Math.rint(d) ? (Number) (long) d : (Number) d;
    }

    /** "#rrggbb" · 반투명이면 "rgba(r,g,b,a)" */
    static String color(int argb) {
        int a = argb >>> 24;
        if (a == 0xFF) return Palette.hex(argb);
        return String.format(Locale.US, "rgba(%d,%d,%d,%.3f)", (argb >> 16) & 0xFF, (argb >> 8) & 0xFF, argb & 0xFF, a / 255.0);
    }
}
