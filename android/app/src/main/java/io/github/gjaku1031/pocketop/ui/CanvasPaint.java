package io.github.gjaku1031.pocketop.ui;

import android.graphics.Paint;
import android.graphics.Typeface;

/**
 * {@link DeckPaint} 의 기기 쪽: 안드로이드 Paint 로 글을 잰다 (#421). 글꼴은 {@link Theme#UI} 묶음, 숫자는 고른 폭(tnum) —
 * 데스크탑 위 막대 위젯이 같은 Pretendard 로 그리므로 칩 너비·자른 글이 맞는다. 그리지는 않는다 (그리기는 {@link PaintOps}, #443).
 * 메인 스레드 전용.
 */
public final class CanvasPaint implements DeckPaint {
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
    @Override public float descent(float size, Weight w) { return font(size, w).descent(); }
}
