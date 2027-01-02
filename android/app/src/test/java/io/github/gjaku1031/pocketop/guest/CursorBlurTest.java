package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import io.github.gjaku1031.pocketop.guest.CursorBlur.Cost;
import io.github.gjaku1031.pocketop.guest.CursorBlur.Now;
import io.github.gjaku1031.pocketop.guest.CursorBlur.Side;
import io.github.gjaku1031.pocketop.guest.CursorBlur.State;

import org.junit.jupiter.api.Test;

/** 게스트의 {@code pocketop-cursor-blur} 가 내는 한 줄 읽기. 그 줄을 내는 쪽은 {@code vm/kwin/test.sh screen} 이 본다 */
class CursorBlurTest {
    @Test void 첫_낱말이_상태이고_갱신된_것은_판을_단다() {
        assertEquals(new Now(State.ON, ""), CursorBlur.parse("on"));
        assertEquals(new Now(State.OUTDATED, "4:6.6.8-0ubuntu0.1"), CursorBlur.parse("outdated 4:6.6.8-0ubuntu0.1"));
        assertEquals(new Now(State.STOPPED, ""), CursorBlur.parse("stopped"));
        assertEquals(new Now(State.UNKNOWN, ""), CursorBlur.parse("bash: No such file"));
        assertEquals(new Now(State.UNKNOWN, ""), CursorBlur.parse(null));
    }

    @Test void 잰_줄을_읽는다() {
        assertEquals(new Cost(true, new Side(183, 240, 312, 1826, 3005, 182, 1), new Side(217, 163, 251, 44, 99, 217, 11)),
                CursorBlur.cost("measured gpu=1 on_frames=183 on_cpu50=240 on_cpu95=312 on_gpu50=1826 on_gpu95=3005 on_shown=182 on_late=1 off_frames=217 off_cpu50=163 off_cpu95=251 off_gpu50=44 off_gpu95=99 off_shown=217 off_late=11"));
        assertNull(CursorBlur.cost("refused"));
        assertNull(CursorBlur.cost(null));
    }
}
