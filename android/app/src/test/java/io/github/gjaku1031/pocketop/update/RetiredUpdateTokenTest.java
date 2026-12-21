package io.github.gjaku1031.pocketop.update;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** 올라온 폰에서 앞 판의 업데이트 토큰을 지운다 (결정 132) */
class RetiredUpdateTokenTest {
    /** 저장소와 Keystore 의 가짜 */
    static final class FakePlace implements RetiredUpdateToken.Place {
        final Map<String, Object> stored = new HashMap<>();
        final Set<String> keys = new HashSet<>();
        boolean keystoreBroken;
        int removes;

        @Override public Set<String> stored() { return new HashSet<>(stored.keySet()); }
        @Override public void remove(Set<String> k) { removes++; stored.keySet().removeAll(k); }
        @Override public boolean hasKey(String alias) throws Exception {
            if (keystoreBroken) throw new java.security.KeyStoreException("가짜");
            return keys.contains(alias);
        }
        @Override public void deleteKey(String alias) { keys.remove(alias); }
    }

    /** 0.5.x 가 토큰을 저장해 둔 폰 */
    private static FakePlace savedBy05() {
        FakePlace p = new FakePlace();
        p.stored.put("token.data", "암호문");
        p.stored.put("token.iv", "iv");
        p.stored.put("token.expiry", 1L);
        p.stored.put("token.unneeded", true);
        p.keys.add("pocketop-update-token");
        return p;
    }

    @Test void 저장된_토큰과_Keystore_열쇠를_지운다() {
        FakePlace p = savedBy05();

        RetiredUpdateToken.Swept s = RetiredUpdateToken.sweep(p);

        assertTrue(p.stored.isEmpty());
        assertTrue(p.keys.isEmpty());
        assertEquals(new RetiredUpdateToken.Swept(true, true), s);
    }

    @Test void 남은_것이_없으면_아무것도_하지_않는다() {
        FakePlace p = new FakePlace();

        RetiredUpdateToken.Swept s = RetiredUpdateToken.sweep(p);

        assertFalse(s.any(), "지웠다는 로그를 남기지 않는다");
        assertEquals(0, p.removes, "저장소에 쓰지 않는다");
    }

    @Test void 그_저장소의_다른_열쇠는_건드리지_않는다() {
        FakePlace p = savedBy05();
        p.stored.put("other", "x");

        RetiredUpdateToken.sweep(p);

        assertEquals(Set.of("other"), p.stored.keySet());
    }

    @Test void Keystore_를_못_열어도_값은_지우고_열쇠는_다음에_다시_본다() {
        FakePlace p = savedBy05();
        p.keystoreBroken = true;

        RetiredUpdateToken.Swept s = RetiredUpdateToken.sweep(p);

        assertTrue(p.stored.isEmpty());
        assertEquals(new RetiredUpdateToken.Swept(true, false), s);
        p.keystoreBroken = false;
        assertEquals(new RetiredUpdateToken.Swept(false, true), RetiredUpdateToken.sweep(p));
        assertTrue(p.keys.isEmpty());
    }

    @Test void 열쇠만_남았어도_지운다() {
        FakePlace p = new FakePlace();
        p.keys.add("pocketop-update-token");

        assertEquals(new RetiredUpdateToken.Swept(false, true), RetiredUpdateToken.sweep(p));
    }

    @Test void 이름을_바꾸기_전의_Keystore_열쇠도_지운다() {
        FakePlace p = savedBy05();
        p.keys.add("deck-update-token");

        assertEquals(new RetiredUpdateToken.Swept(true, true), RetiredUpdateToken.sweep(p));
        assertTrue(p.keys.isEmpty());
    }
}
