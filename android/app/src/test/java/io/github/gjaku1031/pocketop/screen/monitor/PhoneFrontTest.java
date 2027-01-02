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
    /** 앞에 온 지 한참 됐다 (ms) */
    private static final long LONG = 60_000;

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

    /** S26 의 차례 (2027-01-02 23:30:24): 쓸어 올리면 포커스부터 잃고, 맨 앞자리는 움직임이 끝나야 잃는다. 어느 때 보아도 부르지 않는다 */
    @Test void 홈으로_쓸어_올리는_동안에는_부르지_않는다() {
        List<Boolean> strayed = new ArrayList<>();
        front.resumed("폰");
        front.top("폰", true);
        front.focus("폰", true);
        front.watch(on -> { strayed.add(front.strayed(false, false)); strayed.add(front.strayed(false, true)); });
        front.focus("폰", false);   // 최근 앱의 움직임이 포커스를 가져감. 아직 맨 앞이다
        assertTrue(front.top());
        front.top("폰", false);     // 움직임이 끝남. 아직 내려가지 않았다
        assertTrue(front.lost());
        front.paused("폰");
        assertFalse(front.strayed(false, true));
        assertEquals(List.of(false, false, false, false), strayed);
    }

    /** 에뮬레이터의 차례 (안드로이드 17): 폰의 홈이 깨면서 모니터의 홈도 깨워, 나가는 중인데 키가 모니터로 간다 */
    @Test void 나가는_중이면_키가_모니터로_가도_부르지_않는다() {
        front.resumed("폰");
        front.top("폰", true);
        front.focus("폰", true);
        front.leaving(LONG);
        front.focus("폰", false);
        assertFalse(front.strayed(true, false));
        assertFalse(front.strayed(true, true), "모니터를 누르자마자 나갔다");
        front.top("폰", false);
        assertFalse(front.lost(), "모니터 화면을 띄우려고 부르지도 않는다");
        assertFalse(front.strayed(true, true));
    }

    @Test void 나가다_말고_머물거나_돌아오면_다시_부른다() {
        front.resumed("폰");
        front.top("폰", true);
        front.leaving(LONG);
        front.stayed();
        assertTrue(front.strayed(true, false));
        front.leaving(LONG);
        front.paused("폰");
        front.resumed("폰");
        front.top("폰", true);
        assertTrue(front.strayed(true, false));
    }

    @Test void 앞에_없을_때_누른_홈은_남지_않는다() {
        assertFalse(front.leaving(LONG));
        front.resumed("폰");
        front.top("폰", true);
        assertTrue(front.strayed(true, false));
    }

    /** 최근 앱에서 우리를 고르면 홈 앱이 같은 방송을 하고, 그것이 우리 화면이 앞에 온 뒤에 오기도 한다 */
    @Test void 막_앞에_왔을_때_온_말은_나가는_것이_아니다() {
        front.resumed("폰");
        front.top("폰", true);
        assertFalse(front.leaving(60));
        assertTrue(front.strayed(true, false));
        assertTrue(front.leaving(PhoneFront.OPENING_MS));
        assertFalse(front.strayed(true, false));
    }

    @Test void 홈으로_나간_뒤에는_키가_모니터로_가도_부르지_않는다() {
        front.resumed("폰");
        front.top("폰", true);
        front.focus("폰", false);
        front.top("폰", false);
        front.paused("폰");
        assertFalse(front.strayed(true, true));
    }

    @Test void 맨_앞인데_키가_모니터로_가면_부른다() {
        front.resumed("권한");
        front.top("권한", true);
        front.paused("권한");       // 권한 화면을 닫으면 DeX 의 홈이 깨어나 키를 가져간다 (F-200)
        front.resumed("폰");
        front.top("폰", true);
        front.focus("폰", false);
        assertTrue(front.strayed(true, false));
    }

    @Test void 맨_앞자리까지_잃었으면_모니터를_막_꽂거나_눌렀을_때만_부른다() {
        front.resumed("폰");
        front.top("폰", true);
        front.top("폰", false);
        assertTrue(front.strayed(true, true));
        assertFalse(front.strayed(true, false), "사람이 DeX 를 쓰는 중이다");
    }
}
