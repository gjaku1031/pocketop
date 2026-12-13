package io.github.gjaku1031.pocketop.ui;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.widget.TextView;

/** 모니터 위에 앱이 그리는 창(모달, 검색창)이 함께 쓰는 크기와 모양 */
public final class MonitorDraw {
    private final Context ctx;

    /** @param monitor 모니터 화면의 Context (크기를 그 화면에서 읽는다) */
    public MonitorDraw(Context monitor) { ctx = monitor; }

    /** 1440 줄 모니터에서의 px 을 이 모니터의 px 로: 해상도가 달라도 화면에서 같은 크기로 보인다 */
    public int px(float v) {
        DisplayMetrics m = ctx.getResources().getDisplayMetrics();
        return Math.round(v * Math.min(m.widthPixels, m.heightPixels) / 1440f);
    }

    public TextView text(String s, float size, int color, boolean bold) {
        TextView t = new TextView(ctx);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(size));
        t.setTextColor(color);
        t.setTypeface(bold ? Theme.UI_BOLD : Theme.UI);
        t.setPadding(0, px(6), 0, px(6));
        return t;
    }

    /** @param stroke 테두리 색. 0 이면 없다 */
    public GradientDrawable round(int color, int stroke) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(px(20));
        if (stroke != 0) d.setStroke(Math.max(1, px(2)), stroke);
        return d;
    }
}
