package io.github.gjaku1031.pocketop.input;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.gui.GuiClient;
import io.github.gjaku1031.pocketop.moonlight.FakeStreamEngine;
import io.github.gjaku1031.pocketop.moonlight.MoonlightStream;
import io.github.gjaku1031.pocketop.moonlight.StreamInput;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.LongConsumer;

/** MouseController 의 원 그리기 (#187): 진짜 마우스와 같은 입구, 저절로 끝남, 사람 입력이 이김 */
class MouseCircleDriveTest {
    static final long FRAME = 16_666_667L;
    final List<float[]> moves = new ArrayList<>();
    /** 마지막으로 본 Pocketop 커서 자리 (MouseController 의 처음 자리) */
    float lastX = 200, lastY = 200;
    final List<int[]> guiMoves = new ArrayList<>();
    int cursorMoves;
    int width = 1920, height = 1080;
    LongConsumer pending;
    long now = 1_000_000_000L;
    GuiClient gui;
    StreamInput stream;

    final MouseController mouse = new MouseController(new MouseController.Host() {
        @Override public int viewWidth() { return width; }
        @Override public int viewHeight() { return height; }
        @Override public void cursorMoved() {
            cursorMoves++;
            // 데스크탑·문라이트가 아니면(모니터 안내) Pocketop 커서만 옮긴다: 자리가 바뀐 것만 모은다 (보이기만 바뀐 것은 빼고)
            if (gui == null && stream == null && (mouse.x != lastX || mouse.y != lastY)) moves.add(new float[]{mouse.x, mouse.y});
            lastX = mouse.x;
            lastY = mouse.y;
        }
        @Override public GuiClient gui() { return gui; }
        @Override public StreamInput stream() { return stream; }
    });

    { mouse.frames = f -> pending = f; }

    /** 다음 박자 하나. 박자를 청한 것이 없으면 false */
    boolean frame() {
        LongConsumer f = pending;
        if (f == null) return false;
        pending = null;
        f.accept(now);
        now += FRAME;
        return true;
    }

    int runAll() { int n = 0; while (frame()) n++; return n; }

    @Test
    void 첫_박자에_시작_자리로_옮긴_뒤_원을_돌고_돌아와_저절로_멈춘다() {
        mouse.sensitivity = 1.6f;
        mouse.circle(MouseCircle.of(1, 300, 1), true);
        assertTrue(mouse.circling());
        assertTrue(moves.isEmpty(), "옮기기는 첫 박자에 (모니터 화면이 배치된 뒤)");
        frame();
        assertEquals(1, moves.size(), "먼저 시작 자리(가운데 + 반지름)로");
        assertEquals(1260, mouse.x, 0.01); assertEquals(540, mouse.y, 0.01);
        int frames = 1 + runAll();
        assertFalse(mouse.circling(), "끝나면 저절로 멈춘다");
        assertEquals(61, frames, "1초 60박자 + 시간이 다 된 박자");
        assertEquals(1260, mouse.x, 0.05, "감도를 거쳐도 시작 자리로 돌아온다");
        assertEquals(540, mouse.y, 0.05);
        // 반지름은 모니터 px (감도를 곱한 뒤): 가장 왼쪽은 가운데 - 반지름
        float minX = Float.MAX_VALUE;
        for (float[] m : moves) minX = Math.min(minX, m[0]);
        assertEquals(1260 - 600, minX, 0.5);
        assertTrue(cursorMoves > 0, "진짜 마우스와 같은 길: 커서 옮기기 (모니터 창을 다시 그릴지는 Pocketop 커서 module, PocketopCursorTest)");
        assertTrue(mouse.visible());
    }

    @Test
    void 모니터_화면이_아직_배치되지_않았으면_옮기지_않고_그_자리에서_돈다() {
        width = 0; height = 0;
        mouse.circle(MouseCircle.of(1, 300, 1), true);
        frame();
        assertTrue(moves.isEmpty(), "크기 0 에서 가운데로 옮기면 0,0 에 붙는다");
    }

    @Test
    void 마우스_잡기가_꺼져_숨은_커서는_되살리지_않는다() {
        assertFalse(mouse.visible(), "처음엔 숨은 커서");
        mouse.circle(MouseCircle.of(1, 300, 1), false);
        runAll();
        assertFalse(mouse.visible());
        assertTrue(moves.size() > 1, "움직임은 그대로 넣는다");
    }

