package io.github.gjaku1031.pocketop.phoneoutput;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.widget.FrameLayout;

/**
 * 폰 출력이 켜져 있는 동안 폰 화면을 덮는 것: 컴포지터가 그릴 Surface, 그 위의 마우스 커서, 터치.
 * 컴포지터는 이 Surface 의 자식 레이어에 폰 출력의 그림을 화면 가득 편다 (sc_layer 의 "폰 출력" 절).
 * 커서는 Pocketop 화살표 하나만 그린다: 게스트가 정한 커서 그림을 폰에서도 쓰려면 모니터의 커서 레이어({@code CursorSprite})를
 * 이 Surface 에도 붙여야 한다 (아직 안 함). 메인 스레드.
 */
@SuppressLint("ViewConstructor")   // 코드에서만 만든다 (PhoneOutput.on). XML 로 부풀리지 않는다
public final class PhoneOutputView extends FrameLayout implements SurfaceHolder.Callback {
    /** 이 화면이 알리는 것 */
    public interface Listener {
        /**
         * Surface 가 생겼거나(크기가 바뀌어도 온다) 사라졌다.
         *
         * @param s 그릴 Surface. 사라졌으면 null
         * @param w 화면의 너비 (기기 픽셀)
         * @param h 화면의 높이
         */
        void surface(Surface s, int w, int h);

        /**
         * 손가락으로 눌렀다.
         *
         * @param action 0 누름, 1 뗌, 2 움직임 (컴포지터의 pocketop_wayland_send_phone_touch 와 같은 값)
         * @param x      폰 출력 안의 가로 자리 (게스트 픽셀)
         * @param y      세로 자리
         */
        void touch(int action, float x, float y);
    }

    private final SurfaceView surface;
    private final CursorView cursor;
    private final Listener listener;
    /** 폰 출력의 크기 (게스트 픽셀): 터치와 커서의 자리를 화면 자리와 바꾸는 데 쓴다 */
    private int guestW, guestH;

    /**
     * @param ctx      이 화면을 붙일 Activity
     * @param listener Surface 와 터치를 받을 곳
     */
    public PhoneOutputView(Context ctx, Listener listener) {
        super(ctx);
        this.listener = listener;
        setBackgroundColor(0xff000000);
        surface = new SurfaceView(ctx);
        surface.getHolder().addCallback(this);
        addView(surface, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        cursor = new CursorView(ctx);
        addView(cursor, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        setKeepScreenOn(true);
    }

    /**
     * 폰 출력의 크기가 정해졌다.
     *
     * @param w 너비 (게스트 픽셀)
     * @param h 높이
     */
    public void guestSize(int w, int h) {
        guestW = w;
        guestH = h;
    }

    /**
     * 마우스 커서를 그린다.
     *
     * @param on 마우스가 폰 출력 위에 있다
     * @param x  폰 출력 안의 가로 자리 (게스트 픽셀)
     * @param y  세로 자리
     */
    public void cursor(boolean on, float x, float y) {
        float sx = guestW > 0 ? (float) getWidth() / guestW : 1, sy = guestH > 0 ? (float) getHeight() / guestH : 1;
        cursor.show(on, x * sx, y * sy);
    }

    @Override public void surfaceCreated(SurfaceHolder holder) { }

    @Override public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
        listener.surface(holder.getSurface(), width, height);
    }

    @Override public void surfaceDestroyed(SurfaceHolder holder) { listener.surface(null, 0, 0); }

    @Override public boolean onTouchEvent(MotionEvent ev) {
        if (guestW <= 0 || guestH <= 0 || getWidth() <= 0 || getHeight() <= 0) return true;
        float x = ev.getX() * guestW / getWidth(), y = ev.getY() * guestH / getHeight();
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: listener.touch(0, x, y); break;
            case MotionEvent.ACTION_MOVE: listener.touch(2, x, y); break;
            case MotionEvent.ACTION_UP: listener.touch(1, x, y); performClick(); break;
            case MotionEvent.ACTION_CANCEL: listener.touch(1, x, y); break;
            default: break;
        }
        return true;
    }

    /** 손가락을 뗀 것을 접근성 서비스에도 누름으로 알린다. 하는 일은 위 onTouchEvent 가 이미 했다 */
    @Override public boolean performClick() {
        super.performClick();
        return true;
    }

    /** Pocketop 화살표 하나를 그리는 투명한 뷰 */
    private static final class CursorView extends View {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), edge = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path arrow = new Path();
        private boolean on;
        private float x, y;

        CursorView(Context ctx) {
            super(ctx);
            float d = ctx.getResources().getDisplayMetrics().density;
            // 왼쪽 위 끝이 가리키는 자리인 화살표
            arrow.moveTo(0, 0);
            arrow.lineTo(0, 16 * d);
            arrow.lineTo(4.5f * d, 12 * d);
            arrow.lineTo(7.5f * d, 18.5f * d);
            arrow.lineTo(10 * d, 17.5f * d);
            arrow.lineTo(7 * d, 11 * d);
            arrow.lineTo(12 * d, 11 * d);
            arrow.close();
            fill.setColor(0xffffffff);
            edge.setColor(0xff000000);
            edge.setStyle(Paint.Style.STROKE);
            edge.setStrokeWidth(1.2f * d);
        }

        void show(boolean on, float x, float y) {
            if (on == this.on && x == this.x && y == this.y) return;
            this.on = on;
            this.x = x;
            this.y = y;
            invalidate();
        }

        @Override protected void onDraw(Canvas c) {
            if (!on) return;
            c.save();
            c.translate(x, y);
            c.drawPath(arrow, fill);
            c.drawPath(arrow, edge);
            c.restore();
        }
    }
}
