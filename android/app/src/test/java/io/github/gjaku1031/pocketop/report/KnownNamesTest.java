package io.github.gjaku1031.pocketop.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;

/** 이 폰이 아는 이름 모으기 (#23). 이름은 모두 지어낸 것이다 */
class KnownNamesTest {
    private static Map<String, KnownNames.Source> sources(KnownNames.Source middle) {
        Map<String, KnownNames.Source> s = new LinkedHashMap<>();
        s.put("display", to -> { to.add("FAKE U2799X"); to.add(null); });
        s.put("middle", middle);
        s.put("pc", to -> to.add("fakebox"));
        return s;
    }

    @Test void 자리마다의_이름을_모두_지운다() {
        Redactor r = KnownNames.redactor(sources(to -> to.add("지어낸 이어폰")), 5_000);
        assertTrue(r.complete());
        assertEquals("<가림> <가림> <가림>", r.clean("FAKE U2799X 지어낸 이어폰 fakebox"));
    }

    @Test void 자리_하나가_실패해도_던지지_않고_나머지를_지운다() {
        for (KnownNames.Source bad : List.<KnownNames.Source>of(to -> { throw new SecurityException("지어낸 글"); }, to -> { throw new NoSuchMethodError(); }, to -> { throw new IOException(); })) {
            Redactor r = KnownNames.redactor(sources(bad), 5_000);
            assertFalse(r.complete());
            assertFalse(r.and(List.of("다른 이름")).complete(), "이름을 더해도 다 모은 것이 되지 않는다");
            assertEquals("<가림> <가림>", r.clean("FAKE U2799X fakebox"));
        }
    }

    @Test void 답이_없는_자리를_끝없이_기다리지_않는다() {
        CountDownLatch never = new CountDownLatch(1);
        Redactor r = KnownNames.redactor(sources(to -> never.await()), 100);
        never.countDown();
        assertFalse(r.complete());
        assertEquals("<가림>", r.clean("FAKE U2799X"));
    }
}
