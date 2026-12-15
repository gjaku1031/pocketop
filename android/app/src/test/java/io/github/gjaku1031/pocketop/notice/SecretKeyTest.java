package io.github.gjaku1031.pocketop.notice;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import android.view.KeyEvent;

import io.github.gjaku1031.pocketop.notice.ModalRule.SecretFocus;
import io.github.gjaku1031.pocketop.notice.ModalRule.SecretKey;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** 비밀값 창에 온 물리 키보드의 키 (pocketop #155) */
class SecretKeyTest {
    private static final long UP_AT = 10_000, GUARD = ModalRule.GUARD_MS;
    private static final int A = KeyEvent.KEYCODE_A, ENTER = KeyEvent.KEYCODE_ENTER, DOWN = KeyEvent.ACTION_DOWN, UP = KeyEvent.ACTION_UP;

    private final ModalRule rule = new ModalRule();
    private final Notices notices = new Notices(() -> UP_AT, new PastNotices.Store() {
        @Override public String load() { return null; }
        @Override public void save(String text) { }
    });

    @BeforeEach void 창이_뜬다() {
        notices.post(PocketopRequest.secret("키 암호", "", "비밀값"), a -> { });
        rule.update(notices.waiting(), UP_AT);
    }

    private SecretKey key(int code, int action, SecretFocus focus, long downAt) {
        return rule.secretKey(code, action, false, code == KeyEvent.KEYCODE_BACK, code == A, focus, downAt, downAt);
    }

    @Test void 글은_포커스가_어디_있든_입력칸으로_간다() {
        long t = UP_AT + GUARD;
        assertEquals(SecretKey.PASS, key(A, DOWN, SecretFocus.FIELD, t));
        assertEquals(SecretKey.TO_FIELD, key(A, DOWN, SecretFocus.NONE, t));
        assertEquals(SecretKey.TO_FIELD, key(A, DOWN, SecretFocus.BUTTON, t));
    }

    @Test void Enter_는_뗄_때_입력이고_창이나_칸에_그대로_가지_않는다() {
        long t = UP_AT + GUARD;
        for (int code : new int[]{ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER})
            for (SecretFocus f : new SecretFocus[]{SecretFocus.FIELD, SecretFocus.NONE}) {
                assertEquals(SecretKey.DROP, key(code, DOWN, f, t), "누를 때 닫히면 뗌이 뒤의 창으로 간다");
                assertEquals(SecretKey.ENTER, key(code, UP, f, t));
            }
        assertEquals(SecretKey.DROP, rule.secretKey(ENTER, UP, true, false, false, SecretFocus.FIELD, t, t), "거둔 누름은 답이 아니다");
    }

    @Test void 고른_버튼_위의_Enter_는_그_버튼의_것이다() {
        assertEquals(SecretKey.PASS, key(ENTER, DOWN, SecretFocus.BUTTON, UP_AT + GUARD));
        assertEquals(SecretKey.PASS, key(ENTER, UP, SecretFocus.BUTTON, UP_AT + GUARD));
        assertEquals(SecretKey.PASS, key(KeyEvent.KEYCODE_SPACE, DOWN, SecretFocus.BUTTON, UP_AT + GUARD));
    }

    @Test void 치던_중에_창이_뜨면_손을_멈출_때까지의_글과_Enter_를_모두_버린다() {
        long t = UP_AT - 100;
        assertEquals(SecretKey.DROP, key(A, UP, SecretFocus.FIELD, t), "창이 뜨기 전에 누른 키");
        for (t = UP_AT + 50; t < UP_AT + 3_000; t += 200) assertEquals(SecretKey.DROP, key(A, DOWN, SecretFocus.FIELD, t), "쉬지 않고 이어 친 글");
        assertEquals(SecretKey.DROP, key(ENTER, DOWN, SecretFocus.FIELD, t));
        assertEquals(SecretKey.DROP, key(ENTER, UP, SecretFocus.FIELD, t), "그 줄의 Enter 로 확장에 글이 가지 않는다");
        t += GUARD;
        assertEquals(SecretKey.PASS, key(A, DOWN, SecretFocus.FIELD, t), "손을 멈춘 뒤에 친 것은 비밀값이다");
        assertEquals(SecretKey.DROP, key(ENTER, UP, SecretFocus.FIELD, t + 10), "글을 버린 창은 키보드의 Enter 를 받지 않는다");
    }

    @Test void 글을_버린_창은_입력_단추로만_보내고_새_창은_다시_받는다() {
        key(A, DOWN, SecretFocus.FIELD, UP_AT + 100);
        assertTrue(rule.discarded());
        long t = UP_AT + 5_000;
        assertEquals(SecretKey.PASS, key(A, DOWN, SecretFocus.FIELD, t), "멈췄다가 다시 친 글은 칸에 들어간다");
        assertEquals(SecretKey.PASS, key(KeyEvent.KEYCODE_SPACE, DOWN, SecretFocus.FIELD, t));
        for (SecretFocus f : SecretFocus.values()) assertEquals(SecretKey.DROP, key(ENTER, UP, f, t), "Tab 으로 고른 단추 위라도 " + f);
        assertEquals(SecretKey.DROP, key(KeyEvent.KEYCODE_SPACE, DOWN, SecretFocus.BUTTON, t), "셸에 치던 줄의 Tab 과 띄어쓰기");

        notices.deny(notices.waiting().get(0).id());
        notices.post(PocketopRequest.secret("다음", "", "비밀값"), a -> { });
        rule.update(notices.waiting(), t);
        assertFalse(rule.discarded());
        assertEquals(SecretKey.ENTER, key(ENTER, UP, SecretFocus.FIELD, t + GUARD));
    }

    @Test void 창이_뜨기_전에_누른_키의_뗌은_버린_글이_아니다() {
        key(ENTER, UP, SecretFocus.FIELD, UP_AT - 50);
        assertFalse(rule.discarded(), "명령을 친 Enter 를 떼는 사이에 창이 떴다");
    }

    @Test void 뒤로_키는_안드로이드에_그대로_가고_기다림을_늘리지_않는다() {
        assertEquals(SecretKey.DROP, key(KeyEvent.KEYCODE_BACK, DOWN, SecretFocus.FIELD, UP_AT + GUARD - 1));
        assertEquals(SecretKey.PASS, key(KeyEvent.KEYCODE_BACK, DOWN, SecretFocus.FIELD, UP_AT + GUARD));
    }
}
