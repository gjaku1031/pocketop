package io.github.gjaku1031.pocketop.ui;

import android.graphics.Canvas;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.hardware.HardwareBuffer;
import android.hardware.SyncFence;
import android.media.Image;
import android.media.ImageReader;
import android.util.Log;
import android.view.Surface;
import android.view.SurfaceControl;

import androidx.annotation.RequiresApi;

import io.github.gjaku1031.pocketop.input.MouseLagProbe;

import java.util.function.Consumer;

/**
 * 같은 그림의 버퍼 몇 장을 가진 작은 레이어 (SurfaceControl). 그림은 만들 때 소프트웨어 캔버스로 한 번만 그리고 (GPU 를 거치지
 * 않는다, F-23), 그 뒤로는 자리·보임만 바꾸거나 버퍼를 같은 그림의 다른 장으로 갈아 끼운다.
 * <p>
 * 쓰는 곳 둘: 모니터 앱의 화면 위의 커서 레이어({@code pocketop-cursor}, 자리·보임만 바꾼다)와 마우스 지연을 재는 투명 레이어
 * ({@code pocketop-lag}). 갈아 끼우기는 자리를 옮기며 싣는 {@link #place(float, float, boolean, MouseLagProbe.Mark)} 의 mark 하나다
 * (따로 보내는 갈아 끼우기와 모니터 창의 다음 그리기에 싣던 swapInto 는 쓰는 곳이 없어 뺐다).
 * 갈아 끼우는 까닭은 시계다: 새 버퍼를 올리면 앞 버퍼의 release fence 가 "새 버퍼가 그 레이어의 화면(모니터)에 표시되는 vsync" 에
 * 신호된다 (ADR-0019). 문라이트도 영상 프레임마다 이렇게 모니터의 표시 시각을 받았으나 (시계 레이어로), 기준 화면이
 * 모니터가 된 뒤로는 박자의 표시 시각이 곧 모니터의 것이라 뺐다.
 * <p>
 * 버퍼는 {@value #BUFFERS}장을 돌려 쓴다. 둘이면 한 박자 건너 같은 버퍼를 다시 올리는데, 그 버퍼의 release fence(다음 장이
 * 표시될 때 신호된다)가 아직인 채일 수 있다 — 버퍼 줄(BufferQueue)을 쓰는 레이어는 그 fence 를 기다린 뒤에야 버퍼를 다시 쓴다.
 * 셋이면 다시 올릴 때는 두 장이 더 표시된 뒤다.
 * <p>
 * 여러 스레드에서 부른다 (자리 옮기기는 메인 스레드). 놓은 레이어를 건드리지 않게 모두 잠그고 한다
 * (잠금 안의 일은 트랜잭션 하나를 만들어 보내거나 싣는 것뿐이다). 안드로이드 13 부터다: 버퍼를 놓을 때의 fence 를 받는 공개 API 가 그때 생겼다.
 */
@RequiresApi(33)
public final class BufferLayer {
    private static final String TAG = "PocketopLayer";
    private static final int BUFFERS = 3;

    /** 버퍼에 그릴 그림. 버퍼마다 한 번씩 불린다 (캔버스는 이미 투명하게 지워져 있다) */
    public interface Painter {
        /**
         * 버퍼 하나에 그린다.
         *
         * @param c 그 버퍼의 캔버스 (투명하게 지워져 있다)
         */
        void paint(Canvas c);
    }

    private final String name;
    private final SurfaceControl layer;
    private final ImageReader reader;
    private final Image[] images = new Image[BUFFERS];
    private final HardwareBuffer[] buffers = new HardwareBuffer[BUFFERS];
    private int swaps;
    private boolean released;
    /** 지금 올라가 있는 버퍼. 다음 장을 올리면 이것의 release fence 가 다음 장의 표시 시각이다 */
    private Held held;

    /** 올린 버퍼 하나. 놓일 때(다음 장이 표시될 때) SurfaceFlinger 가 fence 를 들고 부른다 (binder 스레드) */
    private static final class Held implements Consumer<SyncFence> {
        /** 다음 장의 표시 시각을 받을 곳. 다음 장을 올리기 직전에 적는다 (없으면 fence 를 닫기만 한다) */
        volatile Consumer<SyncFence> next;

        @Override public void accept(SyncFence fence) {
            Consumer<SyncFence> to = next;
            if (to != null) to.accept(fence);
            else if (fence != null) fence.close();
        }
    }

