package io.github.gjaku1031.pocketop.ui;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;

/**
 * Pocketop 화살표: Pocketop 이 직접 그리는 커서 모양은 이것 하나다. 모니터 안내, 문라이트의 상태 글, 모니터 모달 위에만 나온다
 * ({@code PocketopCursor}).
 */
public final class PocketopArrow {
    private PocketopArrow() { }

    /** 화살표를 그리는 붓 (macOS 화살표: 검은 몸통 + 흰 테두리 + 옅은 그림자). */
    public static final class Brush {
        private final Paint body = new Paint(Paint.ANTI_ALIAS_FLAG), edge = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();

        /** 붓을 만든다 (Paint 를 쥔다: 그릴 때마다 만들지 않게). */
        public Brush() {
            body.setColor(Color.BLACK);
            body.setShadowLayer(4, 1, 2, Color.argb(110, 0, 0, 0));
            edge.setColor(Color.WHITE);
            edge.setStyle(Paint.Style.STROKE);
            edge.setStrokeWidth(2.4f);
            edge.setStrokeJoin(Paint.Join.ROUND);
        }

        /**
         * 화살표를 끝이 (x, y) 를 가리키게 그린다 (배율 s)
         *
         * @param c 그릴 캔버스
         * @param x 가리킬 자리 x (px)
         * @param y 가리킬 자리 y (px)
         * @param s 배율
         */
        public void draw(Canvas c, float x, float y, float s) {
            path.reset();
            path.moveTo(x, y);
            path.lineTo(x, y + 17 * s);
            path.lineTo(x + 4.2f * s, y + 13.1f * s);
            path.lineTo(x + 6.9f * s, y + 19.3f * s);
            path.lineTo(x + 9.3f * s, y + 18.3f * s);
            path.lineTo(x + 6.7f * s, y + 12.3f * s);
            path.lineTo(x + 12.2f * s, y + 12.3f * s);
            path.close();
            c.drawPath(path, edge);
            c.drawPath(path, body);
        }
    }
}
