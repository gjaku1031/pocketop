package io.github.gjaku1031.pocketop.shellinput;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.shellinput.HoldRule.Where;

import org.junit.jupiter.api.Test;

/** 언제 쥐는지와 키보드·마우스가 어디로 가는지 (ADR-0037, 이슈 #85): 폰 화면이 꺼지거나 잠기면 폰의 것이다 */
class HoldRuleTest {
    private static final int KEYS = InputWire.KEYBOARD, MICE = InputWire.MOUSE, WATCH = InputWire.WATCH_KEYBOARD;
    private final HoldRule rule = new HoldRule();

    @Test void 화면이_꺼지거나_잠기면_놓고_켜져_풀려야_다시_쥔다() {
        rule.wanted(KEYS | MICE);
        assertEquals(KEYS | MICE, rule.kinds());
        assertTrue(rule.phone(false, false), "전원 버튼: 잠기기 전이라도 놓는다");
        assertEquals(0, rule.kinds());
        assertFalse(rule.phone(false, true), "그 뒤에 잠긴 것은 바뀐 것이 아니다");
        assertFalse(rule.phone(true, true), "켜졌지만 잠금 화면이다: 비밀번호를 키보드로 칠 수 있어야 한다");
        assertEquals(0, rule.kinds());
        assertTrue(rule.phone(true, false));
        assertEquals(KEYS | MICE, rule.kinds());
        assertTrue(rule.phone(true, true), "켜진 채 잠겨도 놓는다");
    }

    @Test void 놓은_동안_바뀐_것은_다시_쥘_때_따른다() {
        rule.wanted(KEYS | MICE);
        rule.phone(false, true);
        rule.wanted(WATCH | MICE);
        assertEquals(0, rule.kinds());
        rule.phone(true, false);
        assertEquals(WATCH | MICE, rule.kinds());
    }

    @Test void 허락하지_않은_폰에서는_켜져_있어도_쓰지_않는다() {
        assertTrue(HoldRule.ready(true, true, true, false));
        assertTrue(HoldRule.ready(true, true, false, true), "페어링이 풀려도 띄워 둔 상주에는 붙는다");
        assertFalse(HoldRule.ready(true, true, false, false), "페어링한 적이 없다");
        assertFalse(HoldRule.ready(true, false, true, true), "무선 디버깅을 쓰지 않는다");
        assertFalse(HoldRule.ready(false, true, true, true), "꺼 두었다");
    }

    @Test void 어디로_가는지() {
        assertEquals(Where.NONE, rule.where(true, true), "모니터 화면이 없으면 말할 것이 없다");
        rule.wanted(KEYS | MICE);
        assertEquals(Where.NONE, rule.where(false, false), "길을 꺼 두었다");
        assertEquals(Where.FOREGROUND, rule.where(true, false));
        assertEquals(Where.MONITOR, rule.where(true, true));
        rule.wanted(WATCH | MICE);
        assertEquals(Where.MOUSE_ONLY, rule.where(true, true));
        rule.wanted(KEYS);
        assertEquals(Where.KEYBOARD_ONLY, rule.where(true, true));
        rule.wanted(WATCH);
        assertEquals(Where.PHONE, rule.where(true, true));
        rule.phone(true, true);
        assertEquals(Where.LOCKED, rule.where(true, true));
    }

    @Test void 글을_받는_창이_떠_있는_동안은_놓고_닫히면_바라던_대로_다시_쥔다() {
        rule.wanted(KEYS | MICE);
        Object modal = new Object();
        assertTrue(rule.typing(modal, true));
        assertEquals(0, rule.kinds(), "쥔 채 두면 친 글과 비밀값이 모니터 앱으로 간다");
        assertEquals(Where.TYPING, rule.where(true, true));
        rule.wanted(WATCH | MICE);
        assertEquals(0, rule.kinds(), "창이 떠 있는 동안 모니터 화면이 다시 바라도 쥐지 않는다");
        assertTrue(rule.typing(modal, false));
        assertEquals(WATCH | MICE, rule.kinds());
        assertFalse(rule.typing(modal, false), "두 번 닫아도 그대로다");
    }

    @Test void 가이드의_창이_뜬_뒤_폰_화면이_제_창을_닫아도_놓은_채다() {
        rule.wanted(KEYS | MICE);
        Object pocketop = new Object(), guide = new Object();
        rule.typing(pocketop, true);
        assertFalse(rule.typing(guide, true), "화면이 바뀔 때는 새 화면이 먼저 뜨고 옛 화면이 나중에 내려간다");
        assertFalse(rule.typing(pocketop, false));
        assertEquals(0, rule.kinds());
        assertTrue(rule.typing(guide, false));
        assertEquals(KEYS | MICE, rule.kinds());
    }

    @Test void 글을_받는_창이_닫혀도_폰이_잠겨_있으면_쥐지_않는다() {
        rule.wanted(KEYS);
        rule.typing(this, true);
        rule.phone(true, true);
        rule.typing(this, false);
        assertEquals(0, rule.kinds());
        assertEquals(Where.LOCKED, rule.where(true, true));
    }

    @Test void 토스트는_사용자의_단축키와_끊김에만() {
        assertTrue(HoldRule.toast(Where.MONITOR, Where.MOUSE_ONLY, true));
        assertTrue(HoldRule.toast(Where.MOUSE_ONLY, Where.MONITOR, true));
        assertTrue(HoldRule.toast(Where.MONITOR, Where.FOREGROUND, false), "다른 앱에 치던 글이 들어갈 수 있다");
        assertFalse(HoldRule.toast(Where.NONE, Where.FOREGROUND, false), "모니터를 막 꽂아 아직 연결 중");
        assertFalse(HoldRule.toast(Where.PHONE, Where.FOREGROUND, false), "이미 폰으로 가던 것이다");
        assertFalse(HoldRule.toast(Where.LOCKED, Where.MONITOR, false));
        assertFalse(HoldRule.toast(Where.MONITOR, Where.LOCKED, false));
        assertFalse(HoldRule.toast(Where.MONITOR, Where.TYPING, false), "누르던 창 위에 토스트를 겹치지 않는다");
        assertFalse(HoldRule.toast(Where.MONITOR, Where.NONE, true));
    }
}
