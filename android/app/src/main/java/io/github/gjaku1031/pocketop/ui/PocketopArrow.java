package io.github.gjaku1031.pocketop.ui;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;

import io.github.gjaku1031.pocketop.gui.CursorPicture;

/**
 * Pocketop 화살표: Pocketop 이 직접 그리는 커서 모양은 이것 하나다. 데스크탑 화면에서는 게스트가 정한 그림({@link io.github.gjaku1031.pocketop.gui.GuestCursor})을 쓰고,
 * 그 밖(모니터 안내·문라이트 상태 글)과 게스트가 아직 정하지 않은 동안 이 화살표다. 웹 칸의 I빔·손은 앞 판에서 지웠다.
 * <p>
 * 모니터 창의 오버레이와 커서 레이어가 같은 그림을 쓴다. 크기 계산({@link #extent}·{@link #box})은 순수하고, 그리기는
 * 붓({@link Brush})이 한다.
 */
public final class PocketopArrow {
    private PocketopArrow() { }

    /** 테두리(2.4)와 그림자(반지름 4, 1·2 만큼 밀림)가 그림 밖으로 나가는 폭. 배율과 무관하다 */
    public static final int MARGIN = 8;

    /**
     * 끝(가리키는 자리)에서 {왼쪽, 위, 오른쪽, 아래} 로 차지하는 크기 (배율 s, 테두리·그림자 빼고)
     *
     * @param s 배율
     * @return {왼쪽, 위, 오른쪽, 아래} (px)
     */
    public static float[] extent(float s) { return new float[]{0, 0, 12.2f * s, 19.3f * s}; }

    /**
     * 화살표를 담는 레이어: {너비, 높이, 가리키는 자리 x, 가리키는 자리 y} (px, 테두리·그림자 포함).
     * 레이어의 왼쪽 위를 "커서 자리 − 가리키는 자리" 에 두면 그림이 커서 자리를 가리킨다
     *
     * @param s 배율
     * @return {너비, 높이, 가리키는 자리 x, 가리키는 자리 y} (px)
     */
    public static int[] box(float s) {
        float[] e = extent(s);
        int x = (int) Math.ceil(e[0]) + MARGIN, y = (int) Math.ceil(e[1]) + MARGIN;
        return new int[]{x + (int) Math.ceil(e[2]) + MARGIN, y + (int) Math.ceil(e[3]) + MARGIN, x, y};
    }

    /** 화살표를 그리는 붓 (macOS 화살표: 검은 몸통 + 흰 테두리 + 옅은 그림자). 그리는 곳(오버레이, 커서 레이어)마다 하나씩 둔다 */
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
