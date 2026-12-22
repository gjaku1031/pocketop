package io.github.gjaku1031.pocketop.screen.notice;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.screen.notice.SecretCard.Heights;

import org.junit.jupiter.api.Test;

/** 비밀값 창의 자리 나누기: 화면 키보드가 떠도 입력칸과 버튼이 보인다. 값은 dp */
class SecretCardTest {
    private static final int ROW = 61;

    @Test void 자리가_넉넉하면_모두_제_높이다() {
        assertEquals(new Heights(200, ROW), SecretCard.fit(400, 200, ROW));
    }

    @Test void 가로로_쥔_폰에_키보드가_뜨면_글만_줄고_줄은_그대로다() {
        // 노트20: 창 438px = 156dp, 카드의 여백을 빼면 122dp
        assertEquals(new Heights(61, ROW), SecretCard.fit(122, 190, ROW));
    }

    @Test void 글이_아무리_길어도_줄의_높이는_그대로고_넘치지_않는다() {
        for (int room = ROW; room <= 700; room++)
            for (int text : new int[]{0, 30, 61, 190, 5_000}) {
                Heights h = SecretCard.fit(room, text, ROW);
                assertEquals(ROW, h.row(), "줄이 눌리면 칸이 포커스를 잃어 비밀값을 칠 수 없다: " + room + "/" + text);
                assertTrue(h.text() + h.row() <= room, room + "/" + text);
            }
    }

    @Test void 줄보다_낮아도_줄이_먼저다() {
        assertEquals(new Heights(0, 40), SecretCard.fit(40, 190, ROW));
        assertEquals(new Heights(0, 0), SecretCard.fit(-5, 190, ROW));
    }
}
