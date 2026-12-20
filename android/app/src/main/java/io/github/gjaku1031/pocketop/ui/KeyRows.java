package io.github.gjaku1031.pocketop.ui;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

/**
 * 같은 크기의 키를 늘어놓는 줄 (폰 터미널의 아래 키). 넓으면 한 줄, 키 하나가 {@link #MIN_DP} 나 가장 긴 글보다
 * 좁아질 폭이면 두 줄로 나눈다 (폰을 세로로 들었을 때). 크기가 바뀔 때마다 다시 재므로 돌리는 것을 따로 듣지 않는다.
 */
public final class KeyRows extends ViewGroup {
    /** 누르는 자리의 가장 작은 폭과 높이 (안드로이드 접근성 안내의 48dp) */
    private static final int MIN_DP = 48;

    private final int min;
    private int perRow = 1, cellH;

    /**
     * 키 줄을 만든다. 칸의 수와 높이는 재어 볼 때 정한다.
     *
     * @param c 그릴 화면의 Context
     */
    public KeyRows(Context c) {
        super(c);
        min = (int) Math.ceil(MIN_DP * c.getResources().getDisplayMetrics().density);
    }

    /** 한 줄에 놓을 키 수: 모두 need 이상이면 한 줄, 아니면 절반씩 두 줄 */
    static int perRow(int width, int keys, int need) {
        return (long) keys * need <= width ? Math.max(1, keys) : (keys + 1) / 2;
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int n = getChildCount(), width = MeasureSpec.getSize(widthSpec);
        int any = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
        int need = min;
        cellH = min;
        for (int i = 0; i < n; i++) {
            View v = getChildAt(i);
            v.measure(any, any);
            need = Math.max(need, v.getMeasuredWidth());
            cellH = Math.max(cellH, v.getMeasuredHeight());
        }
        perRow = perRow(width, n, need);
        int h = MeasureSpec.makeMeasureSpec(cellH, MeasureSpec.EXACTLY);
        for (int i = 0; i < n; i++)
            getChildAt(i).measure(MeasureSpec.makeMeasureSpec(left(i % perRow + 1, width) - left(i % perRow, width), MeasureSpec.EXACTLY), h);
        setMeasuredDimension(width, resolveSize((n + perRow - 1) / perRow * cellH, heightSpec));
    }

    /** col 번째 칸의 왼쪽. 나누어떨어지지 않는 픽셀이 오른쪽 끝에 몰리지 않게 자리마다 셈한다 */
    private int left(int col, int width) { return col * width / perRow; }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        for (int i = 0; i < getChildCount(); i++) {
            int col = i % perRow, top = i / perRow * cellH;
            getChildAt(i).layout(left(col, r - l), top, left(col + 1, r - l), top + cellH);
        }
    }
}
