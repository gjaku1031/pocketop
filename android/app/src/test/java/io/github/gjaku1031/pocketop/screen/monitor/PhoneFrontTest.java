package io.github.gjaku1031.pocketop.screen.monitor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;

/** 우리 화면 가운데 앞에 있는 것 */
class PhoneFrontTest {
    private final PhoneFront<String> front = new PhoneFront<>();
    private final List<Boolean> heard = new ArrayList<>();

    @Test void DeX_가_가져가면_보이는_채로_잃는다() {
        front.watch(heard::add);
        front.resumed("폰");
        front.top("폰", true);
        assertFalse(front.lost());
        front.top("폰", false);
        assertTrue(front.lost());
        assertEquals(List.of(true, false), heard);
    }

    @Test void 위에_뜬_우리_화면도_우리_것이다() {
        front.resumed("폰");
        front.top("폰", true);
        front.top("폰", false);
        front.paused("폰");
        assertFalse(front.lost());
        front.resumed("권한");
        assertTrue(front.lost());
        front.watch(heard::add);
        front.top("권한", true);
        assertEquals("권한", front.resumed());
        assertTrue(front.top());
        assertEquals(List.of(true), heard);
    }

    @Test void 늦게_온_앞_화면의_말은_새_화면을_건드리지_않는다() {
        front.watch(heard::add);
        front.resumed("권한");
        front.top("권한", true);
        front.top("폰", false);
        front.paused("폰");
        assertTrue(front.top());
        assertEquals("권한", front.resumed());
        assertEquals(List.of(true), heard);
    }

    @Test void 다른_앱을_쓰는_중이면_잃은_것이_아니다() {
        front.resumed("폰");
        front.top("폰", true);
        front.paused("폰");
        assertNull(front.resumed());
        assertFalse(front.lost());
        assertFalse(front.top());
    }

    @Test void 새로_듣는_것이_있으면_옛것이_그만둬도_남는다() {
        Consumer<Boolean> old = on -> { throw new AssertionError(); };
        Consumer<Boolean> now = heard::add;
        front.watch(old);
        front.watch(now);
        front.unwatch(old);
        front.top("폰", true);
        front.unwatch(now);
        front.top("폰", false);
        assertEquals(List.of(true), heard);
    }

    @Test void 맨_앞인_채로_창_포커스를_잃어도_듣는다() {
        front.resumed("권한");
        front.top("권한", true);
        front.watch(heard::add);
        front.focus("권한", false);
        assertTrue(front.top());
        assertEquals(List.of(false), heard);
    }

    @Test void 가려진_화면의_창이_포커스를_잃은_것은_듣지_않는다() {
        front.resumed("권한");
        front.watch(heard::add);
        front.focus("폰", false);
        assertEquals(List.of(), heard);
    }

    @Test void 맨_앞에서_창_포커스를_얻은_것도_듣는다() {
        front.resumed("권한");
        front.watch(heard::add);
        front.focus("권한", true);   // 아직 맨 앞이 아니다
        assertEquals(List.of(), heard);
        front.top("권한", true);
        front.focus("권한", true);
        assertEquals(List.of(true, true), heard);
    }
}
