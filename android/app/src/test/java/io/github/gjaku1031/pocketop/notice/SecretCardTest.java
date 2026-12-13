package io.github.gjaku1031.pocketop.notice;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.notice.SecretCard.Heights;

import org.junit.jupiter.api.Test;

/** 비밀값 창의 자리 나누기 (pocketop #155): 화면 키보드가 떠도 입력칸과 버튼이 보인다. 값은 dp */
class SecretCardTest {
    private static final int ROW = 61, FOOT = 34, LEAST = 56;

    @Test void 자리가_넉넉하면_모두_제_높이다() {
        assertEquals(new Heights(200, ROW, FOOT), SecretCard.fit(400, 200, ROW, FOOT, LEAST));
        assertEquals(new Heights(200, ROW, 0), SecretCard.fit(400, 200, ROW, 0, LEAST), "덧줄이 없는 창");
    }

    @Test void 가로로_쥔_폰에_키보드가_뜨면_글만_줄고_줄은_그대로다() {
        // 노트20: 창 438px = 156dp, 카드의 여백을 빼면 122dp. 확장의 창은 본문이 여러 줄이고 덧줄이 있다
        assertEquals(new Heights(61, ROW, 0), SecretCard.fit(122, 190, ROW, FOOT, LEAST), "덧줄은 키보드를 내리면 보인다");
    }

    @Test void 글이_아무리_길어도_줄의_높이는_그대로고_넘치지_않는다() {
        for (int room = ROW; room <= 700; room++)
            for (int text : new int[]{0, 30, 61, 190, 5_000}) {
                Heights h = SecretCard.fit(room, text, ROW, FOOT, LEAST);
                assertEquals(ROW, h.row(), "줄이 눌리면 칸이 포커스를 잃어 비밀값을 칠 수 없다: " + room + "/" + text);
                assertTrue(h.text() + h.row() + h.foot() <= room, room + "/" + text);
                assertTrue(h.foot() == 0 || h.foot() == FOOT, "덧줄은 반만 보이지 않는다");
            }
    }

    @Test void 글이_짧으면_덧줄을_감추지_않는다() {
        assertEquals(new Heights(27, ROW, FOOT), SecretCard.fit(122, 27, ROW, FOOT, LEAST));
    }

    @Test void 줄보다_낮아도_줄이_먼저다() {
        assertEquals(new Heights(0, 40, 0), SecretCard.fit(40, 190, ROW, FOOT, LEAST));
        assertEquals(new Heights(0, 0, 0), SecretCard.fit(-5, 190, ROW, FOOT, LEAST));
    }
}
