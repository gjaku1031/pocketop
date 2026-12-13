package io.github.gjaku1031.pocketop.notice;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** 비밀값 창이 어떻게 닫히든 키보드가 돌아오고, 저절로 닫힐 때는 치던 나머지를 버린 뒤인지 (pocketop #155) */
class SecretStayTest {
    private static final long QUIET = SecretStay.QUIET_MS, MOST = SecretStay.MOST_MS;

    private long now = 10_000;
    /** 맡긴 때. 없으면 -1 */
    private long wakeAt = -1;
    private final List<Boolean> said = new ArrayList<>();
    private final SecretStay stay = new SecretStay(new SecretStay.Port() {
        @Override public void keep(boolean phone) { said.add(phone); }
        @Override public void wake(long ms) {
            assertTrue(ms > 0 && wakeAt < 0, "맡긴 것은 하나뿐이다");
            wakeAt = now + ms;
        }
        @Override public void sleep() { wakeAt = -1; }
        @Override public void done() { stay().closed(); }
    });

    private SecretStay stay() { return stay; }

    private boolean onPhone() { return said.get(said.size() - 1); }

    /** 그때까지 시간이 흐른다 */
    private void until(long at) {
        while (wakeAt >= 0 && wakeAt <= at) {
            now = wakeAt;
            wakeAt = -1;
            stay.look(now);
        }
        now = at;
    }

    @Test void 사람이_닫으면_바로_돌려준다() {
        stay.opening();
        assertTrue(onPhone());
        stay.closed();
        assertEquals(List.of(true, false), said);
        stay.closed();
        assertEquals(List.of(true, false), said, "두 번 닫아도 한 번만 돌려준다");
        stay.opening();
        assertTrue(onPhone(), "다음 창");
    }

    @Test void 저절로_끝나면_손을_멈춘_뒤에_돌려준다() {
        stay.opening();
        stay.vanished(now);
        long at = now;
        for (int i = 0; i < 10; i++) {
            until(at += 300);
            assertTrue(onPhone() && stay.ending(), "치던 나머지와 Enter 를 이 창이 받는다");
            stay.pressed(at);
        }
        until(at + QUIET - 1);
        assertTrue(onPhone());
        until(at + QUIET);
        assertFalse(onPhone());
        assertFalse(stay.ending());
        assertEquals(List.of(true, false), said);
    }

    @Test void 치지_않고_있었으면_잠깐_뒤에_돌려준다() {
        stay.opening();
        stay.vanished(now);
        until(now + QUIET);
        assertFalse(onPhone());
    }

    @Test void 키가_끝없이_와도_상한에서_돌려준다() {
        stay.opening();
        long end = now + MOST;
        stay.vanished(now);
        for (long at = now; at < end; at += 50) {
            until(at);
            assertTrue(onPhone());
            stay.pressed(at);
        }
        until(end);
        assertFalse(onPhone(), "눌린 채 남은 키가 있어도 먹통이 되지 않는다");
    }

    @Test void 버리는_중에_화면이_내려가면_바로_돌려주고_맡긴_것도_없다() {
        stay.opening();
        stay.vanished(now);
        stay.closed();
        assertFalse(onPhone());
        assertEquals(-1, wakeAt);
        stay.look(now + QUIET);
        stay.pressed(now);
        assertEquals(List.of(true, false), said);
    }

    @Test void 떠_있지_않은_창은_끝날_것이_없다() {
        stay.vanished(now);
        assertFalse(stay.ending());
        assertTrue(said.isEmpty());
    }
}
