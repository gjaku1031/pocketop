package io.github.gjaku1031.pocketop.shellinput;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import android.view.MotionEvent;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** 입력 상주가 읽은 마우스 → 포인터 캡처로 받던 것과 같은 값 (ADR-0037): 이동을 모으는 법, 버튼, 휠 */
class ShellMouseTest {
    private final List<String> got = new ArrayList<>();
    private final InputTally tally = new InputTally();
    /** 받는 쪽이 받는가 (마우스 잡기) */
    private boolean taken = true;
    private final ShellMouse mouse = new ShellMouse(new ShellMouse.Out() {
        @Override public boolean move(long eventNs, long oldestNs, int samples, float dx, float dy, int buttons) {
            got.add("move " + (int) dx + "," + (int) dy + " b" + buttons + " n" + samples + " t" + oldestNs + "~" + eventNs);
            return taken;
        }
        @Override public boolean wheel(float vertical, float horizontal) {
            got.add("wheel " + (int) vertical + "," + (int) horizontal);
            return taken;
        }
    }, tally, false);

    private List<String> lines() {
        List<String> out = new ArrayList<>(got);
        got.clear();
        return out;
    }

    /** 이동 보고 하나 */
    private void moved(int dx, int dy, long timeNs) {
        if (dx != 0) mouse.rel(ShellMouse.REL_X, dx);
        if (dy != 0) mouse.rel(ShellMouse.REL_Y, dy);
        mouse.report(timeNs);
    }

    @Test void 이동은_덩이를_다_읽은_뒤에_하나로_낸다() {
        moved(3, -1, 100);
        moved(2, 0, 200);
        moved(0, 5, 300);
        assertEquals(List.of(), lines(), "덩이가 끝나기 전에는 내지 않는다");
        mouse.flush();
        assertEquals(List.of("move 5,4 b0 n3 t100~300"), lines(), "모인 보고 수와 첫·마지막 시각이 지연 재기의 '묶인 사건' 이다");
        mouse.flush();
        assertEquals(List.of(), lines());
        assertEquals(1, tally.moves);
        assertEquals(3, tally.moveSamples);
    }

    @Test void 버튼이_바뀌는_보고에서_끊는다() {
        moved(10, 0, 100);
        mouse.rel(ShellMouse.REL_X, 4);
        mouse.button(0, ShellMouse.BTN_LEFT, 1);
        mouse.report(200);
        moved(1, 1, 300);
        mouse.flush();
        assertEquals(List.of("move 14,0 b" + MotionEvent.BUTTON_PRIMARY + " n2 t100~200", "move 1,1 b" + MotionEvent.BUTTON_PRIMARY + " n1 t300~300"), lines(),
                "누른 자리까지의 이동을 먼저, 그 자리에서 버튼");
        mouse.button(0, ShellMouse.BTN_LEFT, 0);
        mouse.report(400);
        assertEquals(List.of("move 0,0 b0 n0 t400~400"), lines(), "이동 없이 버튼만: 덩이 끝을 기다리지 않는다");
        assertEquals(2, tally.buttons);
    }

    @Test void 버튼은_안드로이드와_같은_비트다() {
        int[][] pairs = {{ShellMouse.BTN_LEFT, MotionEvent.BUTTON_PRIMARY}, {ShellMouse.BTN_RIGHT, MotionEvent.BUTTON_SECONDARY},
                {ShellMouse.BTN_MIDDLE, MotionEvent.BUTTON_TERTIARY}, {ShellMouse.BTN_SIDE, MotionEvent.BUTTON_BACK},
                {ShellMouse.BTN_BACK, MotionEvent.BUTTON_BACK}, {ShellMouse.BTN_EXTRA, MotionEvent.BUTTON_FORWARD},
                {ShellMouse.BTN_FORWARD, MotionEvent.BUTTON_FORWARD}};
        for (int[] p : pairs) {
            assertTrue(ShellMouse.button(p[0]));
            mouse.button(0, p[0], 1);
            mouse.report(1);
            mouse.button(0, p[0], 0);
            mouse.report(2);
            assertEquals(List.of("move 0,0 b" + p[1] + " n0 t1~1", "move 0,0 b0 n0 t2~2"), lines());
        }
        assertFalse(ShellMouse.button(30), "키보드의 키");
        assertFalse(ShellMouse.button(0x120), "조이스틱 버튼");
    }

    @Test void 같은_뜻의_옆_버튼_둘은_하나처럼_합친다() {
        mouse.button(0, ShellMouse.BTN_SIDE, 1);
        mouse.report(1);
        mouse.button(0, ShellMouse.BTN_BACK, 1);
        mouse.report(2);
        mouse.button(0, ShellMouse.BTN_SIDE, 0);
        mouse.report(3);
        assertEquals(List.of("move 0,0 b" + MotionEvent.BUTTON_BACK + " n0 t1~1"), lines(), "상태가 그대로면 내지 않는다");
    }

