package io.github.gjaku1031.pocketop.ui;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

/** 뷰를 왼쪽부터 제 크기대로 놓고, 폭이 모자라면 다음 줄로 넘기는 줄. 한 뷰가 줄보다 넓으면 줄의 폭에 맞춘다 */
public final class WrapRow extends ViewGroup {
    private final Cursor cursor = new Cursor();
    private int gap;

    /**
     * 넘치면 다음 줄로 흐르는 가로 줄을 만든다.
     *
     * @param c 그릴 화면의 Context
     */
    public WrapRow(Context c) { super(c); }

    /**
     * 뷰 사이와 줄 사이의 틈 (px)
     *
     * @param px 틈 (px)
     */
    public void setGap(int px) { gap = px; requestLayout(); }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec);
        cursor.start(width, gap);
        for (int i = 0; i < getChildCount(); i++) {
            View v = getChildAt(i);
            v.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
            cursor.next(v.getMeasuredWidth(), v.getMeasuredHeight());
        }
        setMeasuredDimension(width, cursor.bottom);
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        cursor.start(r - l, gap);
        for (int i = 0; i < getChildCount(); i++) {
            View v = getChildAt(i);
            cursor.next(v.getMeasuredWidth(), v.getMeasuredHeight());
            v.layout(cursor.x, cursor.y, cursor.x + v.getMeasuredWidth(), cursor.y + v.getMeasuredHeight());
        }
    }

    /** 다음 뷰가 설 자리. 안드로이드 클래스를 쓰지 않는다 (단위 시험) */
    static final class Cursor {
        private int width, gap, right;
        /** 방금 놓은 뷰의 왼쪽과 위, 지금까지 놓은 것의 아래 끝 */
        int x, y, bottom;

        void start(int width, int gap) {
            this.width = width;
            this.gap = gap;
            x = y = bottom = 0;
            right = -gap;
        }

        void next(int w, int h) {
            x = right + gap;
            if (x > 0 && x + w > width) {
                x = 0;
                y = bottom + gap;
            }
            right = x + w;
            bottom = Math.max(bottom, y + h);
        }
    }
}
