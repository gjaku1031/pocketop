package io.github.gjaku1031.pocketop.terminal;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

/** 화면 크기 → 열·행 (#101: 폰 가로·세로, 키보드가 뜨면 줄어듦) */
class TerminalGridTest {
    @Test
    void 남는_픽셀은_버린다() {
        assertArrayEquals(new int[]{100, 30}, TerminalGrid.of(1805, 1219, 18f, 40));
    }

    @Test
    void 폰_가로와_세로는_열_행이_바뀐다() {
        // S24U 3120x1440, 칸 18x40
        assertArrayEquals(new int[]{173, 36}, TerminalGrid.of(3120, 1440, 18f, 40));
        assertArrayEquals(new int[]{80, 78}, TerminalGrid.of(1440, 3120, 18f, 40));
    }

    @Test
    void 키보드가_가리면_그만큼_행이_준다() {
        int[] full = TerminalGrid.of(1440, 3120, 18f, 40);
        int[] withIme = TerminalGrid.of(1440, 3120 - 1000, 18f, 40);
        assertArrayEquals(new int[]{full[0], 53}, withIme);
    }

    @Test
    void 아주_작아도_2x2() {
        assertArrayEquals(new int[]{2, 2}, TerminalGrid.of(5, 5, 18f, 40));
    }

    @Test
    void 크기가_없으면_null() {
        assertNull(TerminalGrid.of(0, 100, 18f, 40));
        assertNull(TerminalGrid.of(100, 0, 18f, 40));
    }
}
