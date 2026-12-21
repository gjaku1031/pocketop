package io.github.gjaku1031.pocketop.screen.monitor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.gui.CursorPicture;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/**
 * 커서 레이어 (#135, #162): 마우스가 움직일 때 모니터 창을 다시 그리지 않고, 한 번 그려 둔 커서 레이어의 자리만 옮긴다.
 * 진짜 레이어(SurfaceControl) 자리에 한 일을 적어 두는 가짜를 쓰고, 레이어가 붙는 화면(SurfaceView)은 이름으로 대신한다.
 */
class CursorLayerTest {
    /** 가짜 레이어: 시킨 일을 순서대로 적는다 */
    private static final class FakeSprite implements CursorLayer.Sprite {
        final List<String> log;
        final String name;
        boolean canCreate = true;

        FakeSprite(List<String> log, String name) {
            this.log = log;
            this.name = name;
        }

        @Override public boolean create(float scale) {
            log.add(name + " create " + scale);
            return canCreate;
        }

        @Override public void place(float x, float y, boolean visible, CursorPicture picture) {
            log.add(name + (visible ? " show " + x + "," + y + (picture == null ? "" : " " + picture) : " hide"));
        }

        @Override public void release() { log.add(name + " release"); }
    }

    private final List<String> log = new ArrayList<>();
    private final CursorLayer<String> layer = new CursorLayer<>();
    /** 모니터 앱의 화면 둘: 우분투 GUI 와 문라이트 영상 */
    private static final String GUI = "gui", MOON = "moon";
    private final FakeSprite sprite = new FakeSprite(log, "a");
    /** null = Pocketop 화살표 */
    private static final CursorPicture ARROW = null;

    /** 밖에서 받은 그림 하나 (게스트 그림 #314). 로그에는 이름으로 */
    private static CursorPicture picture(String name) {
        return new CursorPicture(1, 1, 0, 0, 1, 1, new int[1]) {
            @Override public String toString() { return name; }
        };
    }

    @Test
    void 레이어가_없으면_커서를_맡지_않는다() {
        assertFalse(layer.show(10, 20, true, 1f, ARROW), "부른 쪽(오버레이)이 그려야 한다");
        assertTrue(log.isEmpty());
    }

    @Test
    void 처음_보일_때_한_번_그리고_그_뒤로는_자리만_옮긴다() {
        layer.attach(GUI, sprite);

        assertTrue(layer.show(10, 20, true, 1f, ARROW));
        assertTrue(layer.show(11, 21, true, 1f, ARROW));
        assertTrue(layer.show(300, 400, true, 1f, ARROW));

        assertEquals(List.of("a create 1.0", "a show 10.0,20.0", "a show 11.0,21.0", "a show 300.0,400.0"), log);
    }

    @Test
    void 자리도_보임도_그대로면_아무것도_보내지_않는다() {
        layer.attach(GUI, sprite);
        layer.show(10, 20, true, 1f, ARROW);
        log.clear();

        assertTrue(layer.show(10, 20, true, 1f, ARROW), "휠·버튼처럼 커서가 안 움직인 입력");

        assertTrue(log.isEmpty());
    }

    @Test
    void 숨길_때는_한_번만_숨기고_숨은_동안의_이동은_보내지_않는다() {
        layer.attach(GUI, sprite);
        layer.show(10, 20, true, 1f, ARROW);
        log.clear();

        // 상대 모드: Pocketop 커서는 숨고 마우스는 계속 움직인다
        assertTrue(layer.show(10, 20, false, 1f, ARROW));
        assertTrue(layer.show(50, 60, false, 1f, ARROW));
        assertTrue(layer.show(90, 95, false, 1f, ARROW));
        assertEquals(List.of("a hide"), log);

        layer.show(90, 95, true, 1f, ARROW);
        assertEquals(List.of("a hide", "a show 90.0,95.0"), log);
    }

    @Test
    void 숨긴_채로_시작하면_레이어를_만들지_않는다() {
        layer.attach(GUI, sprite);

        assertTrue(layer.show(10, 20, false, 1f, ARROW));

        assertTrue(log.isEmpty(), "보일 일이 생길 때 만든다");
    }

    @Test
    void 커서_배율이_바뀌면_다시_그린다() {
        layer.attach(GUI, sprite);
        layer.show(10, 20, true, 1f, ARROW);
        log.clear();

        layer.show(10, 20, true, 1.5f, ARROW);

        assertEquals(List.of("a release", "a create 1.5", "a show 10.0,20.0"), log);
    }

    @Test
    void 레이어를_못_만들면_포기하고_오버레이에_맡긴다() {
        sprite.canCreate = false;
        layer.attach(GUI, sprite);

        assertFalse(layer.show(10, 20, true, 1f, ARROW));
        assertFalse(layer.show(11, 21, true, 1f, ARROW));

        assertEquals(List.of("a create 1.0"), log, "움직일 때마다 다시 만들어 보지 않는다");
    }

    @Test
    void 화면의_표면이_사라지면_놓고_새_표면이_오면_거기에_다시_만든다() {
        layer.attach(GUI, sprite);
        layer.show(10, 20, true, 1f, ARROW);
        log.clear();

        layer.detach(GUI);
        assertFalse(layer.show(10, 20, true, 1f, ARROW));
        assertEquals(List.of("a release"), log);

        FakeSprite next = new FakeSprite(log, "b");
        layer.attach(GUI, next);
        assertTrue(layer.show(10, 20, true, 1f, ARROW));
        assertEquals(List.of("a release", "b create 1.0", "b show 10.0,20.0"), log);
    }

