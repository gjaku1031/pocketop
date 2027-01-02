package io.github.gjaku1031.pocketop.vm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class OtherPocketopTest {
    @Test void 막힌_것은_있는_것이고_거절은_없는_것이다() {
        assertTrue(OtherPocketop.there("Permission denied"));
        assertFalse(OtherPocketop.there("Connection refused"));
        assertFalse(OtherPocketop.there(null));
    }

    /** 태그 v0.7.1 의 {@code HookGuest.OPEN}. 이미 깔린 판이 쓰는 이름이라 바꾸면 그 판을 알아보지 못한다 */
    @Test void 기존_방식의_판이_듣는_이름이다() { assertEquals("pocketop-open", OtherPocketop.NAME); }
}
