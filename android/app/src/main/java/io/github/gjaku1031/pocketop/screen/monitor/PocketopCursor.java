package io.github.gjaku1031.pocketop.screen.monitor;

import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.gui.CursorPicture;
import io.github.gjaku1031.pocketop.gui.GuestCursor;

import java.util.function.DoubleSupplier;
import java.util.function.Supplier;

/**
 * Pocketop 커서 module: 모니터 위 Pocketop 커서의 자리·보임·모양과 그릴 곳을 한 곳에서 정한다.
 * <ul>
 * <li>그릴 곳: 모니터 앱의 화면(SurfaceView: 우분투 GUI, 문라이트 영상)이 보이고 상태 글 화면이 덮지 않았으면 커서 레이어
 *     ({@link CursorLayer}, 마우스가 움직여도 모니터 창을 다시 그리지 않는다, F-23). 그 밖(모니터 안내·문라이트 상태 글, Surface 가
 *     생기기 전, 레이어를 못 만듦)에서는 모니터 창의 오버레이({@link Overlay})가 화살표를 그린다.</li>
 * <li>모양: 데스크탑 화면이 덮이지 않은 동안은 게스트가 정한 그림 (숨겼으면 없음, 아직 모르면 화살표). 그 밖은 Pocketop 화살표.
 *     문라이트 영상이 오는 동안은 Pocketop 커서가 없다 (보임은 입력 잡기 module 의 규칙, {@link Pointer#visible}).</li>
 * </ul>
 * 바깥은 상태만 알린다: 모니터 화면이 생기고 닫힘({@link #bind}·{@link #unbind}), 화면의 Surface 가 생기고 사라짐
 * ({@link #surfaceReady}·{@link #surfaceGone}), 앞 화면과 덮임({@link #screen}), 오버레이 배치({@link #layout}), 그리고
 * 커서가 바뀌었을 수 있음({@link #update}: 마우스 이동·잡기·설정·게스트 그림). 오버레이는 받은 화살표만 그린다({@link #arrow}).
 * <p>
 * 오버레이는 그릴 것이 바뀔 때만 다시 그린다: 커서 레이어가 맡은 동안은 마우스가 움직여도, 폰 터미널에 글이 쏟아져도 모니터 창은
 * 다시 그려지지 않는다. 안드로이드 클래스는 로그({@code android.util.Log}, 단위 시험에서는 아무것도 안 함)만 쓴다 (단위 시험).
 * Activity 에 하나, 메인 스레드 전용.
 *
 * @param <H> 커서 레이어가 붙는 화면 (운영에서는 SurfaceView)
 */
public final class PocketopCursor<H> {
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

    /** 화면에 커서 레이어를 만드는 것 ({@code CursorSprite}). pictureScale = 그 화면에 밖에서 받은 그림을 그릴 배율 */
    public interface Sprites<H> {
        /**
         * 그 화면에 커서 레이어를 만든다.
         *
         * @param host         커서를 그릴 화면
         * @param pictureScale 밖에서 받은 그림을 그릴 배율
         * @return 레이어
         */
        CursorLayer.Sprite make(H host, float pictureScale);
    }

    /** 오버레이가 그릴 Pocketop 화살표: 가리키는 자리 (오버레이 좌표)와 배율 */
    static final class Arrow {
        final float x, y, scale;

        Arrow(float x, float y, float scale) {
            this.x = x;
            this.y = y;
            this.scale = scale;
        }

        @Override public boolean equals(Object o) {
            if (!(o instanceof Arrow)) return false;
            Arrow a = (Arrow) o;
            return a.x == x && a.y == y && a.scale == scale;
        }

        @Override public int hashCode() { return java.util.Objects.hash(x, y, scale); }

        @NotShown("로그")
        @Override public String toString() { return "화살표 " + x + "," + y + " ×" + scale; }
    }

    private final Pointer pointer;
    /** 게스트가 정한 커서 그림 ({@code GuiClient.cursor()}). 모르면 null */
    private final Supplier<GuestCursor> guest;
    /** 커서 배율 (설정 {@code CURSOR_SCALE}) */
    private final DoubleSupplier scale;
    private final Sprites<H> sprites;
    private final CursorLayer<H> layer = new CursorLayer<>();

    /** 모니터 창의 오버레이. 모니터 화면이 없으면 null */
    private Overlay overlay;
    /** 지금 보이는 모니터 앱의 화면 (없으면 null), 상태 글 화면이 덮었나, 모니터 앱이 데스크탑인가 */
    private H shown;
    private boolean covered, desktop;
    /** 보이는 화면의 왼쪽 위 (오버레이 좌표): 커서 레이어의 좌표는 붙은 화면 기준이다 */
    private float hostX, hostY;
    /** 오버레이에 넘긴 화살표 (없으면 null)와, 창의 투명 영역을 막으라고 했나 (told = 새 오버레이에 아직 알리지 않음) */
    private Arrow arrow;
    private boolean covering, told;

