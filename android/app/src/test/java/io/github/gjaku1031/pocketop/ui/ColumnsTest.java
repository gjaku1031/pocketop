package io.github.gjaku1031.pocketop.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.gjaku1031.pocketop.ui.Columns.Slot;

import org.junit.jupiter.api.Test;

import java.util.List;

/** 칸 판의 칸 수와 자리: 가로 폰에서는 둘 이상, 좁으면 한 칸으로 접힌다 */
class ColumnsTest {
    @Test
    void 칸이_가장_작은_너비보다_좁아지지_않는_만큼() {
        assertEquals(2, Columns.count(570, 260, 16, 2), "가로 폰의 왼쪽 칸이면 두 쪽");
        assertEquals(1, Columns.count(380, 260, 16, 2), "세로·작은 창이면 한 쪽");
        assertEquals(2, Columns.count(280, 130, 6, 3), "쪽 하나에 화질 두 칸");
        assertEquals(3, Columns.count(440, 130, 6, 3), "넓으면 셋");
        assertEquals(3, Columns.count(2000, 130, 6, 3), "많아야 max");
        assertEquals(1, Columns.count(50, 130, 6, 3), "아무리 좁아도 한 칸");
        assertEquals(2, Columns.count(10, 0, 6, 2), "가장 작은 너비가 없으면 늘 max");
    }

    @Test
    void 차례대로_왼쪽부터_채우고_줄이_차면_다음_줄() {
        assertEquals(List.of(new Slot(0, 0, 1), new Slot(0, 1, 1), new Slot(1, 0, 1)), Columns.place(List.of(false, false, false), 2));
    }

    @Test
    void 통째로_쓰는_뷰는_새_줄에_홀로() {
        assertEquals(List.of(new Slot(0, 0, 2), new Slot(1, 0, 1), new Slot(1, 1, 1), new Slot(2, 0, 1)),
                Columns.place(List.of(true, false, false, false), 2));
        // 줄 중간에 오면 남은 칸을 비우고 다음 줄로
        assertEquals(List.of(new Slot(0, 0, 1), new Slot(1, 0, 3), new Slot(2, 0, 1)), Columns.place(List.of(false, true, false), 3));
    }

    @Test
    void 한_칸이면_위에서_아래로() {
        assertEquals(List.of(new Slot(0, 0, 1), new Slot(1, 0, 1), new Slot(2, 0, 1)), Columns.place(List.of(false, true, false), 1));
    }
}
