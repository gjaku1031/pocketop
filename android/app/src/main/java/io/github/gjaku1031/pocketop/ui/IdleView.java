package io.github.gjaku1031.pocketop.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;

/**
 * 모니터에 데스크탑·문라이트 영상 대신 띄우는 안내 화면: 아이콘 + 제목 + 상태 글 (예: 문라이트 "준비 중", 모니터 안내 {@code MonitorNotice}).
 * 글은 줄바꿈으로 여러 줄. {@link #progress} 면 아이콘 대신 가운데 작은 진행 표시를 돌리고 바탕이 검다 (데스크탑 띄우는 중).
 * 글이 비면 빈 화면.
 */
public class IdleView extends View {
    public String icon = "", title = "", message = "";
    /** 진행 표시 (돌아가는 호): 검은 바탕 가운데 작은 글과 함께 */
    public boolean progress;
    private final Paint mid = new Paint(Paint.ANTI_ALIAS_FLAG), ic = new Paint(Paint.ANTI_ALIAS_FLAG),
            arc = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF arcBox = new RectF();
    /** 진행 표시 한 바퀴 (ms) */
    private static final long TURN_MS = 1100;
    /** 바탕: 안내는 CRUST, 띄우는 중은 검정 */
    private static final int BG = Color.rgb(17, 17, 27);

    /**
     * 안내 화면을 만든다.
     *
     * @param c  그릴 화면의 Context
     * @param tf 안내 글의 글꼴
     */
    public IdleView(Context c, Typeface tf) {
        super(c);
        setBackgroundColor(BG);
        mid.setTypeface(tf); ic.setTypeface(tf);
        mid.setTextAlign(Paint.Align.CENTER); ic.setTextAlign(Paint.Align.CENTER);
        arc.setStyle(Paint.Style.STROKE);
        arc.setStrokeCap(Paint.Cap.ROUND);
        arc.setStrokeWidth(4);
        arc.setColor(Color.rgb(166, 173, 200));
    }

    /** 글·진행 표시를 바꾼 뒤 부른다 */
    public void apply() {
        setBackgroundColor(progress ? Color.BLACK : BG);
        invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        float cx = getWidth() / 2f, cy = getHeight() / 2f;
        if (progress) {
            // 가운데 작은 호가 돈다. 보이는 동안만 다음 박자를 청한다 (숨으면 onDraw 가 오지 않아 멈춘다)
            float r = 18, deg = (android.os.SystemClock.uptimeMillis() % TURN_MS) * 360f / TURN_MS;
            arcBox.set(cx - r, cy - 40 - r, cx + r, cy - 40 + r);
            c.drawArc(arcBox, deg, 270, false, arc);
            mid.setColor(Color.rgb(166, 173, 200));
            mid.setTextSize(24);
            c.drawText(title, cx, cy + 20, mid);
            lines(c, cx, cy + 60, 20);
            postInvalidateOnAnimation();
            return;
        }
        ic.setColor(Color.rgb(137, 180, 250));
        ic.setTextSize(140);
        c.drawText(icon, cx, cy - 60, ic);
        mid.setColor(Color.rgb(166, 173, 200));
        mid.setTextSize(34);
        c.drawText(title, cx, cy + 40, mid);
        lines(c, cx, cy + 90, 26);
    }

    private void lines(Canvas c, float cx, float y, float size) {
        mid.setColor(Color.rgb(108, 112, 134));
        mid.setTextSize(size);
        for (String l : message.split("\n")) {
            c.drawText(l, cx, y, mid);
            y += size * 1.5f;
        }
    }
}
