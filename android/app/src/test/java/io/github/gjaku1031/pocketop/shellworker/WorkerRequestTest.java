package io.github.gjaku1031.pocketop.shellworker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/** 일꾼 상주가 받는 부탁의 꼴: 정해 둔 일과 수 하나만 */
class WorkerRequestTest {
    @Test void 정해_둔_일만_받는다() {
        for (WorkerVerb v : WorkerVerb.values()) {
            WorkerRequest r = v == WorkerVerb.FORCE ? WorkerRequest.force(42) : WorkerRequest.of(v);
            assertEquals(r, WorkerRequest.parse(r.line()), v.toString());
        }
        assertNull(WorkerRequest.parse("shell"));
        assertNull(WorkerRequest.parse("TRIM"), "대문자도 모른다");
        assertNull(WorkerRequest.parse(""));
        assertNull(WorkerRequest.parse(null));
    }

    @Test void 셸에_넘길_글은_받지_않는다() {
        assertNull(WorkerRequest.parse("force 1; reboot"));
        assertNull(WorkerRequest.parse("force 1 2"));
        assertNull(WorkerRequest.parse("force -1"));
        assertNull(WorkerRequest.parse("force 0x10"));
        assertNull(WorkerRequest.parse("force "));
        assertNull(WorkerRequest.parse("force"));
        assertNull(WorkerRequest.parse("force 99999999999999999999"), "20자리");
        assertNull(WorkerRequest.parse("force 9999999999999999999"), "19자리지만 long 을 넘는다");
        assertNull(WorkerRequest.parse("trim now"));
        assertNull(WorkerRequest.parse("trim "));
        assertNull(WorkerRequest.parse("usage\t"));
    }

    @Test void 앱_끄기는_패키지_이름의_꼴만_받는다() {
        WorkerRequest r = WorkerRequest.named(WorkerVerb.APPS_STOP, java.util.List.of("com.example.a", "com.example.b_2"));
        assertEquals("apps-stop com.example.a,com.example.b_2", r.line());
        assertEquals(r, WorkerRequest.parse(r.line()));
        for (String bad : new String[] {"apps-stop a;reboot", "apps-stop com.example.a,", "apps-stop -3", "apps-stop com.example.a com.example.b", "apps-stop ../x", "apps-state com.example.a", "trim com.example.a"})
            assertNull(WorkerRequest.parse(bad), bad);
        assertThrows(IllegalArgumentException.class, () -> WorkerRequest.named(WorkerVerb.TRIM, java.util.List.of()));
        assertThrows(IllegalArgumentException.class, () -> WorkerRequest.named(WorkerVerb.APPS_STOP, java.util.Collections.nCopies(WorkerRequest.MAX_NAMES + 1, "a.b")));
    }

    @Test void SF_의_긴_화면_id_를_그대로_넘긴다() {
        assertEquals(4619827259835644672L, WorkerRequest.parse("force 4619827259835644672").id());
    }

    @Test void id_가_없는_force_는_만들지_못한다() {
        assertThrows(IllegalArgumentException.class, () -> WorkerRequest.of(WorkerVerb.FORCE));
        assertThrows(IllegalArgumentException.class, () -> WorkerRequest.force(-1));
    }
}
