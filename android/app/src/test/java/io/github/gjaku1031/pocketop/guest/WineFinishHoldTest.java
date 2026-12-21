package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Windows 프로그램 준비 동안 데스크톱을 붙잡고 푸는 짝: 끝·실패·나중에·시간 한도 가운데 먼저 온 것이 한 번만 푼다 */
class WineFinishHoldTest {
    private final List<String> did = new ArrayList<>();
    private final WineFinishHold hold = new WineFinishHold(() -> did.add("막음"), () -> did.add("풂"));

    @Test void 도는_동안_막고_끝나면_푼다() {
        hold.begin(0);
        assertTrue(hold.held());
        hold.end();
        assertEquals(List.of("막음", "풂"), did);
        assertFalse(hold.held());
    }

    @Test void 나중에나_시간_한도로_먼저_풀면_끝날_때_다시_풀지_않는다() {
        hold.begin(0);
        hold.end();   // '나중에' 또는 시간 한도: 데스크톱이 열린다
        hold.end();   // 일이 끝나거나 실패함
        assertEquals(List.of("막음", "풂"), did);
    }

    @Test void 시작하지_못했거나_데스크톱이_떠_있어_미룬_때는_막지도_풀지도_않는다() {
        hold.end();
        assertEquals(List.of(), did);
    }

    @Test void 한도가_지나면_풀고_그_뒤의_끝은_다시_풀지_않는다() {
        hold.begin(1_000);
        assertFalse(hold.expire(1_000 + WineFinish.LIMIT_MS - 1));
        assertTrue(hold.held());
        assertTrue(hold.expire(1_000 + WineFinish.LIMIT_MS), "잠든 동안에도 가는 시계로 잰다: 깨어난 뒤 첫 확인에 푼다");
        assertFalse(hold.expire(1_000 + WineFinish.LIMIT_MS * 2));
        hold.end();
        assertEquals(List.of("막음", "풂"), did);
    }

    @Test void 두_번_막아도_한_번() {
        hold.begin(0);
        hold.begin(0);
        hold.end();
        assertEquals(List.of("막음", "풂"), did);
    }
}
