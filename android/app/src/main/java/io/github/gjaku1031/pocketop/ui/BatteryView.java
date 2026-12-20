package io.github.gjaku1031.pocketop.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.TypedValue;
import android.view.View;

import io.github.gjaku1031.pocketop.usage.BatteryBadge;

/**
 * 폰 화면의 배터리 위젯: 맥 배터리처럼 배터리 모양 안에 퍼센트 숫자, 그 왼쪽에 충전 아이콘(번개·빗금 콘센트·콘센트).
 * 배터리 모양은 숫자를 안에 넣어야 해 Canvas 로 그리고, 충전 아이콘은 내장 Nerd 글리프 ({@link Fonts#icons}).
 * 값과 규칙은 {@link BatteryBadge}. 값을 모르면 자리를 차지하지 않는다.
 */
public final class BatteryView extends View {
    private final Paint outline = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG),
            number = new Paint(Paint.ANTI_ALIAS_FLAG), glyph = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float bodyW, bodyH, nubW, nubH, rad, glyphGap;
    private final RectF body = new RectF();
    private BatteryBadge badge = BatteryBadge.HIDDEN;

    /**
     * 배터리 그림 뷰를 만든다. 처음에는 숨긴 채다 (크기 0).
     *
     * @param c 그릴 화면의 Context
     */
    public BatteryView(Context c) {
        super(c);
        float sp = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 1, getResources().getDisplayMetrics());
        bodyW = 34 * sp;
        bodyH = 17 * sp;
        nubW = 2.5f * sp;
        nubH = 7 * sp;
        rad = 4 * sp;
        glyphGap = 4 * sp;
        outline.setStyle(Paint.Style.STROKE);
        outline.setStrokeWidth(1.5f * sp);
        outline.setColor(TileGrid.SUB);
        fill.setColor(TileGrid.PRESSED);
        number.setTextSize(12 * sp);
        number.setTypeface(Fonts.pocketop(true));
        number.setTextAlign(Paint.Align.CENTER);
        number.setFontFeatureSettings("tnum");
        glyph.setTypeface(Fonts.icons(FontChoice.ICON_ASSET));   // 늘 내장 Nerd
        glyph.setTextSize(18 * sp);
        setFocusable(false);
    }

    /**
     * 새 값 (메인 스레드). 보임·아이콘이 바뀔 때만 레이아웃을 다시 한다
     *
     * @param b 새 값
     */
    public void set(BatteryBadge b) {
        boolean resize = b.visible() != badge.visible() || b.glyph() != badge.glyph();
        badge = b;
        if (resize) requestLayout();
        invalidate();
    }

    /**
     * 지금 그리는 값.
     *
     * @return 마지막으로 {@link #set} 한 값 (처음에는 숨김)
     */
    public BatteryBadge badge() { return badge; }

    private float glyphW() { return badge.glyph() == BatteryBadge.Glyph.NONE ? 0 : glyph.measureText(badge.glyph().text) + glyphGap; }

    @Override protected void onMeasure(int w, int h) {
        if (!badge.visible()) { setMeasuredDimension(0, 0); return; }
        float gh = glyph.getFontMetrics().descent - glyph.getFontMetrics().ascent;
        setMeasuredDimension(Math.round(glyphW() + bodyW + nubW + getPaddingLeft() + getPaddingRight()),
                Math.round(Math.max(bodyH, gh) + getPaddingTop() + getPaddingBottom()));
    }

    @Override protected void onDraw(Canvas c) {
        if (!badge.visible()) return;
        float cy = getPaddingTop() + (getHeight() - getPaddingTop() - getPaddingBottom()) / 2f;
        float x = getPaddingLeft();
        if (badge.glyph() != BatteryBadge.Glyph.NONE) {
            glyph.setColor(badge.glyph().alarm() ? TileGrid.BAD : TileGrid.SUB);
            c.drawText(badge.glyph().text, x, cy - (glyph.ascent() + glyph.descent()) / 2, glyph);
            x += glyphW();
        }
        float half = outline.getStrokeWidth() / 2;
        body.set(x + half, cy - bodyH / 2 + half, x + bodyW - half, cy + bodyH / 2 - half);
        // 남은 양만큼 안을 채운다 (맥처럼 숫자 뒤에)
        float inset = outline.getStrokeWidth() * 1.5f;
        float inner = body.width() - 2 * inset;
        c.drawRoundRect(body.left + inset, body.top + inset, body.left + inset + inner * badge.level(), body.bottom - inset,
                rad / 2, rad / 2, fill);
        c.drawRoundRect(body, rad, rad, outline);
        outline.setStyle(Paint.Style.FILL);
        c.drawRoundRect(x + bodyW, cy - nubH / 2, x + bodyW + nubW, cy + nubH / 2, nubW / 2, nubW / 2, outline);
        outline.setStyle(Paint.Style.STROKE);
        number.setColor(badge.low() ? TileGrid.BAD : TileGrid.TEXT);
        c.drawText(badge.number(), body.centerX(), cy - (number.ascent() + number.descent()) / 2, number);
    }
}
