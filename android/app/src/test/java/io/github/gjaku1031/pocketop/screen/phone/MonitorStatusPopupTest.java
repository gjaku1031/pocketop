package io.github.gjaku1031.pocketop.screen.phone;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import io.github.gjaku1031.pocketop.screen.phone.MonitorStatusPopup.Act;

import org.junit.jupiter.api.Test;

/** 모니터 상태 창 (#464 결정 9): 언제 띄우고 닫는지 */
class MonitorStatusPopupTest {
    private final MonitorStatusPopup p = new MonitorStatusPopup();

    @Test void 새_상태_글이면_띄우고_풀리면_닫는다() {
        assertEquals(Act.NONE, p.changed(null), "문제가 없으면 아무 일 없다");
        assertEquals(Act.SHOW, p.changed("외부 모니터 없음"));
        assertEquals("외부 모니터 없음", p.shown());
        assertEquals(Act.SHOW, p.changed("모니터 깨어나는 중"), "떠 있으면 글만 바꾼다");
        assertEquals(Act.CLOSE, p.changed(null), "모니터에 띄우면 닫는다");
        assertNull(p.shown());
    }

    @Test void 닫은_글은_다시_띄우지_않고_풀린_뒤에는_다시() {
        p.changed("외부 모니터 없음");
        p.dismissed();
        assertEquals(Act.NONE, p.changed("외부 모니터 없음"), "사람이 닫은 같은 글");
        assertEquals(Act.NONE, p.changed(null), "닫혀 있으면 닫을 것도 없다");
        assertEquals(Act.SHOW, p.changed("외부 모니터 없음"), "풀린 뒤 다시 생긴 문제는 다시 알린다");
    }
}
