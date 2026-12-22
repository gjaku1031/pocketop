package io.github.gjaku1031.pocketop.screen.notice;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

/**
 * 비밀값 창의 카드: 위에서부터 글, 입력칸과 버튼의 줄. 화면 키보드가 떠 자리가 모자라면 줄은 그대로 두고 글이 줄어든다.
 * <p>
 * 순서대로 자리를 나누면(세로 LinearLayout) 글이 먼저 다 쓰고 줄의 높이가 0 이 된다. 가려지는 데서 끝나지 않는다: 안드로이드는 크기가 0 인 뷰에서
 * 포커스를 뺏으므로(targetSdk 28), 물리 키보드로 친 비밀값이 칸에 들어가지 않는다.
 */
final class SecretCard extends ViewGroup {
    private View text, row;

    SecretCard(Context c) { super(c); }

    /** 두 자리를 채운다 (한 번) */
    void fill(View text, View row) {
        this.text = text;
        this.row = row;
        addView(text);
        addView(row);
    }

    /** 두 자리의 높이 */
    record Heights(int text, int row) { }

    /**
     * 자리를 나눈다. 안드로이드 클래스를 쓰지 않는다 (단위 시험)
     *
     * @param room 쓸 수 있는 높이. text·row 는 다 보이는 데 드는 높이
     */
    static Heights fit(int room, int text, int row) {
        int r = Math.min(row, Math.max(0, room));
        return new Heights(Math.min(text, Math.max(0, room - r)), r);
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec), pad = getPaddingTop() + getPaddingBottom();
        int inner = MeasureSpec.makeMeasureSpec(Math.max(0, width - getPaddingLeft() - getPaddingRight()), MeasureSpec.EXACTLY);
        int free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
        for (int i = 0; i < getChildCount(); i++) getChildAt(i).measure(inner, free);
        int room = MeasureSpec.getMode(heightSpec) == MeasureSpec.UNSPECIFIED ? Integer.MAX_VALUE : MeasureSpec.getSize(heightSpec) - pad;
        Heights h = fit(room, text.getMeasuredHeight(), row.getMeasuredHeight());
        exactly(text, inner, h.text);
        exactly(row, inner, h.row);
        setMeasuredDimension(width, h.text + h.row + pad);
    }

    private static void exactly(View v, int width, int height) {
        if (v.getMeasuredHeight() != height) v.measure(width, MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY));
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int y = getPaddingTop();
        for (int i = 0; i < getChildCount(); i++) {
            View v = getChildAt(i);
            v.layout(getPaddingLeft(), y, getPaddingLeft() + v.getMeasuredWidth(), y + v.getMeasuredHeight());
            y += v.getMeasuredHeight();
        }
    }
}
