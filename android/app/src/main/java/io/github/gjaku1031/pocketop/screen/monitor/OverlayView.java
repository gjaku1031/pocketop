package io.github.gjaku1031.pocketop.screen.monitor;

import android.content.Context;
import android.graphics.Canvas;
import android.view.View;

import io.github.gjaku1031.pocketop.ui.PocketopArrow;

/**
 * 모니터 창의 맨 위 뷰: Pocketop 커서 module({@link PocketopCursor})이 넘긴 화살표만 그린다 (커서 레이어가 맡지 못할 때, F-23).
 * 무엇을 언제 그릴지는 module 이 정한다: 이 뷰는 창의 투명 영역을 막을지({@link #cover})와 다시 그리기({@link #redraw})를 받는다.
 * 모니터 터미널·메뉴·입력 상자는 #412 ② 에서 걷어 냈다.
 */
public class OverlayView extends View implements PocketopCursor.Overlay {
    private final PocketopCursor<?> cursor;
    /** 화살표 붓. 커서 레이어({@link CursorSprite})도 같은 그림을 제 붓으로 그린다 */
    private final PocketopArrow.Brush brush = new PocketopArrow.Brush();
    /** 창의 투명 영역을 막고 있다 (그릴 것이 있다). module 이 {@link #cover} 로 정한다 */
    private boolean covers = true;

    OverlayView(Context c, PocketopCursor<?> cursor) {
        super(c);
        this.cursor = cursor;
        setWillNotDraw(false);
    }

    /**
     * 그릴 것이 생기거나 없어졌다: 창의 투명 영역을 다시 모으게 한다.
     * <p>
     * 그릴 것이 없는 동안은 이 뷰가 창의 투명 영역을 막지 않는다: 모니터 앱의 화면(SurfaceView: 우분투 GUI, 문라이트 영상)
     * 위에서는 그 화면이 창 전체의 구멍이 되어 SurfaceFlinger 가 모니터 창 레이어를 합성에서 뺀다. 막아 두면 빈
     * 창(2560x1440)이 늘 화면 위에 한 겹 더 올라간다. 커서 레이어까지 세 겹이던 11-29 문라이트 실측에서는 위의 둘이 GPU 로
     * 합쳐졌다 (1805프레임 중 1544, F-23)
     */
    @Override public void cover(boolean on) {
        if (on == covers) return;
        covers = on;
        requestLayout();   // 투명 영역은 배치 때 다시 모은다 (ViewRootImpl)
    }

    /** 그릴 화살표가 바뀌었다. 이 뷰를 다시 그리게 하는 길은 module 의 이 부름 하나다 */
    @Override public void redraw() { invalidate(); }

    @Override
    public boolean gatherTransparentRegion(android.graphics.Region region) {
        // 그리는 뷰는 제 자리를 투명 영역에서 뺀다 (View 의 기본). 그릴 것이 없을 때는 빼지 않는다
        if (!covers) return true;
        return super.gatherTransparentRegion(region);
    }

    @Override
    protected void onDraw(Canvas c) {
        // 커서 레이어가 맡은 동안(우분투 GUI·문라이트 화면 위)은 화살표가 없다: 여기 그리면 마우스가 움직일 때마다 창 전체를
        // 다시 올린다 (F-23). 화살표가 오는 것은 상태 글 화면이 덮은 동안과 커서 레이어를 만들지 못했을 때다.
        // 막지 않은 채 화살표가 왔으면 module 이 알리고 바로잡는다 (cover)
        PocketopCursor.Arrow a = cursor.arrow(covers);
        if (a != null) brush.draw(c, a.x, a.y, a.scale);
    }
}
