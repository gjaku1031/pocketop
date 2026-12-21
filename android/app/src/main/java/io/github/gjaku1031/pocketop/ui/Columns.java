package io.github.gjaku1031.pocketop.ui;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

/**
 * 뷰를 같은 너비의 칸 여럿에 왼쪽→오른쪽, 위→아래로 채우는 판. 칸 수는 판의 너비가 정한다: 칸 하나가 {@link #setMinColumn} 보다
 * 좁아지지 않는 만큼, 많아야 {@link #setMaxColumns}. 좁은 화면(세로·작은 창)에서는 한 칸으로 접힌다.
 * 한 줄의 칸들은 그 줄에서 가장 높은 뷰의 높이로 맞춘다 (바탕이 가지런하게). {@link #addWide} 로 단 뷰는 한 줄을 통째로 쓴다.
 * <p>
 * 가로 폰에서 짧은 값 하나짜리 줄이 한 줄을 다 차지하지 않게, 또 페이지를 두 쪽으로 가를 때 쓴다 (게임 스트리밍 페이지).
 * 설정·소리 페이지도 같은 꼴로 가를 때 이것을 쓴다. 뷰의 차례가 곧 칸의 차례라 키보드 포커스도 왼→오, 위→아래로 간다
 */
public final class Columns extends ViewGroup {
    private final Set<View> wide = Collections.newSetFromMap(new IdentityHashMap<>());
    private int minColumn, maxColumns = 2, gapX, gapY;
    /** 마지막으로 잰 자리 ({@link #onMeasure} 가 채우고 {@link #onLayout} 이 쓴다) */
    private List<Slot> slots = List.of();
    private int[] rowTop = new int[0];
    /** {@link #onMeasure} 이 쓰는 그릇: 잴 때마다 새로 만들지 않는다 (lint DrawAllocation). 보이는 칸, 넓은 칸인지, 줄의 높이 */
    private final List<View> shown = new ArrayList<>();
    private final List<Boolean> flags = new ArrayList<>();
    private int[] rowHeight = new int[0];
    private int cellWidth;

    /**
     * 빈 판을 만든다. 칸의 가장 작은 너비를 {@link #setMinColumn} 으로 정하지 않으면 늘 {@link #setMaxColumns} 칸이다.
     *
     * @param c 그릴 화면의 Context
     */
    public Columns(Context c) { super(c); }

    /**
     * 칸 하나의 가장 작은 너비 (px). 판이 좁아 이보다 좁아지면 칸 수를 줄인다
     *
     * @param px 너비 (px)
     * @return 이 판
     */
    public Columns setMinColumn(int px) { minColumn = px; requestLayout(); return this; }

    /**
     * 가장 많은 칸 수 (1 이상)
     *
     * @param n 칸 수
     * @return 이 판
     */
    public Columns setMaxColumns(int n) { maxColumns = Math.max(1, n); requestLayout(); return this; }

    /**
     * 칸 사이 (가로)와 줄 사이 (세로)의 틈 (px)
     *
     * @param x 칸 사이 (px)
     * @param y 줄 사이 (px)
     * @return 이 판
     */
    public Columns setGap(int x, int y) { gapX = x; gapY = y; requestLayout(); return this; }

    /**
     * 한 줄을 통째로 쓰는 뷰를 단다 (긴 값의 줄, 구역 이름)
     *
     * @param v 달 뷰
     */
    public void addWide(View v) { wide.add(v); addView(v); }

    @Override public void onViewRemoved(View child) { super.onViewRemoved(child); wide.remove(child); }

    /**
     * 칸 수: 칸이 min 보다 좁아지지 않는 가장 많은 수, 1 과 max 사이 (안드로이드 클래스를 쓰지 않는다: 단위 시험)
     *
     * @param width 판의 너비
     * @param min   칸의 가장 작은 너비 (0 이면 늘 max)
     * @param gap   칸 사이
     * @param max   가장 많은 칸 수
     * @return 칸 수
     */
    static int count(int width, int min, int gap, int max) {
        if (min <= 0) return max;
        return Math.max(1, Math.min(max, (width + gap) / (min + gap)));
    }

