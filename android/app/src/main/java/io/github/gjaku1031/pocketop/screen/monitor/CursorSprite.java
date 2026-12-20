package io.github.gjaku1031.pocketop.screen.monitor;

import android.graphics.Bitmap;
import android.graphics.Paint;
import android.graphics.Rect;
import android.util.Log;
import android.view.SurfaceControl;

import androidx.annotation.RequiresApi;

import io.github.gjaku1031.pocketop.capability.Api;
import io.github.gjaku1031.pocketop.input.MouseLagProbe;
import io.github.gjaku1031.pocketop.ui.BufferLayer;
import io.github.gjaku1031.pocketop.gui.CursorPicture;
import io.github.gjaku1031.pocketop.ui.PocketopArrow;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.function.Supplier;

/**
 * 커서 레이어의 실제 SurfaceControl ({@link CursorLayer.Sprite} 의 기기 쪽, MonitorPresentation 에서 떼어 냈다): 모니터 앱의 화면
 * SurfaceView 의 자식 레이어 (화면 위, 모니터 창 아래 — 창은 그 자리가 투명하다). 커서 그림은 만들 때 소프트웨어 캔버스로 한 번만
 * 그린다 (GPU 를 거치지 않는다, {@link BufferLayer}). 그 뒤로는 자리·보임만 트랜잭션으로 바꾼다.
 * <p>
 * 어디에 어떤 z 로 두나. 부모는 {@code SurfaceView.getSurfaceControl()} = 그 뷰의 묶음 레이어이고 z 는 1 이다.
 * 그 묶음의 다른 자식은 버퍼를 받는 레이어({@code SurfaceView[…](BLAST)}, z 0)와 바탕색 레이어(맨 아래)뿐이다:
 * <pre>
 * 모니터 창 VRI-…                      ← 화면 자리는 투명, 그릴 것이 없으면 합성에서 빠진다 (PocketopCursor.Overlay.cover)
 * SurfaceView[…] (묶음)
 *  ├ pocketop-cursor                z 1   ← 여기
 *  ├ SurfaceView[…](BLAST)      z 0   문라이트: 디코더가 여기에 그린다
 *  │   ├ droiddeck_wayland_overlay  z 2   우분투 GUI: 컴포지터(:wayland 프로세스)가 Surface 로부터 만든 zero-copy 레이어들.
 *  │   ├ droiddeck_wayland_game     z 1   이 z 는 BLAST 레이어 안에서의 순서라 커서의 z 와 겨루지 않는다
 *  │   └ droiddeck_wayland_black    z 0
 *  └ Background for SurfaceView   맨 아래
 * </pre>
 * 그래서 컴포지터가 레이어를 몇 개 두든, 다시 만들든(F-16, composition recovery) 커서는 늘 그 위이고, 다른 프로세스인
 * 컴포지터와 z 를 맞출 일이 없다. 두 화면에 같은 코드를 쓰는 근거도 이것이다.
 * <p>
 * 레이어 수: 커서를 창에 그리던 때는 화면 + 모니터 창(2560x1440, 프레임마다 새 버퍼)이었고 지금은 화면 + 커서(작고 버퍼가
 * 바뀌지 않는다)다 — 수는 그대로 둘이고 창이 빠진다. 컴포지터가 overlay 레이어를 띄우면(전체 화면 창 위에 다른 창
 * 하나) 셋이 되는데, 데스크탑은 중첩 KWin 이 창 하나만 보내 11-29 실측에서 overlay 가 뜨지 않았다.
 * 잰 것 (11-29, F-23 의 표): 모니터에 레이어가 둘이던 실측은 모두 DEVICE 였다 (데스크탑 커서·game, 문라이트 영상·커서).
 * 셋이던 실측 세 번은 모두 위의 둘이 GPU 로 합쳐졌다 (문라이트 영상·커서·창 한 번, 지금은 없앤 모니터 앱의
 * overlay 가 낀 두 번). 데스크탑에서 셋인 경우는 재지 않았다. 상류 sc_layer.c 는 "2 is the cap" 이라 적지만 이 모니터의
 * 한계가 늘 둘인지, 무엇에 따라 갈리는지는 모른다.
 * <p>
 * 레이어는 Pocketop 화살표 하나와, 밖에서 받은 그림(게스트 그림)마다 하나. 화면에 올라가는 것은 늘 하나다. 메인 스레드 전용.
 */
public final class CursorSprite implements CursorLayer.Sprite {
    private static final String TAG = "PocketopPresentation";
    /** 화면의 버퍼 레이어(z 0)와 그 자식들 위 */
    private static final int ABOVE_SCREEN = 1;
    /**
     * 밖에서 받은 그림의 레이어를 최근 몇 개까지 간직하나: 게스트 커서는 I빔·손·화살표를 오가므로 다시 그리지 않고 보이기만
     * 바꾼다. 밀려난 레이어는 새 것을 보인 뒤에 놓는다 (거꾸로면 한 박자 커서가 없다)
     */
    private static final int PICTURES = 8;

