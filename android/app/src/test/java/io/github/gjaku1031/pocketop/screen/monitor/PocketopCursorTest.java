package io.github.gjaku1031.pocketop.screen.monitor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.gui.CursorPicture;
import io.github.gjaku1031.pocketop.gui.GuestCursor;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/**
 * Pocketop 커서 module (#443): 커서의 자리·보임·모양과 그릴 곳(커서 레이어 / 모니터 창의 오버레이)을 한 곳에서 정한다.
 * 모니터 화면은 상태(덮였나, 어느 화면이 보이나, Surface 가 생겼나)만 알리고 오버레이는 받은 화살표만 그린다.
 * 진짜 레이어·오버레이 자리에 한 일을 적어 두는 가짜를 쓰고, 화면(SurfaceView)은 이름으로 대신한다.
 */
class PocketopCursorTest {
    private final List<String> log = new ArrayList<>();
    private static final String GUI = "gui", MOON = "moon";

    /** 가짜 마우스: 자리·보임은 시험이 정한다 */
    private final class FakePointer implements PocketopCursor.Pointer {
        float x = 100, y = 200;
        boolean visible = true;

        @Override public float x() { return x; }
        @Override public float y() { return y; }
        @Override public boolean visible() { return visible; }
        @Override public void keepInside(int w, int h) {
            x = Math.max(0, Math.min(w - 1, x));
            y = Math.max(0, Math.min(h - 1, y));
        }
    }

    /** 가짜 오버레이: 창의 투명 영역을 막았는지와 다시 그린 횟수를 적는다 */
    private final class FakeOverlay implements PocketopCursor.Overlay {
        boolean covering;
        int redraws;

        @Override public void cover(boolean on) {
            covering = on;
            log.add("overlay " + (on ? "cover" : "uncover"));
        }

        @Override public void redraw() { redraws++; }
    }

    /** 가짜 커서 레이어: 시킨 일을 화면 이름과 함께 적는다 */
    private final class FakeSprite implements CursorLayer.Sprite {
        final String host;
        final float pictureScale;

        FakeSprite(String host, float pictureScale) {
            this.host = host;
            this.pictureScale = pictureScale;
        }

        @Override public boolean create(float scale) {
            log.add(host + " create " + scale);
            return canCreate;
        }

        @Override public void place(float x, float y, boolean visible, CursorPicture picture) {
            log.add(host + (visible ? " show " + x + "," + y + (picture == null ? "" : " 그림 " + ((GuestCursor) picture).serial + " ×" + pictureScale) : " hide"));
        }

        @Override public void release() { log.add(host + " release"); }
    }

    private final FakePointer pointer = new FakePointer();
    private final FakeOverlay overlay = new FakeOverlay();
    private float scale = 1f;
    private boolean canCreate = true;
    /** 게스트가 정한 커서 그림 (null = 아직 모름) */
    private GuestCursor guest;
    private final PocketopCursor<String> cursor = new PocketopCursor<>(pointer, () -> guest, () -> scale, FakeSprite::new);

    /** 게스트 그림 한 장 (1x1) */
    private static GuestCursor picture(int serial) {
        int[] snap = {serial, 0, 1, 1, 0, 0, 0xff000000};
        return GuestCursor.parse(snap, snap.length);
    }

    /** 데스크탑 화면이 보이고 Surface 가 생긴 모니터 (덮이지 않음) */
    private void desktop() {
        cursor.bind(overlay);
        cursor.surfaceReady(GUI, 1f);
        cursor.screen(GUI, false, true);
        log.clear();
        overlay.redraws = 0;
    }

    @Test
    void 모니터_안내가_덮은_동안은_오버레이에_화살표를_그린다() {
        cursor.bind(overlay);
        cursor.screen(null, true, true);

        assertEquals(new PocketopCursor.Arrow(100, 200, 1f), cursor.arrow(true));
        assertEquals(List.of("overlay cover"), log);
    }

    @Test
    void 커서가_안_보이면_오버레이에_그릴_것이_없다() {
        pointer.visible = false;
        cursor.bind(overlay);
        cursor.screen(null, true, true);

        assertNull(cursor.arrow(false));
        assertEquals(List.of("overlay uncover"), log, "그릴 것이 없으면 창이 합성에서 빠지게 둔다 (F-23)");
    }

    @Test
    void 데스크탑_화면_위에서는_커서_레이어가_맡고_모니터_창은_그릴_것이_없다() {
        cursor.bind(overlay);
        cursor.surfaceReady(GUI, 1f);
        log.clear();

        cursor.screen(GUI, false, true);

        assertEquals(List.of("gui create 1.0", "gui show 100.0,200.0", "overlay uncover"), log);
        assertNull(cursor.arrow(false));
        assertTrue(cursor.update(), "커서 레이어가 맡았다");
    }

