package io.github.gjaku1031.pocketop.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.View;

import io.github.gjaku1031.pocketop.widget.WidgetEngine;

import java.util.List;

/** 폰 덱 위젯의 그래프 (#42): 사용량 막대와 같은 홈 안에 지난 값을 왼쪽(오래된 것)부터 이은 선, 왼쪽 위에 이름, 오른쪽 위에 지금 글 */
public final class GraphView extends View {
    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG),
            label = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float boxH, gap, pad;
    private final Path path = new Path();
    private String name = "", now = "";
    private List<Float> values = List.of();

    public GraphView(Context c) {
        super(c);
        float sp = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 1, getResources().getDisplayMetrics());
        track.setColor(TileGrid.TILE);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(2 * sp);
        line.setStrokeJoin(Paint.Join.ROUND);
        line.setColor(Theme.BLUE);
        label.setTextSize(12 * sp);
        label.setTypeface(Typeface.DEFAULT_BOLD);
        label.setColor(TileGrid.SUB);
        text.setTextSize(14 * sp);
        text.setTypeface(Typeface.DEFAULT_BOLD);
        text.setTextAlign(Paint.Align.RIGHT);
        text.setFontFeatureSettings("tnum");
        boxH = 56 * sp;
        gap = 8 * sp;
        pad = 8 * sp;
        setFocusable(false);
    }

    /** @param values 0~1, 오래된 것부터 */
    public void set(String name, String now, int color, List<Float> values) {
        this.name = name;
        this.now = now;
        this.values = values;
        text.setColor(color);
        invalidate();
    }

    @Override protected void onMeasure(int w, int h) {
        setMeasuredDimension(MeasureSpec.getSize(w), Math.round(boxH + gap + getPaddingTop() + getPaddingBottom()));
    }

    @Override protected void onDraw(Canvas c) {
        float l = getPaddingLeft(), r = getWidth() - getPaddingRight(), top = getPaddingTop(), bottom = top + boxH;
        c.drawRoundRect(l, top, r, bottom, pad, pad, track);
        float base = top + pad - text.ascent();
        c.drawText(now, r - pad, base, text);
        if (label.measureText(name) <= r - l - 3 * pad - text.measureText(now)) c.drawText(name, l + pad, base, label);
        // 가로는 늘 다 찼을 때의 칸 수로 나눈다: 값이 적을 때 선이 늘어나 보이지 않게
        float step = (r - l - 2 * pad) / (WidgetEngine.HISTORY - 1), low = bottom - pad, high = base + pad / 2;
        path.rewind();
        for (int i = 0; i < values.size(); i++) {
            float x = r - pad - step * (values.size() - 1 - i), y = low - (low - high) * values.get(i);
            if (i == 0) path.moveTo(x, y); else path.lineTo(x, y);
        }
        c.drawPath(path, line);
    }
}