    /** 뷰 하나의 자리: 몇째 줄, 몇째 칸, 몇 칸 너비 */
    record Slot(int row, int column, int span) { }

    /**
     * 뷰들을 칸에 놓는다: 차례대로 왼쪽부터, 줄이 차면 다음 줄. 한 줄을 통째로 쓰는 뷰는 새 줄에 홀로 선다
     *
     * @param wide    뷰마다 한 줄을 통째로 쓰는지
     * @param columns 칸 수
     * @return 뷰마다의 자리 (같은 차례)
     */
    static List<Slot> place(List<Boolean> wide, int columns) {
        List<Slot> out = new ArrayList<>();
        int row = 0, col = 0;
        for (boolean w : wide) {
            if (w) {
                if (col > 0) { row++; col = 0; }
                out.add(new Slot(row++, 0, columns));
                continue;
            }
            out.add(new Slot(row, col, 1));
            if (++col == columns) { row++; col = 0; }
        }
        return out;
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec);
        int inner = width - getPaddingLeft() - getPaddingRight();
        int n = count(inner, minColumn, gapX, maxColumns);
        cellWidth = (inner - gapX * (n - 1)) / n;
        shown.clear();
        flags.clear();
        for (int i = 0; i < getChildCount(); i++) {
            View v = getChildAt(i);
            if (v.getVisibility() == GONE) continue;
            shown.add(v);
            flags.add(wide.contains(v));
        }
        slots = place(flags, n);
        int rows = slots.isEmpty() ? 0 : slots.get(slots.size() - 1).row() + 1;
        // 줄 수가 늘 때만 늘린다. 앞의 값은 지운다
        if (rowHeight.length < rows) rowHeight = java.util.Arrays.copyOf(rowHeight, rows);
        if (rowTop.length < rows) rowTop = java.util.Arrays.copyOf(rowTop, rows);
        java.util.Arrays.fill(rowHeight, 0, rows, 0);
        int[] height = rowHeight;
        for (int i = 0; i < shown.size(); i++) {
            Slot s = slots.get(i);
            shown.get(i).measure(MeasureSpec.makeMeasureSpec(span(s), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
            height[s.row()] = Math.max(height[s.row()], shown.get(i).getMeasuredHeight());
        }
        // 한 줄의 칸을 가장 높은 것에 맞춘다
        for (int i = 0; i < shown.size(); i++) {
            Slot s = slots.get(i);
            if (shown.get(i).getMeasuredHeight() != height[s.row()])
                shown.get(i).measure(MeasureSpec.makeMeasureSpec(span(s), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(height[s.row()], MeasureSpec.EXACTLY));
        }
        int y = getPaddingTop();
        for (int r = 0; r < rows; r++) {
            rowTop[r] = y;
            y += height[r] + (r < rows - 1 ? gapY : 0);
        }
        setMeasuredDimension(width, y + getPaddingBottom());
    }

    private int span(Slot s) { return s.span() == 1 ? cellWidth : cellWidth * s.span() + gapX * (s.span() - 1); }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int k = 0;
        for (int i = 0; i < getChildCount(); i++) {
            View v = getChildAt(i);
            if (v.getVisibility() == GONE || k >= slots.size()) continue;
            Slot s = slots.get(k++);
            int x = getPaddingLeft() + s.column() * (cellWidth + gapX);
            if (getLayoutDirection() == LAYOUT_DIRECTION_RTL) x = (r - l) - x - v.getMeasuredWidth();
            v.layout(x, rowTop[s.row()], x + v.getMeasuredWidth(), rowTop[s.row()] + v.getMeasuredHeight());
        }
    }
}