    @Test
    void 커서_레이어가_맡은_동안은_마우스가_움직여도_모니터_창을_다시_그리지_않는다() {
        desktop();

        for (int i = 1; i <= 100; i++) {
            pointer.x = 100 + i;
            cursor.update();
        }

        assertEquals(0, overlay.redraws, "#443 완료 조건 ②: 모니터 창 다시 그리기 0번");
        assertEquals(100, log.size(), "레이어의 자리만 옮긴다");
        assertEquals("gui show 200.0,200.0", log.get(99));
    }

    @Test
    void 바뀐_것이_없으면_아무_일도_없다() {
        // 폰 터미널 출력·휠처럼 커서가 그대로인 일이 와도 (예전에는 터미널 출력마다 모니터 창을 다시 그렸다, #443)
        cursor.bind(overlay);
        cursor.screen(null, true, true);
        log.clear();
        overlay.redraws = 0;

        cursor.update();
        cursor.update();

        assertTrue(log.isEmpty());
        assertEquals(0, overlay.redraws);
    }

    @Test
    void 오버레이가_그리는_동안은_자리가_바뀔_때만_다시_그린다() {
        cursor.bind(overlay);
        cursor.screen(null, true, true);
        overlay.redraws = 0;

        pointer.x = 150;
        cursor.update();
        cursor.update();

        assertEquals(1, overlay.redraws);
        assertEquals(new PocketopCursor.Arrow(150, 200, 1f), cursor.arrow(true));
    }

    @Test
    void 커서_배율이_바뀌면_레이어를_새로_그리고_오버레이도_다시_그린다() {
        desktop();
        scale = 1.5f;
        cursor.update();
        assertEquals(List.of("gui release", "gui create 1.5", "gui show 100.0,200.0"), log);

        cursor.screen(GUI, true, true);   // 모니터 안내가 덮음
        overlay.redraws = 0;
        scale = 2f;
        cursor.update();
        assertEquals(1, overlay.redraws);
        assertEquals(new PocketopCursor.Arrow(100, 200, 2f), cursor.arrow(true));
    }

    @Test
    void 모니터_안내가_덮으면_레이어를_숨기고_오버레이에_그린다() {
        desktop();

        cursor.screen(GUI, true, true);

        assertEquals(List.of("gui hide", "overlay cover"), log, "레이어는 화면의 자식이라 상태 글 밑에 깔린다");
        assertEquals(1, overlay.redraws);
        assertEquals(new PocketopCursor.Arrow(100, 200, 1f), cursor.arrow(true));
        assertFalse(cursor.update());
    }

    @Test
    void 데스크탑에서는_게스트가_정한_그림을_레이어에_쓴다() {
        guest = picture(7);
        cursor.bind(overlay);
        cursor.surfaceReady(GUI, 1.5f);
        log.clear();

        cursor.screen(GUI, false, true);

        assertEquals(List.of("gui create 1.0", "gui show 100.0,200.0 그림 7 ×1.5", "overlay uncover"), log);
    }

    @Test
    void 게스트가_아직_정하지_않았으면_Pocketop_화살표다() {
        guest = null;
        desktop();
        pointer.x = 101;

        cursor.update();

        assertEquals(List.of("gui show 101.0,200.0"), log);
    }

    @Test
    void 게스트가_커서를_숨기면_어디에도_그리지_않는다() {
        desktop();

        guest = GuestCursor.hidden(8);
        cursor.update();

        assertEquals(List.of("gui hide"), log);
        assertNull(cursor.arrow(false));
        assertEquals(0, overlay.redraws);
    }

    @Test
    void 게스트_그림이_바뀌면_자리가_같아도_새_그림을_놓는다() {
        guest = picture(1);
        desktop();

        guest = picture(2);
        cursor.update();

        assertEquals(List.of("gui show 100.0,200.0 그림 2 ×1.0"), log);
    }

    @Test
    void 모니터_안내가_덮은_데스크탑은_게스트_그림이_아니라_화살표다() {
        guest = picture(3);
        cursor.bind(overlay);
        cursor.surfaceReady(GUI, 1f);

        cursor.screen(GUI, true, true);

        assertEquals(new PocketopCursor.Arrow(100, 200, 1f), cursor.arrow(true));
    }

