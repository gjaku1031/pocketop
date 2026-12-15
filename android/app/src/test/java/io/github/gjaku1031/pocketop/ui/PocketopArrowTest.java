package io.github.gjaku1031.pocketop.ui;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Pocketop 화살표를 담는 레이어의 크기와 가리키는 자리 (#233): 커서 레이어가 이 상자로 버퍼를 만들고 자리를 맞춘다 */
class PocketopArrowTest {
    @Test
    void 화살표는_끝이_가리키는_자리다() {
        // 12.2 x 19.3 을 올림 + 사방 테두리·그림자 8. #162 의 커서 레이어와 같은 크기 (29x36)
        assertArrayEquals(new int[]{29, 36, 8, 8}, PocketopArrow.box(1f));
        assertArrayEquals(new int[]{35, 45, 8, 8}, PocketopArrow.box(1.5f));
    }

    @Test
    void 그림은_상자_안에_든다() {
        for (float scale : new float[]{0.75f, 1f, 2f, 3f}) {
            float[] e = PocketopArrow.extent(scale);
            int[] b = PocketopArrow.box(scale);
            assertTrue(b[2] - e[0] >= PocketopArrow.MARGIN && b[3] - e[1] >= PocketopArrow.MARGIN, scale + " 왼쪽·위");
            assertTrue(b[0] - b[2] - e[2] >= PocketopArrow.MARGIN && b[1] - b[3] - e[3] >= PocketopArrow.MARGIN, scale + " 오른쪽·아래");
        }
    }
}
