package io.github.gjaku1031.pocketop.ui;

import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.RectF;
import android.graphics.Typeface;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * {@link PocketopPaint} 의 기기 쪽: 안드로이드 Paint 로 글을 잰다 (#421). 글꼴은 {@link Theme#UI} 묶음, 숫자는 고른 폭(tnum) —
 * 데스크탑 위 막대 위젯이 같은 Pretendard 로 그리므로 칩 너비·자른 글이 맞는다. 그리지는 않는다 (그리기는 {@link PaintOps}, #443).
 * 메인 스레드 전용.
 */
public final class CanvasPaint implements PocketopPaint {
    /** 윤곽을 뜨는 글자 크기와, 윤곽을 따라 꼭짓점을 두는 간격 (그릴 크기의 px). 데스크탑 배율 두 배에서도 각이 보이지 않게 */
    private static final float OUTLINE = 256, STEP = 0.6f;

    private final Paint t = new Paint(Paint.ANTI_ALIAS_FLAG);

    public CanvasPaint() { t.setFontFeatureSettings("tnum"); }

    private static Typeface face(Weight w) {
        switch (w) {
            case MEDIUM: return Theme.UI_MEDIUM;
            case BOLD: return Theme.UI_BOLD;
            default: return Theme.UI;
        }
    }

    private Paint font(float size, Weight w) {
        t.setTypeface(face(w));
        t.setTextSize(size);
        return t;
    }

    @Override public float measure(String s, float size, Weight w) { return font(size, w).measureText(s); }
    @Override public float ascent(float size, Weight w) { return font(size, w).ascent(); }
    /** 윤곽은 글리프마다 같으므로 한 번만 뜬다 */
    private final Map<String, float[][]> icons = new HashMap<>();

    @Override public float[][] icon(String glyph, float size) { return icons.computeIfAbsent(glyph + " " + size, k -> outline(glyph, size)); }

    private float[][] outline(String glyph, float size) {
        t.setTypeface(Fonts.icons(FontChoice.ICON_ASSET));
        if (!t.hasGlyph(glyph)) return new float[0][];
        // 크게 떠서 줄인다: 작은 크기에서는 글꼴의 힌트가 윤곽을 뭉갠다
        t.setTextSize(OUTLINE);
        Path path = new Path();
        t.getTextPath(glyph, 0, glyph.length(), 0, 0, path);
        RectF box = new RectF();
        path.computeBounds(box, true);
        float s = size / Math.max(box.width(), box.height());
        List<float[]> out = new ArrayList<>();
        PathMeasure m = new PathMeasure(path, true);
        float[] at = new float[2];
        do {
            int n = (int) Math.ceil(m.getLength() * s / STEP);
            float[] poly = new float[n * 2];
            for (int i = 0; i < n; i++) {
                m.getPosTan(m.getLength() * i / n, at, null);
                poly[2 * i] = (at[0] - box.centerX()) * s;
                poly[2 * i + 1] = (at[1] - box.centerY()) * s;
            }
            if (n > 2) out.add(poly);
        } while (m.nextContour());
        return out.toArray(new float[0][]);
    }

    @Override public float descent(float size, Weight w) { return font(size, w).descent(); }
}