    /**
     * parent 밑에 w x h 레이어를 숨긴 채로 만든다 (z = 형제들 사이의 순서). 못 만들면 null (로그를 남긴다)
     *
     * @param parent  붙일 화면의 레이어
     * @param name    레이어 이름 (SurfaceFlinger dump 와 로그에 보인다)
     * @param w       너비 (px)
     * @param h       높이 (px)
     * @param z       형제들 사이의 순서
     * @param painter 버퍼마다 한 번 그릴 그림
     * @return 레이어, 못 만들면 null
     */
    public static BufferLayer create(SurfaceControl parent, String name, int w, int h, int z, Painter painter) {
        if (parent == null || !parent.isValid()) {
            Log.w(TAG, name + " 레이어를 만들지 못함: 붙일 화면의 레이어가 없다");
            return null;
        }
        try {
            return new BufferLayer(parent, name, w, h, z, painter);
        } catch (RuntimeException e) {
            Log.w(TAG, name + " 레이어를 만들지 못함", e);
            return null;
        }
    }

    private BufferLayer(SurfaceControl parent, String name, int w, int h, int z, Painter painter) {
        this.name = name;
        ImageReader r = null;
        SurfaceControl sc = null;
        try {
            r = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, BUFFERS + 1,
                    HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE | HardwareBuffer.USAGE_COMPOSER_OVERLAY);
            Surface s = r.getSurface();
            for (int i = 0; i < BUFFERS; i++) {
                Canvas c = s.lockCanvas(null);
                try {
                    c.drawColor(0, PorterDuff.Mode.CLEAR);
                    painter.paint(c);
                } finally {
                    s.unlockCanvasAndPost(c);
                }
                images[i] = r.acquireNextImage();
                buffers[i] = images[i] == null ? null : images[i].getHardwareBuffer();
                if (buffers[i] == null) throw new IllegalStateException("그린 버퍼를 받지 못함 (" + i + ")");
            }
            sc = new SurfaceControl.Builder().setName(name).setParent(parent)
                    .setBufferSize(w, h).setFormat(PixelFormat.RGBA_8888).setHidden(true).build();
            held = new Held();
            try (SurfaceControl.Transaction t = new SurfaceControl.Transaction()) {
                t.setBuffer(sc, buffers[0], null, held).setLayer(sc, z).apply();
            }
        } catch (RuntimeException e) {
            if (sc != null) sc.release();
            closeBuffers(r);
            throw e;
        }
        reader = r;
        layer = sc;
    }

    /**
     * 레이어를 (x, y) 로 옮기고 보이거나 숨긴다
     *
     * @param x       왼쪽 위의 x (px, 부모 레이어 기준)
     * @param y       왼쪽 위의 y (px)
     * @param visible 보이게 두면 참
     */
    public synchronized void place(float x, float y, boolean visible) {
        place(x, y, visible, null);
    }

    /**
     * {@link #place} 와 같되, mark 가 있고 보이게 두는 것이면 같은 트랜잭션에 표시 시각 재기를 싣는다: 옮긴 자리가 모니터에 표시된
     * 시각을 받는다. 숨기는 것이면 mark 는 쓰지 않는다 (false)
     *
     * @param x       왼쪽 위의 x (px)
     * @param y       왼쪽 위의 y (px)
     * @param visible 보이게 두면 참
     * @param mark    표시 시각을 잴 표, 없으면 null
     * @return 표시 시각 재기를 실었으면 참 (놓은 레이어이거나 숨기면 거짓)
     */
    public synchronized boolean place(float x, float y, boolean visible, MouseLagProbe.Mark mark) {
        if (released || !layer.isValid()) return false;
        boolean timed = visible && mark != null;
        try (SurfaceControl.Transaction t = new SurfaceControl.Transaction()) {
            t.setPosition(layer, x, y).setVisibility(layer, visible);
            if (timed) mark.into(t, shown -> stage(t, shown));
            t.apply();
        }
        return timed;
    }

    /** 다음 장을 t 에 싣는다. 앞 장이 놓일 때의 fence(= 다음 장의 표시 시각)는 shown 이 받는다 */
    private void stage(SurfaceControl.Transaction t, Consumer<SyncFence> shown) {
        Held next = new Held();
        held.next = shown;
        held = next;
        swaps++;
        t.setBuffer(layer, buffers[swaps % BUFFERS], null, next);
    }

    /** 레이어와 버퍼를 놓는다. 그 뒤의 {@link #place} 는 아무 일도 하지 않는다 */
    public synchronized void release() {
        if (released) return;
        released = true;
        if (layer.isValid()) {
            try (SurfaceControl.Transaction t = new SurfaceControl.Transaction()) {
                t.reparent(layer, null).apply();
            }
        }
        layer.release();
        closeBuffers(reader);
        Log.i(TAG, name + " 레이어 놓음 (갈아 끼운 버퍼 " + swaps + ")");
    }

    private void closeBuffers(ImageReader r) {
        for (int i = 0; i < BUFFERS; i++) {
            if (buffers[i] != null) buffers[i].close();
            if (images[i] != null) images[i].close();
            buffers[i] = null;
            images[i] = null;
        }
        if (r != null) r.close();
    }
}