    @Test
    void 표면이_바뀌면_옛_것을_놓는다() {
        layer.attach(GUI, sprite);
        layer.show(10, 20, true, 1f, ARROW);
        log.clear();

        layer.attach(GUI, new FakeSprite(log, "b"));

        assertEquals(List.of("a release"), log);
    }

    @Test
    void 그림이_바뀌면_자리가_그대로여도_보내고_레이어를_다시_만들지는_않는다() {
        // 게스트가 I빔·손으로 바꿈 (#314). 그림마다의 레이어는 레이어 쪽이 쥔다
        CursorPicture hand = picture("hand"), beam = picture("beam");
        layer.attach(GUI, sprite);
        layer.show(10, 20, true, 1f, ARROW);
        log.clear();

        assertTrue(layer.show(10, 20, true, 1f, hand));
        assertTrue(layer.show(10, 20, true, 1f, hand), "같은 그림·자리는 다시 보내지 않는다");
        assertTrue(layer.show(11, 20, true, 1f, beam));

        assertEquals(List.of("a show 10.0,20.0 hand", "a show 11.0,20.0 beam"), log);
    }

    @Test
    void 숨겼다_보이면_바뀐_그림으로_보인다() {
        layer.attach(GUI, sprite);
        layer.show(10, 20, true, 1f, picture("hand"));
        layer.show(10, 20, false, 1f, ARROW);
        log.clear();

        assertTrue(layer.show(10, 20, true, 1f, ARROW));

        assertEquals(List.of("a show 10.0,20.0"), log);
    }

    @Test
    void 붙어_있는_화면을_알려_준다() {
        assertNull(layer.host());

        layer.attach(GUI, sprite);
        assertEquals(GUI, layer.host());

        layer.detach(GUI);
        assertNull(layer.host());
    }

    @Test
    void 붙은_화면이_보이고_상태_글이_덮지_않았으면_레이어에_둔다() {
        // 우분투 GUI 든 문라이트 영상이든 같다: 규칙에 모니터 앱이 없다
        layer.attach(GUI, sprite);
        assertTrue(layer.onScreen(true, false));

        layer.attach(MOON, new FakeSprite(log, "b"));
        assertTrue(layer.onScreen(true, false));
    }

    @Test
    void 상태_글_화면이_덮었거나_화면이_안_보이면_레이어에_두지_않는다() {
        layer.attach(MOON, sprite);

        assertFalse(layer.onScreen(true, true), "문라이트 연결 전·끊긴 뒤: 레이어는 상태 글 밑에 깔린다");
        assertFalse(layer.onScreen(false, false), "화면이 숨었다");
    }

    @Test
    void 붙은_화면이_없으면_레이어에_두지_않는다() {
        // 터미널, Surface 가 생기기 전, 사라진 뒤
        assertFalse(layer.onScreen(true, false));

        layer.attach(GUI, sprite);
        layer.detach(GUI);
        assertFalse(layer.onScreen(true, false));
    }

    @Test
    void 모니터_앱이_바뀌면_옛_화면에서_놓고_새_화면에_만든다() {
        // 우분투 GUI → 문라이트: GUI 화면의 Surface 가 사라지고 영상의 Surface 가 생긴다
        layer.attach(GUI, sprite);
        layer.show(10, 20, true, 1f, ARROW);
        log.clear();

        layer.detach(GUI);
        layer.attach(MOON, new FakeSprite(log, "b"));
        assertTrue(layer.show(10, 20, true, 1f, ARROW));

        assertEquals(MOON, layer.host());
        assertEquals(List.of("a release", "b create 1.0", "b show 10.0,20.0"), log);
    }

    @Test
    void 새_화면에_붙은_뒤에_온_옛_화면의_사라짐은_새_레이어를_지우지_않는다() {
        // 순서가 뒤집혀도: 새 화면의 Surface 가 먼저 생기고 옛 화면의 Surface 가 나중에 사라진다
        layer.attach(GUI, sprite);
        layer.show(10, 20, true, 1f, ARROW);
        layer.attach(MOON, new FakeSprite(log, "b"));
        layer.show(10, 20, true, 1f, ARROW);
        log.clear();

        layer.detach(GUI);

        assertEquals(MOON, layer.host());
        assertTrue(layer.show(30, 40, true, 1f, ARROW), "커서는 새 화면의 레이어가 계속 맡는다");
        assertEquals(List.of("b show 30.0,40.0"), log);
    }

    @Test
    void 레이어를_못_만든_화면도_사라질_때까지는_붙어_있는_화면이다() {
        // 붙은 화면은 그대로이고 커서만 오버레이가 그린다. 그 화면의 Surface 가 새로 오면 다시 해 본다
        sprite.canCreate = false;
        layer.attach(GUI, sprite);
        assertFalse(layer.show(10, 20, true, 1f, ARROW));

        assertEquals(GUI, layer.host());

        layer.attach(GUI, new FakeSprite(log, "b"));
        assertTrue(layer.show(10, 20, true, 1f, ARROW));
    }

    @Test
    void 만들지_않은_레이어는_놓지_않는다() {
        layer.attach(GUI, sprite);

        layer.detach(GUI);

        assertTrue(log.isEmpty());
    }

    @Test
    void 숨은_동안_그림이_바뀌면_다시_보일_때_새_그림으로_놓는다() {
        CursorPicture old = picture("old"), next = picture("next");
        layer.attach(GUI, sprite);
        layer.show(10, 20, true, 1f, old);
        layer.show(10, 20, false, 1f, old);
        log.clear();

        layer.show(10, 20, false, 1f, next);
        layer.show(10, 20, true, 1f, next);

        assertEquals(List.of("a show 10.0,20.0 next"), log);
    }
}