    @Test void 휠은_한_칸이_1_이고_위와_오른쪽이_양수다() {
        mouse.rel(ShellMouse.REL_WHEEL, 1);
        mouse.report(1);
        mouse.rel(ShellMouse.REL_WHEEL, -3);
        mouse.rel(ShellMouse.REL_HWHEEL, 2);
        mouse.report(2);
        mouse.rel(ShellMouse.REL_WHEEL_HI_RES, 120);   // 안드로이드 16 전: 칸 사건만 센다
        mouse.report(3);
        assertEquals(List.of("wheel 1,0", "wheel -3,2"), lines());
        assertEquals(2, tally.wheels);
    }

    @Test void 고해상도_휠은_그_값만_세고_없는_마우스는_칸을_센다() {
        List<String> fine = new ArrayList<>();
        ShellMouse m = new ShellMouse(new ShellMouse.Out() {
            @Override public boolean move(long eventNs, long oldestNs, int samples, float dx, float dy, int buttons) { return true; }
            @Override public boolean wheel(float vertical, float horizontal) { return fine.add(vertical + "," + horizontal); }
        }, tally, true);
        m.rel(ShellMouse.REL_WHEEL_HI_RES, 30);
        m.report(1);
        m.rel(ShellMouse.REL_WHEEL_HI_RES, 90);
        m.rel(ShellMouse.REL_WHEEL, 1);   // 한 칸이 찬 보고에는 커널이 둘 다 담는다: 두 번 세지 않는다
        m.report(2);
        m.rel(ShellMouse.REL_WHEEL, -1);
        m.rel(ShellMouse.REL_HWHEEL_HI_RES, 60);
        m.report(3);
        assertEquals(List.of("0.25,0.0", "0.75,0.0", "-1.0,0.5"), fine);
    }

    @Test void 휠이_든_보고는_이동을_먼저_낸다() {
        moved(5, 5, 100);
        mouse.rel(ShellMouse.REL_Y, 2);
        mouse.rel(ShellMouse.REL_WHEEL, -1);
        mouse.report(200);
        assertEquals(List.of("move 5,7 b0 n2 t100~200", "wheel -1,0"), lines());
    }

    @Test void 마우스가_여럿이면_버튼을_합친다() {
        mouse.button(0, ShellMouse.BTN_LEFT, 1);
        mouse.report(1);
        mouse.button(1, ShellMouse.BTN_RIGHT, 1);
        mouse.report(2);
        mouse.button(0, ShellMouse.BTN_LEFT, 0);
        mouse.report(3);
        int both = MotionEvent.BUTTON_PRIMARY | MotionEvent.BUTTON_SECONDARY;
        assertEquals(List.of("move 0,0 b" + MotionEvent.BUTTON_PRIMARY + " n0 t1~1", "move 0,0 b" + both + " n0 t2~2",
                "move 0,0 b" + MotionEvent.BUTTON_SECONDARY + " n0 t3~3"), lines());
    }

    @Test void 장치가_빠지면_그_장치의_버튼을_뗀다() {
        mouse.button(0, ShellMouse.BTN_LEFT, 1);
        mouse.report(1);
        mouse.button(1, ShellMouse.BTN_RIGHT, 1);
        mouse.report(2);
        lines();
        mouse.release(0, 50);
        assertEquals(List.of("move 0,0 b" + MotionEvent.BUTTON_SECONDARY + " n0 t50~50"), lines());
        assertTrue(mouse.anyDown());
        mouse.release(0, 60);
        mouse.release(7, 70);
        assertEquals(List.of(), lines(), "눌린 것이 없던 장치");
    }

    @Test void 모두_떼면_모은_이동은_버리고_버튼만_뗀다() {
        mouse.button(0, ShellMouse.BTN_LEFT, 1);
        mouse.report(1);
        moved(9, 9, 2);
        mouse.rel(ShellMouse.REL_X, 4);   // 읽다 만 보고
        lines();
        mouse.releaseAll(80);
        assertEquals(List.of("move 0,0 b0 n0 t80~80"), lines());
        assertFalse(mouse.anyDown());
        mouse.report(90);
        mouse.flush();
        assertEquals(List.of(), lines());
        mouse.releaseAll(95);
        assertEquals(List.of(), lines(), "눌린 것이 없으면 아무것도");
    }

    @Test void 키보드의_묶음_끝은_마우스의_시각을_건드리지_않는다() {
        moved(1, 0, 100);
        mouse.report(900);   // 다른 장치(키보드)의 보고 끝
        mouse.flush();
        assertEquals(List.of("move 1,0 b0 n1 t100~100"), lines());
    }

    @Test void 받는_쪽이_받지_않은_것을_센다() {
        taken = false;
        moved(1, 1, 1);
        mouse.flush();
        mouse.rel(ShellMouse.REL_WHEEL, 1);
        mouse.report(2);
        assertEquals(2, tally.mouseDropped);
        assertEquals(1, tally.moves);
        assertEquals(1, tally.wheels);
    }
}
