package io.github.gjaku1031.pocketop.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.TypedValue;
import android.view.View;

import io.github.gjaku1031.pocketop.widget.WidgetValue.Bar;
import io.github.gjaku1031.pocketop.widget.WidgetValue.Line;
import io.github.gjaku1031.pocketop.widget.WidgetValue.Tone;

import java.util.Collections;
import java.util.List;

/**
 * 폰 화면 위젯의 막대와 줄: 맨 위 한 줄에 막대들, 그 아래 {@link Line} 줄들. 위젯 하나는 둘 가운데 하나만 쓴다.
 * 막대 안에 색과 숫자를 넣는다 (사용자 12-08): 바탕 홈 위에 전체(파랑), 그 위 왼쪽부터 그 안의 몫(연보라)을 겹치고,
 * 왼쪽에 이름, 오른쪽에 숫자. 색은 반쯤 비쳐 그 위 글이 읽히게.
 * 뷰 하나가 Canvas 로 다 그린다: 2초마다 글이 바뀌어도 레이아웃을 다시 하지 않고 이 뷰만 다시 그린다
 * (폰 화면 그리기가 모니터 박자를 다투지 않게). 높이는 줄 수로만 정해진다.
 */
public final class UsageView extends View {
    /** 막대 채움: 글이 읽히게 반쯤 비친다 */
    private final int phone = (TileGrid.ACCENT & 0x00FFFFFF) | 0x73000000, pocketop = (TileGrid.SPECIAL & 0x00FFFFFF) | 0xB3000000;

    private final Paint label = new Paint(Paint.ANTI_ALIAS_FLAG), value = new Paint(Paint.ANTI_ALIAS_FLAG),
            note = new Paint(Paint.ANTI_ALIAS_FLAG), bar = new Paint(Paint.ANTI_ALIAS_FLAG),
            meterLabel = new Paint(Paint.ANTI_ALIAS_FLAG), meterText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float rowH, meterH, gap, pad;
    private List<Bar> meters = Collections.emptyList();
    private List<Line> rows = Collections.emptyList();

