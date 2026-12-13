package io.github.gjaku1031.pocketop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

import io.github.gjaku1031.pocketop.extension.Extensions.Stage;
import io.github.gjaku1031.pocketop.extension.Market.Act;
import io.github.gjaku1031.pocketop.extension.Market.Mark;
import io.github.gjaku1031.pocketop.extension.MarketDesk;

import org.junit.jupiter.api.Test;

/** 마켓 페이지의 한 줄 글 */
class MarketWordsTest {
    @Test void 하는_일은_확장_이름과_단계로_보인다() {
        assertEquals("ssh · 살펴보는 중", MarketWords.job(new MarketDesk.Job(Act.INSTALL, "ssh", 1, 1, null)));
        assertEquals("ssh · 확인창의 답을 기다리는 중", MarketWords.job(new MarketDesk.Job(Act.INSTALL, "ssh", 1, 1, Stage.ASKING)));
        assertEquals("ssh · 설치하는 중", MarketWords.job(new MarketDesk.Job(Act.AGAIN, "ssh", 1, 1, Stage.WORKING)));
        assertEquals("ssh · 제거하는 중", MarketWords.job(new MarketDesk.Job(Act.REMOVE, "ssh", 1, 1, Stage.WORKING)));
        assertEquals("ssh (2/3) · 업데이트하는 중", MarketWords.job(new MarketDesk.Job(Act.UPDATE, "ssh", 2, 3, Stage.WORKING)));
    }

    @Test void 목록의_상태는_판_번호_없이_짧다() {
        assertNull(MarketWords.mark(Mark.NONE));
        assertEquals("설치됨", MarketWords.mark(Mark.INSTALLED));
        assertEquals("업데이트 있음", MarketWords.mark(Mark.UPDATE));
        assertEquals("고장", MarketWords.mark(Mark.BROKEN));
    }

    @Test void 홈_타일은_내려간_확장을_업데이트보다_먼저_알린다() {
        assertEquals("내려간 확장 1", MarketWords.tileSub(1, 3));
        assertEquals("업데이트 3", MarketWords.tileSub(0, 3));
        assertNull(MarketWords.tileSub(0, 0));
    }

    @Test void 아직_목록을_보지_않았으면_홈_타일은_조용하다() {
        assertNull(MarketWords.tileSub(MarketDesk.State.NONE));
        assertFalse(MarketWords.alert(MarketDesk.State.NONE));
    }
}
