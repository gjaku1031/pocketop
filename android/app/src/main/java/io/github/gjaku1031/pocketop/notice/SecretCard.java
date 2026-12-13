package io.github.gjaku1031.pocketop.notice;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

/**
 * 비밀값 창의 카드 (pocketop #155): 위에서부터 글, 입력칸과 버튼의 줄, 덧줄. 화면 키보드가 떠 자리가 모자라면 줄은 그대로 두고 글이 줄어든다.
 * <p>
 * 순서대로 자리를 나누면(세로 LinearLayout) 글이 먼저 다 쓰고 줄의 높이가 0 이 된다. 가려지는 데서 끝나지 않는다: 안드로이드는 크기가 0 인 뷰에서
 * 포커스를 뺏으므로(targetSdk 28), 물리 키보드로 친 비밀값이 칸에 들어가지 않는다.
 */
final class SecretCard extends ViewGroup {
    /** 글이 이 높이(dp)보다 작아질 것 같으면 덧줄을 먼저 감춘다: 제목과 본문 한 줄 남짓. 누가 무엇을 묻는지는 보여야 한다 */
    private static final int LEAST_TEXT = 56;

    private View text, row, foot;

    SecretCard(Context c) { super(c); }

    /** 세 자리를 채운다 (한 번). foot 은 없으면 null */
    void fill(View text, View row, View foot) {
        this.text = text;
        this.row = row;
        this.foot = foot;
        addView(text);
        addView(row);
        if (foot != null) addView(foot);
    }

    /** 세 자리의 높이. foot 이 0 이면 감춘다 */
    record Heights(int text, int row, int foot) { }

    /**
     * 자리를 나눈다. 안드로이드 클래스를 쓰지 않는다 (단위 시험)
     *
     * @param room 쓸 수 있는 높이. text·row·foot 은 다 보이는 데 드는 높이, least 는 덧줄을 두고도 남아야 하는 글의 높이
     */
    static Heights fit(int room, int text, int row, int foot, int least) {
        int r = Math.min(row, Math.max(0, room));
        int left = Math.max(0, room - r);
        int f = left - foot >= Math.min(text, least) ? foot : 0;
        return new Heights(Math.min(text, left - f), r, f);
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec), pad = getPaddingTop() + getPaddingBottom();
        int inner = MeasureSpec.makeMeasureSpec(Math.max(0, width - getPaddingLeft() - getPaddingRight()), MeasureSpec.EXACTLY);
        int free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
        for (int i = 0; i < getChildCount(); i++) getChildAt(i).measure(inner, free);
        int room = MeasureSpec.getMode(heightSpec) == MeasureSpec.UNSPECIFIED ? Integer.MAX_VALUE : MeasureSpec.getSize(heightSpec) - pad;
        Heights h = fit(room, text.getMeasuredHeight(), row.getMeasuredHeight(), foot == null ? 0 : foot.getMeasuredHeight(),
                Math.round(LEAST_TEXT * getResources().getDisplayMetrics().density));
        exactly(text, inner, h.text);
        exactly(row, inner, h.row);
        if (foot != null) exactly(foot, inner, h.foot);
        setMeasuredDimension(width, h.text + h.row + h.foot + pad);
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