    /**
     * 사용량 막대·줄 뷰를 만든다. 처음에는 비어 있다.
     *
     * @param c 그릴 화면의 Context
     */
    public UsageView(Context c) {
        super(c);
        float sp = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 1, getResources().getDisplayMetrics());
        label.setTextSize(13 * sp);
        label.setColor(TileGrid.SUB);
        label.setTypeface(Fonts.pocketop(true));
        value.setTextSize(14 * sp);
        value.setTypeface(Fonts.pocketop(true));
        note.setTextSize(13 * sp);
        note.setTypeface(Fonts.pocketop(false));
        meterLabel.setTextSize(12 * sp);
        meterLabel.setTypeface(Fonts.pocketop(true));
        meterLabel.setColor(TileGrid.TEXT);
        meterText.setTextSize(14 * sp);
        meterText.setTypeface(Fonts.pocketop(true));
        meterText.setTextAlign(Paint.Align.RIGHT);
        // 숫자 폭을 고르게: 2초마다 바뀌어도 글이 옆으로 흔들리지 않게
        for (Paint p : new Paint[]{value, note, meterText}) p.setFontFeatureSettings("tnum");
        rowH = 26 * sp;
        meterH = 28 * sp;
        gap = 8 * sp;
        pad = 8 * sp;
        setFocusable(false);
    }

    /**
     * 새 막대·줄 (메인 스레드). 줄 수가 바뀔 때만 레이아웃을 다시 한다
     *
     * @param meters 맨 위 막대들 (비면 막대 줄이 없다)
     * @param rows   그 아래 줄들
     */
    public void set(List<Bar> meters, List<Line> rows) {
        boolean resize = rows.size() != this.rows.size() || meters.isEmpty() != this.meters.isEmpty();
        this.meters = meters;
        this.rows = rows;
        if (resize) requestLayout();
        invalidate();
    }

    @Override protected void onMeasure(int w, int h) {
        float meterRow = meters.isEmpty() ? 0 : meterH + gap;
        setMeasuredDimension(MeasureSpec.getSize(w), Math.round(meterRow + rows.size() * rowH + getPaddingTop() + getPaddingBottom()));
    }

    @Override protected void onDraw(Canvas c) {
        float left = getPaddingLeft(), right = getWidth() - getPaddingRight();
        float y = getPaddingTop();
        if (!meters.isEmpty()) {
            int n = meters.size();
            float w = (right - left - gap * (n - 1)) / n;
            for (int i = 0; i < n; i++) drawMeter(c, meters.get(i), left + i * (w + gap), y, w);
            y += meterH + gap;
        }
        float labelW = labels();
        for (Line r : rows) {
            float base = y + rowH / 2 - (value.ascent() + value.descent()) / 2;
            c.drawText(r.label(), left, base, label);
            boolean hint = r.label().isEmpty();   // 이름 없는 안내 줄은 작게
            float x = hint ? left : left + labelW;
            Paint vp = hint ? note : value;
            vp.setColor(color(r.valueTone()));
            c.drawText(r.value(), x, base, vp);
            if (!r.note().isEmpty()) {
                note.setColor(color(r.noteTone()));
                c.drawText(r.note(), x + vp.measureText(r.value()) + gap * 1.5f, base, note);
            }
            y += rowH;
        }
    }

    /** 이름 칸의 너비: 첫 줄에 맞춘다. 나중에 생겼다 없어지는 줄(스트림)이 있어도 값이 옆으로 움직이지 않게. 더 긴 이름이 있으면 그것이 들어갈 만큼 */
    private float labels() {
        float w = rows.isEmpty() ? 0 : label.measureText(rows.get(0).label()) + gap * 2;
        for (Line r : rows) w = Math.max(w, label.measureText(r.label()) + gap / 4);
        return w;
    }

    /** 막대 하나: 바탕 홈, 전체(파랑), 그 위 몫(연보라). 안에 이름(왼쪽)과 숫자(오른쪽) */
    private void drawMeter(Canvas c, Bar m, float l, float top, float w) {
        float r = l + w, bottom = top + meterH, rad = meterH * 0.28f;
        bar.setColor(TileGrid.TILE);
        c.drawRoundRect(l, top, r, bottom, rad, rad, bar);
        c.save();
        c.clipRect(l, top, r, bottom);
        if (!Float.isNaN(m.total()) && m.total() > 0) {
            bar.setColor(phone);
            c.drawRoundRect(l, top, l + Math.max(rad * 2, w * m.total()), bottom, rad, rad, bar);
        }
        if (!Float.isNaN(m.part()) && m.part() > 0) {
            // 둘 다 알면 Pocketop 몫이 폰 전체를 넘지 않게 그린다: GPU 는 두 값의 창이 달라(KGSL 1초, gpuwork 2초) 잠깐 넘을 수 있다 (글은 그대로)
            float p = Float.isNaN(m.total()) ? m.part() : Math.min(m.part(), m.total());
            bar.setColor(pocketop);
            c.drawRoundRect(l, top, l + Math.max(rad * 2, w * p), bottom, rad, rad, bar);
        }
        float cy = top + meterH / 2;
        meterText.setColor(m.tone() == Tone.NORMAL ? TileGrid.TEXT : color(m.tone()));
        c.drawText(m.text(), r - pad, cy - (meterText.ascent() + meterText.descent()) / 2, meterText);
        // 이름은 숫자가 남긴 자리에만: 막대가 좁으면 이름을 빼서 숫자와 겹치지 않게
        if (meterLabel.measureText(m.label()) <= w - 2 * pad - meterText.measureText(m.text()) - gap)
            c.drawText(m.label(), l + pad, cy - (meterLabel.ascent() + meterLabel.descent()) / 2, meterLabel);
        c.restore();
    }

    /**
     * 뜻 → 색. 위젯은 모두 이것을 쓴다
     *
     * @param t 뜻 (보통·흐림·경고 따위)
     * @return 색 0xAARRGGBB
     */
    public static int color(Tone t) {
        switch (t) {
            case OK: return TileGrid.ON;
            case WARN: return TileGrid.CAUTION;
            case BAD: return TileGrid.BAD;
            case MUTED: return TileGrid.SUB;
            default: return TileGrid.TEXT;
        }
    }
}