    @Test
    void 문라이트_상태_글_화면에는_Pocketop_화살표를_오버레이에_그린다() {
        // #443 문라이트 완료 조건 ①: 연결 전·끊김 화면에 Pocketop 화살표. 게스트 그림은 데스크탑 것이라 쓰지 않는다
        guest = picture(4);
        cursor.bind(overlay);
        cursor.surfaceReady(MOON, 1f);
        cursor.screen(MOON, true, false);

        assertEquals(new PocketopCursor.Arrow(100, 200, 1f), cursor.arrow(true));
        assertTrue(overlay.covering);
    }

    @Test
    void 문라이트_영상이_오는_동안은_Pocketop_화살표가_없다() {
        // #443 문라이트 완료 조건 ②: 영상 속 PC 커서 하나 (입력 잡기 module 이 Pocketop 커서를 숨긴다, #400)
        cursor.bind(overlay);
        cursor.surfaceReady(MOON, 1f);
        cursor.screen(MOON, true, false);
        log.clear();

        pointer.visible = false;
        cursor.screen(MOON, false, false);

        assertEquals(List.of("overlay uncover"), log, "레이어는 만들지 않고 오버레이는 지운다");
        assertNull(cursor.arrow(false));
        assertEquals(List.of("overlay uncover"), log);
    }

    @Test
    void 보이지_않는_화면에_붙은_레이어는_쓰지_않는다() {
        // 데스크탑 → 문라이트로 바뀌는 사이: 옛 화면의 Surface 가 아직 사라지지 않았다
        desktop();

        cursor.screen(MOON, true, false);

        assertEquals(List.of("gui hide", "overlay cover"), log);
    }

    @Test
    void 레이어를_못_만들면_오버레이가_그린다() {
        canCreate = false;
        cursor.bind(overlay);
        cursor.surfaceReady(GUI, 1f);

        cursor.screen(GUI, false, true);

        assertEquals(new PocketopCursor.Arrow(100, 200, 1f), cursor.arrow(true));
        assertTrue(overlay.covering);
    }

    @Test
    void Surface_가_사라지면_오버레이가_이어_그린다() {
        desktop();

        cursor.surfaceGone(GUI);

        assertEquals(List.of("gui release", "overlay cover"), log);
        assertEquals(new PocketopCursor.Arrow(100, 200, 1f), cursor.arrow(true));
    }

    @Test
    void 레이어의_자리는_붙은_화면의_왼쪽_위가_기준이다() {
        desktop();

        cursor.layout(2560, 1440, 40, 30);

        assertEquals(List.of("gui show 60.0,170.0"), log);
    }

    @Test
    void 해상도가_줄면_화면_밖의_커서를_안으로_들여_그린다() {
        pointer.x = 2500;
        pointer.y = 1400;
        desktop();

        cursor.layout(1920, 1080, 0, 0);

        assertEquals(1919, pointer.x);
        assertEquals(1079, pointer.y);
        assertEquals(List.of("gui show 1919.0,1079.0"), log);
    }

    @Test
    void 배치_전의_크기_0_은_커서를_옮기지_않는다() {
        cursor.bind(overlay);
        cursor.layout(0, 0, 0, 0);
        assertEquals(100, pointer.x);
        assertEquals(200, pointer.y);
    }

    @Test
    void 막지_않은_오버레이에_그릴_것이_오면_알리고_바로잡는다() {
        // 오버레이가 창의 투명 영역을 막지 않은 채 그리면 창이 합성에서 빠져 있어 보이지 않는다 (F-23)
        cursor.bind(overlay);
        cursor.screen(null, true, true);
        log.clear();

        assertEquals(new PocketopCursor.Arrow(100, 200, 1f), cursor.arrow(false));

        assertEquals(List.of("overlay cover"), log);
        assertTrue(overlay.covering);
    }

    @Test
    void 새_오버레이에는_지금_커서를_처음부터_알린다() {
        cursor.bind(overlay);
        cursor.screen(null, true, true);
        FakeOverlay next = new FakeOverlay();
        log.clear();

        cursor.bind(next);

        assertEquals(List.of("overlay cover"), log);
        assertEquals(1, next.redraws);
    }

    @Test
    void 모니터_화면이_닫히면_레이어를_놓고_닫힌_화면을_건드리지_않는다() {
        desktop();

        cursor.unbind();
        assertEquals(List.of("gui release"), log);
        log.clear();

        cursor.surfaceGone(GUI);   // 닫힌 화면의 Surface 가 뒤늦게 사라짐
        pointer.x = 300;
        cursor.update();
        assertTrue(log.isEmpty());
        assertEquals(0, overlay.redraws);
        assertFalse(cursor.update());
    }
}