    private final SurfaceControl parent;
    /** 밖에서 받은 그림을 그릴 배율: 그 화면 대 게스트 출력 ({@code GuestCursor.scale}) */
    private final float pictureScale;
    /** 마우스 지연을 재는 곳 (재지 않거나 안드로이드 13 미만이면 null) */
    private final Supplier<MouseLagProbe> lagProbe;
    private final PocketopArrow.Brush brush = new PocketopArrow.Brush();
    /** Pocketop 화살표의 레이어와 그 배율 */
    private BufferLayer arrow;
    private float scale;
    /** 그림마다 레이어 하나 (최근 {@link #PICTURES} 개, 오래 안 쓴 것부터 밀린다) */
    private final LinkedHashMap<CursorPicture, Drawn> pictures = new LinkedHashMap<>(16, 0.75f, true);
    /** 지금 자리를 받는 레이어 (다른 레이어는 숨어 있다) */
    private BufferLayer current;
    /** {@link #place} 한 번에 밀려난 그림 레이어 (마우스가 움직일 때마다 새로 만들지 않게 하나를 다시 쓴다) */
    private final ArrayList<BufferLayer> retired = new ArrayList<>();

    /** 그려 둔 레이어와 그 상자 ({너비, 높이, 가리키는 자리 x, y}) */
    private static final class Drawn {
        final BufferLayer layer;
        final int[] box;

        Drawn(BufferLayer layer, int[] box) {
            this.layer = layer;
            this.box = box;
        }
    }

    /**
     * 모니터 앱 화면 위의 커서 레이어를 만든다. 레이어는 처음 그릴 때 만든다.
     *
     * @param parent       붙일 모니터 앱 화면의 레이어
     * @param pictureScale 밖에서 받은 그림을 그릴 배율
     * @param lagProbe     마우스 지연 재기 (보일 때 묻는다, 재지 않으면 null 을 준다)
     */
    public CursorSprite(SurfaceControl parent, float pictureScale, Supplier<MouseLagProbe> lagProbe) {
        this.parent = parent;
        this.pictureScale = pictureScale;
        this.lagProbe = lagProbe;
    }

    @Override public boolean create(float scale) {
        // 자리 옮기기(Transaction.setPosition)와 버퍼 올리기(setBuffer)가 공개 API 로 있는 버전에서만 쓴다. 아니면 오버레이가 그린다
        if (!Api.android13()) return false;
        this.scale = scale;
        int[] box = PocketopArrow.box(scale);
        arrow = BufferLayer.create(parent, "pocketop-cursor", box[0], box[1], ABOVE_SCREEN, c -> brush.draw(c, box[2], box[3], scale));
        if (arrow != null) {
            Log.i(TAG, "커서 레이어 만듦 화살표 " + box[0] + "x" + box[1] + " (배율 " + scale + ")");
            return true;
        }
        Log.w(TAG, "커서 레이어를 만들지 못함: 오버레이가 그린다");
        return false;
    }

    /**
     * 그 그림의 레이어 (처음 보는 그림이면 숨긴 채로 만든다). 못 만들면 null. 밀려난 옛 레이어는 {@link #retired} 에 담는다:
     * 부른 쪽이 새 것을 보인 뒤에 놓는다
     */
    @RequiresApi(33)
    private Drawn picture(CursorPicture g) {
        Drawn d = pictures.get(g);
        if (d != null) return d;
        float s = pictureScale;
        int[] box = g.box(s);
        Bitmap bm = Bitmap.createBitmap(g.colors(), g.w, g.h, Bitmap.Config.ARGB_8888);
        Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        Rect src = new Rect(0, 0, g.w, g.h), dst = new Rect(0, 0, box[0], box[1]);
        BufferLayer l = BufferLayer.create(parent, "pocketop-cursor", box[0], box[1], ABOVE_SCREEN, c -> c.drawBitmap(bm, src, dst, paint));
        bm.recycle();
        if (l == null) return null;
        Log.i(TAG, "커서 레이어 만듦 그림 " + g.w + "x" + g.h + " 기준점 " + g.hotX + "," + g.hotY
                + " → " + box[0] + "x" + box[1] + " (" + g + ", 배율 " + s + ")");
        d = new Drawn(l, box);
        pictures.put(g, d);
        if (pictures.size() > PICTURES) {
            Iterator<Drawn> it = pictures.values().iterator();
            retired.add(it.next().layer);
            it.remove();
        }
        return d;
    }

    @Override public void place(float x, float y, boolean visible, CursorPicture picture) {
        if (!Api.android13() || arrow == null) return;
        retired.clear();
        Drawn d = picture == null ? null : picture(picture);
        // 그림을 만들지 못했으면 화살표로 (create 가 만들어 둔 것)
        BufferLayer l = d == null ? arrow : d.layer;
        int[] box = d == null ? PocketopArrow.box(scale) : d.box;
        BufferLayer old = current == l ? null : current;
        current = l;
        // 마우스 지연을 재는 중이면 옮긴 자리가 모니터에 표시된 시각을 같은 트랜잭션으로 받는다
        MouseLagProbe probe = visible ? lagProbe.get() : null;
        l.place(x - box[2], y - box[3], visible, probe == null ? null : probe.forLayer());
        // 새 그림을 보인 뒤에 옛 그림을 숨긴다: 거꾸로 하면 한 박자는 커서가 없다
        if (old != null && !retired.contains(old)) old.place(0, 0, false);
        // 밀려난 그림 레이어는 숨기지 않고 놓는다 (놓으면 화면에서 빠진다)
        for (BufferLayer r : retired) r.release();
        retired.clear();
    }

    @Override public void release() {
        if (!Api.android13() || arrow == null) return;
        arrow.release();
        arrow = null;
        for (Drawn d : pictures.values()) d.layer.release();
        pictures.clear();
        current = null;
    }
}