    @Test
    void 진짜_마우스가_움직이면_멈춘다() {
        mouse.circle(MouseCircle.of(30, 300, 1), true);
        frame(); frame();
        mouse.captured(false, 0, 0, 0, 0, 0);
        assertTrue(mouse.circling(), "움직임·버튼 변화가 없는 사건은 사람 입력이 아니다");
        mouse.captured(false, 3, 0, 0, 0, 0);
        assertFalse(mouse.circling());
        int n = moves.size();
        frame();
        assertEquals(n, moves.size(), "멈춘 뒤 청해 둔 박자는 아무것도 넣지 않는다");
        assertFalse(frame(), "다음 박자도 청하지 않는다");
    }

    @Test
    void 버튼이나_휠도_사람_입력이다() {
        mouse.circle(MouseCircle.of(30, 300, 1), true);
        mouse.captured(true, 0, 0, 0, 1, 0);
        assertFalse(mouse.circling(), "휠");
        mouse.circle(MouseCircle.of(30, 300, 1), true);
        mouse.captured(false, 0, 0, android.view.MotionEvent.BUTTON_PRIMARY, 0, 0);
        assertFalse(mouse.circling(), "버튼");
    }

    @Test
    void 새_원은_돌던_원을_바꾸고_stop_은_멈춘다() {
        mouse.circle(MouseCircle.of(30, 300, 1), true);
        LongConsumer old = pending;
        mouse.circle(MouseCircle.of(30, 100, 1), true);
        old.accept(now);
        assertTrue(moves.isEmpty(), "바뀐 원의 박자는 넣지 않는다");
        assertTrue(mouse.stopCircle("시험"));
        assertFalse(mouse.stopCircle("시험"), "이미 멈춤");
    }

    @Test
    void 우분투_GUI_는_컴포지터_move_와_커서_레이어로() {
        gui = new GuiClient(null) {
            @Override public boolean move(int x, int y) { guiMoves.add(new int[]{x, y}); return true; }
            @Override public boolean button(int btn, boolean down) { throw new AssertionError("버튼은 누르지 않는다"); }
        };
        mouse.circle(MouseCircle.of(1, 300, 1), true);
        runAll();
        assertEquals(1 + 60, guiMoves.size(), "시작 자리로 + 이동이 있는 박자마다 (첫 박자의 원 이동은 0)");
        assertEquals(1260, guiMoves.get(0)[0]); assertEquals(540, guiMoves.get(0)[1]);
        int minX = Integer.MAX_VALUE;
        for (int[] m : guiMoves) minX = Math.min(minX, m[0]);
        assertEquals(660, minX, 1);
        assertTrue(cursorMoves >= 61, "이동마다 커서 옮기기 (모니터 창을 다시 그리지 않는 것은 PocketopCursorTest)");
    }

    /** 영상이 오는 스트림 (StreamInputTest 와 같은 가짜) */
    private FakeStreamEngine streaming() {
        FakeStreamEngine engine = new FakeStreamEngine();
        MoonlightStream s = new MoonlightStream(engine, engine, engine.refresh.rate);
        engine.pc = FakeStreamEngine.pc("집PC", "192.0.2.10");
        s.surfaceReady("모니터", null, 2560, 1440);
        s.enter();
        engine.events.started();
        engine.log.clear();
        stream = s.input();
        return engine;
    }

    @Test
    void 문라이트는_감도_없이_PC_로_보내고_Pocketop_커서를_옮기지_않는다() {
        FakeStreamEngine engine = streaming();
        engine.log.clear();
        mouse.sensitivity = 1.6f;
        float x0 = mouse.x;
        mouse.circle(MouseCircle.of(1, 300, 1), true);
        assertFalse(mouse.visible(), "문라이트는 영상 속 PC 커서 하나: Pocketop 커서를 숨긴다 (#400)");
        runAll();
        assertEquals(x0, mouse.x, 0, "Pocketop 커서 자리는 그대로");
        int sx = 0, sy = 0, minX = 0;
        for (String l : engine.log) {
            if (!l.startsWith("move ")) continue;
            String[] p = l.substring(5).split(",");
            sx += Integer.parseInt(p[0]); sy += Integer.parseInt(p[1]);
            minX = Math.min(minX, sx);
        }
        assertEquals(-600, minX, 1, "반지름 300 = PC 에서도 300 (감도로 나누지 않는다)");
        assertEquals(0, sx, 1); assertEquals(0, sy, 1);
    }
}
