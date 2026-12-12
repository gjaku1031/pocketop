package io.github.gjaku1031.pocketop.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.View;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.usage.UsageRows;

import java.util.Collections;
import java.util.List;

/**
 * 폰 덱 오른쪽 칸의 폰 사용량 패널 (#283): 맨 위 한 줄에 CPU·GPU·메모리 막대 셋, 그 아래 {@link UsageRows.Row} 줄들 (#464).
 * 막대 안에 색과 숫자를 넣는다 (사용자 12-08): 바탕 홈 위에 폰 전체(파랑), 그 위 왼쪽부터 Deck(+우분투) 몫(연보라)을 겹치고,
 * 왼쪽에 이름, 오른쪽에 숫자(전체 %, #474). 색은 반쯤 비쳐 그 위 글이 읽히게.
 * 뷰 하나가 Canvas 로 다 그린다: 2초마다 글이 바뀌어도 레이아웃을 다시 하지 않고 이 뷰만 다시 그린다
 * (폰 화면 그리기가 모니터 박자를 다투지 않게, #283 정한 것). 높이는 줄 수로만 정해진다.
 */
public final class UsageView extends View {
    private static final int TRACK = TileGrid.TILE,
            /** 막대 채움: 글이 읽히게 반쯤 비친다 */
            PHONE = (Theme.BLUE & 0x00FFFFFF) | 0x73000000, DECK = (Theme.MAUVE & 0x00FFFFFF) | 0xB3000000;

    private final Paint label = new Paint(Paint.ANTI_ALIAS_FLAG), value = new Paint(Paint.ANTI_ALIAS_FLAG),
            note = new Paint(Paint.ANTI_ALIAS_FLAG), bar = new Paint(Paint.ANTI_ALIAS_FLAG),
            meterLabel = new Paint(Paint.ANTI_ALIAS_FLAG), meterText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float rowH, meterH, gap, pad;
    private List<UsageRows.Meter> meters = Collections.emptyList();
    private List<UsageRows.Row> rows = Collections.emptyList();

    public UsageView(Context c) {
        super(c);
        float sp = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 1, getResources().getDisplayMetrics());
        label.setTextSize(13 * sp);
        label.setColor(TileGrid.SUB);
        label.setTypeface(Typeface.DEFAULT_BOLD);
        value.setTextSize(14 * sp);
        value.setTypeface(Typeface.DEFAULT_BOLD);
        note.setTextSize(13 * sp);
        meterLabel.setTextSize(12 * sp);
        meterLabel.setTypeface(Typeface.DEFAULT_BOLD);
        meterLabel.setColor(TileGrid.TEXT);
        meterText.setTextSize(14 * sp);
        meterText.setTypeface(Typeface.DEFAULT_BOLD);
        meterText.setTextAlign(Paint.Align.RIGHT);
        // 숫자 폭을 고르게: 2초마다 바뀌어도 글이 옆으로 흔들리지 않게
        for (Paint p : new Paint[]{value, note, meterText}) p.setFontFeatureSettings("tnum");
        rowH = 26 * sp;
        meterH = 28 * sp;
        gap = 8 * sp;
        pad = 8 * sp;
        setFocusable(false);
    }

    /** 새 막대·줄 (메인 스레드). 줄 수가 바뀔 때만 레이아웃을 다시 한다 */
    public void set(List<UsageRows.Meter> meters, List<UsageRows.Row> rows) {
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
        float labelW = label.measureText(Texts.get(R.string.usage_temperature)) + gap * 2;   // 스트림도 이 안에 든다 (두 언어 다)
        for (UsageRows.Row r : rows) {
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

    /** 막대 하나: 바탕 홈, 폰 전체(파랑), 그 위 Deck 몫(연보라). 안에 이름(왼쪽)과 숫자(오른쪽) */
    private void drawMeter(Canvas c, UsageRows.Meter m, float l, float top, float w) {
        float r = l + w, bottom = top + meterH, rad = meterH * 0.28f;
        bar.setColor(TRACK);
        c.drawRoundRect(l, top, r, bottom, rad, rad, bar);
        c.save();
        c.clipRect(l, top, r, bottom);
        if (!Float.isNaN(m.total()) && m.total() > 0) {
            bar.setColor(PHONE);
            c.drawRoundRect(l, top, l + Math.max(rad * 2, w * m.total()), bottom, rad, rad, bar);
        }
        if (!Float.isNaN(m.part()) && m.part() > 0) {
            // 둘 다 알면 Deck 몫이 폰 전체를 넘지 않게 그린다: GPU 는 두 값의 창이 달라(KGSL 1초, gpuwork 2초) 잠깐 넘을 수 있다 (글은 그대로)
            float p = Float.isNaN(m.total()) ? m.part() : Math.min(m.part(), m.total());
            bar.setColor(DECK);
            c.drawRoundRect(l, top, l + Math.max(rad * 2, w * p), bottom, rad, rad, bar);
        }
        float cy = top + meterH / 2;
        meterText.setColor(m.tone() == UsageRows.Tone.TEXT ? TileGrid.TEXT : color(m.tone()));
        c.drawText(m.text(), r - pad, cy - (meterText.ascent() + meterText.descent()) / 2, meterText);
        // 이름은 숫자가 남긴 자리에만: 막대가 좁으면 이름을 빼서 숫자와 겹치지 않게
        if (meterLabel.measureText(m.label()) <= w - 2 * pad - meterText.measureText(m.text()) - gap)
            c.drawText(m.label(), l + pad, cy - (meterLabel.ascent() + meterLabel.descent()) / 2, meterLabel);
        c.restore();
    }

    private static int color(UsageRows.Tone t) {
        switch (t) {
            case WARN: return Theme.YELLOW;
            case BAD: return Theme.RED;
            case DIM: return TileGrid.SUB;
            default: return TileGrid.TEXT;
        }
    }
}
