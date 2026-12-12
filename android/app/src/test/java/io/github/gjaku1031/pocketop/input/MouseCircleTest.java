package io.github.gjaku1031.pocketop.input;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 원 궤적 (#187): 박자마다의 이동, 합이 0 으로 돌아옴, 범위 */
class MouseCircleTest {
    static final long FRAME = 16_666_667L;   // 60Hz 박자

    @Test
    void 끝나는_박자에_시작_자리로_돌아온다() {
        MouseCircle c = MouseCircle.of(2, 300, 1);
        double sx = 0, sy = 0, maxR = 0;
        int n = 0;
        float[] d;
        for (long t = 5_000_000_000L; (d = c.step(t)) != null; t += FRAME) {
            sx += d[0]; sy += d[1]; n++;
            // 중심은 시작 자리의 왼쪽 반지름만큼
            maxR = Math.max(maxR, Math.abs(Math.hypot(sx + 300, sy) - 300));
        }
        assertTrue(c.done());
        assertEquals(0, sx, 1e-3, "x 이동의 합");
        assertEquals(0, sy, 1e-3, "y 이동의 합");
        assertTrue(maxR < 1e-3, "늘 원 위: " + maxR);
        assertEquals(121, n, "2초 = 60Hz 120박자 + 시간이 다 된 박자");
        assertEquals(n, c.steps());
        assertNull(c.step(Long.MAX_VALUE), "끝난 뒤는 없다");
    }

    @Test
    void 박자당_이동량은_원둘레_나누기_박자수() {
        MouseCircle c = MouseCircle.of(30, 300, 1);
        float[] first = c.step(0);
        assertEquals(0, first[0], 0); assertEquals(0, first[1], 0);
        float[] d = c.step(FRAME);
        // 1초에 한 바퀴(2π·300 ≈ 1885px)를 60박자로: 박자당 ≈ 31.4px (현의 길이)
        double chord = 2 * 300 * Math.sin(Math.PI / 60);
        assertEquals(chord, Math.hypot(d[0], d[1]), 1e-3);
        assertFalse(c.done());
    }

    @Test
    void 늦은_박자는_시간만큼_크게_움직인다() {
        MouseCircle c = MouseCircle.of(30, 300, 1);
        c.step(0);
        float[] d = c.step(2 * FRAME);   // 한 박자를 건너뜀
        assertEquals(2 * 300 * Math.sin(2 * Math.PI / 60), Math.hypot(d[0], d[1]), 1e-3);
    }

    @Test
    void 범위를_넘으면_거부() {
        assertThrows(IllegalArgumentException.class, () -> MouseCircle.of(0, 300, 1));
        assertThrows(IllegalArgumentException.class, () -> MouseCircle.of(601, 300, 1));
        assertThrows(IllegalArgumentException.class, () -> MouseCircle.of(30, -1, 1));
        assertThrows(IllegalArgumentException.class, () -> MouseCircle.of(30, 300, Double.NaN));
        assertEquals("30초, 반지름 300px, 초당 1바퀴", MouseCircle.of(30, 300, 1).describe());
        assertEquals("1.5초, 반지름 120px, 초당 0.5바퀴", MouseCircle.of(1.5, 120, 0.5).describe());
    }
}