    /**
     * Pocketop 커서를 만든다. 메인 스레드에서 쓴다.
     *
     * @param pointer 마우스 쪽
     * @param guest   게스트가 정한 커서 모양 (없으면 null 을 준다)
     * @param scale   커서 배율 (설정)
     * @param sprites 커서 레이어를 만드는 것
     */
    public PocketopCursor(Pointer pointer, Supplier<GuestCursor> guest, DoubleSupplier scale, Sprites<H> sprites) {
        this.pointer = pointer;
        this.guest = guest;
        this.scale = scale;
        this.sprites = sprites;
    }

    // ================= 모니터 화면이 알리는 것 =================

    /** 모니터 화면이 생겼다: 그 오버레이에 지금 커서를 알린다 */
    void bind(Overlay o) {
        overlay = o;
        arrow = null;
        told = false;
        update();
    }

    /**
     * 모니터 화면이 닫혔다 ({@code onStop}): 커서 레이어를 놓고 오버레이를 잊는다. 그 뒤 닫힌 화면에서 오는 알림
     * (Surface 가 사라짐)은 아무 일도 하지 않는다
     */
    void unbind() {
        H host = layer.host();
        if (host != null) layer.detach(host);
        overlay = null;
        shown = null;
        arrow = null;
        told = false;
    }

    /** 화면 host 에 Surface 가 생겼다 (크기가 바뀌어도 온다). 커서 레이어는 그 Surface 의 자식이라 거기에 다시 붙인다 */
    void surfaceReady(H host, float pictureScale) {
        layer.attach(host, sprites.make(host, pictureScale));
        update();
    }

    /** 화면 host 의 Surface 가 사라졌다 (다른 모니터 앱으로 감, 컴포지터가 다시 떠서 뷰를 갈아 끼움, 모니터가 빠짐) */
    void surfaceGone(H host) {
        layer.detach(host);
        update();
    }

    /**
     * 모니터의 앞이 바뀌었다.
     *
     * @param shown   보이는 모니터 앱의 화면 (데스크탑 화면·문라이트 영상, 없으면 null)
     * @param covered 상태 글 화면(모니터 안내·문라이트 상태 글)이 덮었다
     * @param desktop 모니터 앱이 데스크탑이다 (덮이지 않으면 게스트 그림을 쓴다)
     */
    void screen(H shown, boolean covered, boolean desktop) {
        this.shown = shown;
        this.covered = covered;
        this.desktop = desktop;
        update();
    }

    /**
     * 오버레이의 배치가 바뀌었다 (크기·자리). 해상도가 줄었으면 커서를 새 크기 안으로 들인다: 그러지 않으면 다음 이동까지 화면 밖에
     * 있어 보이지 않는다. (hostX, hostY) = 보이는 화면의 왼쪽 위 (오버레이 좌표, 지금은 두 화면 모두 모니터 전체라 0)
     */
    void layout(int w, int h, float hostX, float hostY) {
        this.hostX = hostX;
        this.hostY = hostY;
        if (w > 0 && h > 0) pointer.keepInside(w, h);
        update();
    }

    // ================= 커서 =================

    /**
     * 커서의 자리·보임·모양·배율이 바뀌었을 수 있다 (마우스 이동, 잡기·문라이트 커서가 바뀜, 설정, 게스트 그림): 그릴 곳에 맞춘다.
     * 바뀐 것이 없으면 아무 일도 없다. 맞춘 뒤 커서 레이어가 커서를 맡았으면 true
     *
     * @return 커서 레이어가 맡았으면 참
     */
    public boolean update() {
        float x = pointer.x(), y = pointer.y(), s = (float) scale.getAsDouble();
        boolean show = pointer.visible();
        CursorPicture picture = null;   // null = Pocketop 화살표
        if (show && desktop && !covered) {
            GuestCursor g = guest.get();
            if (g != null && g.hidden) show = false;
            else picture = g;
        }
        H host = layer.host();
        boolean screen = layer.onScreen(host != null && host == shown, covered);
        // 커서는 늘 실제 자리(클릭·호버·데스크탑으로 가는 그 자리)에 그린다: 보이는 자리와 누르는 자리가 같아야 한다
        boolean onLayer = layer.show(x - hostX, y - hostY, screen && show, s, picture) && screen;
        // 오버레이는 늘 Pocketop 화살표다 (게스트 그림은 커서 레이어만 그린다: 레이어를 못 쓰는 드문 때라 화살표로 대신한다)
        if (overlay != null) give(!onLayer && show ? new Arrow(x, y, s) : null);
        return onLayer;
    }

    /** 오버레이에 그릴 것을 넘긴다: 그릴 것이 생기거나 없어질 때만 투명 영역을, 바뀔 때만 그림을 */
    private void give(Arrow a) {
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
