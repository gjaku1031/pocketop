package io.github.gjaku1031.pocketop.screen.monitor;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.util.function.DoubleSupplier;

/**
 * Pocketop 커서 module: 앱이 모니터에 그리는 화살표의 자리와 보임을 정한다. 데스크탑의 커서는 KWin 이 제 그림 안에 그리고 문라이트의
 * 커서는 PC 의 영상 안에 있다. 그래서 화살표는 모니터 안내, 문라이트의 상태 글, 모니터 모달이 덮은 동안만 있다: 모달의 버튼은 마우스로 누른다.
 * <p>
 * 바깥은 상태만 알린다: 모니터 화면이 생기고 닫힘({@link #bind}·{@link #unbind}), 데스크탑이 보임({@link #desktop}), 오버레이 배치
 * ({@link #layout}), 커서가 바뀌었을 수 있음({@link #update}: 마우스 이동·잡기·설정). 오버레이는 받은 화살표만 그리고({@link #arrow}),
 * 그릴 것이 바뀔 때만 다시 그린다: 데스크탑이 보이는 동안은 마우스가 움직여도 모니터 창을 다시 그리지 않는다 (F-23).
 * 안드로이드 클래스는 로그만 쓴다 (단위 시험). Activity 에 하나, 메인 스레드 전용.
 */
public final class PocketopCursor {
    /** 로그 태그: 모니터 화면의 것과 같다 (tools/debug/moon-frames.sh·logcat-keep.py 가 이 태그로 모은다) */
    private static final String TAG = "PocketopPresentation";

    /** 마우스 쪽 ({@code MouseController}) */
    public interface Pointer {
        /**
         * 커서가 가리키는 자리 (모니터 px, 오버레이 좌표). 클릭·호버가 가는 자리와 같다
         *
         * @return x (px)
         */
        float x();
        /**
         * 커서가 가리키는 자리의 y.
         *
         * @return y (모니터 px, 오버레이 좌표)
         */
        float y();
        /**
         * Pocketop 커서가 보인다 (입력 잡기 module 의 규칙: 마우스 잡기 && 문라이트 PC 커서가 아님)
         *
         * @return 보이면 참
         */
        boolean visible();
        /**
         * 자리를 w x h 안으로 들인다 (해상도가 줄었다)
         *
         * @param w 너비 (px)
         * @param h 높이 (px)
         */
        void keepInside(int w, int h);
    }

    /** 모니터 창의 오버레이 ({@code OverlayView}): 받은 화살표({@link #arrow})만 그린다 */
    interface Overlay {
        /**
         * 창의 투명 영역을 막는다(그릴 것이 있다)·푼다. 그릴 것이 없는 동안 막지 않아야 모니터 앱의 화면 위에서 모니터 창이
         * 합성에서 빠진다 (F-23). 바뀔 때만 부른다
         */
        void cover(boolean on);
        /** 다시 그린다 (그릴 화살표가 바뀌었다) */
        void redraw();
    }

    /**
     * 오버레이가 그릴 화살표.
     *
     * @param x     가리키는 자리 (오버레이 좌표)
     * @param y     가리키는 자리의 y
     * @param scale 배율
     */
    record Arrow(float x, float y, float scale) {
        @NotShown("로그")
        @Override public String toString() { return "화살표 " + x + "," + y + " ×" + scale; }
    }

    private final Pointer pointer;
    /** 커서 배율 (설정 {@code CURSOR_SCALE}) */
    private final DoubleSupplier scale;
    /** 모니터 창의 오버레이. 모니터 화면이 없으면 null */
    private Overlay overlay;
    /** 데스크탑이 덮이지 않고 보인다 */
    private boolean desktop;
    /** 오버레이에 넘긴 화살표 (없으면 null)와, 창의 투명 영역을 막으라고 했나 (told = 새 오버레이에 아직 알리지 않음) */
    private Arrow arrow;
    private boolean covering, told;

    /**
     * Pocketop 커서를 만든다. 메인 스레드에서 쓴다.
     *
     * @param pointer 마우스 쪽
     * @param scale   커서 배율 (설정)
     */
    public PocketopCursor(Pointer pointer, DoubleSupplier scale) {
        this.pointer = pointer;
        this.scale = scale;
    }

    /** 모니터 화면이 생겼다: 그 오버레이에 지금 커서를 알린다 */
    void bind(Overlay o) {
        overlay = o;
        arrow = null;
        told = false;
        update();
    }

    /** 모니터 화면이 닫혔다 ({@code onStop}): 오버레이를 잊는다 */
    void unbind() {
        overlay = null;
        arrow = null;
        told = false;
    }

    /**
     * 모니터의 앞이 바뀌었다.
     *
     * @param shown 데스크탑의 화면이 안내나 모달에 덮이지 않고 보인다: 커서는 그 그림 안에 있다
     */
    void desktop(boolean shown) {
        desktop = shown;
        update();
    }

    /**
     * 오버레이의 배치가 바뀌었다. 해상도가 줄었으면 커서를 새 크기 안으로 들인다: 그러지 않으면 다음 이동까지 화면 밖에 있어 보이지 않는다
     */
    void layout(int w, int h) {
        if (w > 0 && h > 0) pointer.keepInside(w, h);
        update();
    }

    /** 커서의 자리·보임·배율이 바뀌었을 수 있다: 오버레이에 맞춘다. 바뀐 것이 없으면 아무 일도 없다 */
    public void update() {
        if (overlay == null) return;
        Arrow a = pointer.visible() && !desktop ? new Arrow(pointer.x(), pointer.y(), (float) scale.getAsDouble()) : null;
        boolean cover = a != null;
        if (!told || cover != covering) {
            covering = cover;
            told = true;
            overlay.cover(cover);
        }
        if (!java.util.Objects.equals(a, arrow)) {
            arrow = a;
            overlay.redraw();
        }
    }

    /**
     * 오버레이가 그릴 화살표 (없으면 null). 오버레이의 onDraw 가 부른다. viewCovers = 오버레이가 지금 창의 투명 영역을 막고 있나.
     * 그릴 것이 있는데 막지 않고 있으면 그린 것이 보이지 않는다 (창이 합성에서 빠져 있다, F-23): 알리고 바로잡는다
     */
    Arrow arrow(boolean viewCovers) {
        if (arrow != null && !viewCovers && overlay != null) {
            android.util.Log.w(TAG, "오버레이에 그릴 것(" + arrow + ")이 생겼는데 창의 투명 영역을 막지 않고 있었다: 바로잡는다");
            covering = true;
            told = true;
            overlay.cover(true);
        }
        return arrow;
    }
}
