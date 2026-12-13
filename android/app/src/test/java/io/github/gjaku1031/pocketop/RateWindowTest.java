package io.github.gjaku1031.pocketop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.pacesetter.PacesetterStatus;

import org.junit.jupiter.api.Test;

import java.util.List;

/** 주사율 창은 열려 있는 동안 모니터를 따라간다 (#133) */
class RateWindowTest {
    private static final List<Integer> RATES = List.of(60, 120, 144);
    private final RateWindow window = new RateWindow();

    private static MonitorSummary dell(double hz, int picked) {
        return new MonitorSummary("DELL", 2560, 1440, hz, RATES, picked, 16, PacesetterStatus.APPLIED, null);
    }

    private static MonitorSummary none(int picked) {
        return new MonitorSummary(null, 0, 0, 0, List.of(), picked, 16, PacesetterStatus.NO_MONITOR, "모니터 분리됨 (세션 유지)");
    }

    private static List<Integer> current(RateWindow.View v) { return v.rates().stream().filter(MonitorSummary.Rate::current).map(MonitorSummary.Rate::hz).toList(); }

    private static List<Integer> all(RateWindow.View v) { return v.rates().stream().map(MonitorSummary.Rate::hz).toList(); }

    @Test void 창을_연_채_다시_꽂으면_지금_표시가_새_값으로_옮겨간다() {
        assertEquals(List.of(120), current(window.open(dell(119.998, 144))));
        RateWindow.View unplugged = window.changed(none(144));
        assertEquals(List.of(), current(unplugged), "빠진 동안은 '지금' 이 없다");
        assertEquals(RATES, all(unplugged), "줄은 남는다");
        assertNull(window.changed(dell(0, 144)), "다시 꽂고 재는 중: 아직 모른다");
        assertEquals(List.of(144), current(window.changed(dell(143.998, 144))));
    }

    @Test void 닫았다_다시_열어도_지금_값이다() {
        window.open(dell(119.998, 120));
        window.close();
        assertEquals(List.of(120), current(window.open(dell(119.998, 144))));
        assertEquals(List.of(144), current(window.changed(dell(143.998, 144))));
        window.close();
        assertEquals(List.of(144), current(window.open(dell(143.998, 144))));
    }

    @Test void 닫혀_있거나_바뀐_것이_없으면_다시_그리지_않는다() {
        assertNull(window.changed(dell(120, 120)), "열린 적 없음");
        window.open(dell(119.998, 120));
        assertNull(window.changed(dell(120.002, 120)), "끝자리만 흔들림");
        window.close();
        assertNull(window.changed(dell(144, 120)));
    }

    @Test void 고른_값이_바뀌어도_다시_그린다() {
        window.open(dell(120, 120));
        RateWindow.View v = window.changed(dell(120, 144));
        assertNotNull(v);
        assertEquals(List.of(144), v.rates().stream().filter(MonitorSummary.Rate::picked).map(MonitorSummary.Rate::hz).toList());
    }

    @Test void 목록에_없던_도는_값도_뽑은_동안_줄로_남는다() {
        // Display 가 알리는 모드에 144 가 없는 채 144 로 돈다 (F-39)
        MonitorSummary odd = new MonitorSummary("DELL", 2560, 1440, 144, List.of(60, 120), 144, 16, PacesetterStatus.APPLIED, null);
        window.open(odd);
        RateWindow.View v = window.changed(none(144));
        assertEquals(RATES, all(v));
        assertFalse(v.pickMissing(), "모를 때 '이 모니터에 없어요' 라고 하지 않는다");
    }

    @Test void 다른_모니터를_꽂으면_그_모니터의_목록이다() {
        window.open(dell(120, 144));
        window.changed(none(144));
        RateWindow.View v = window.changed(new MonitorSummary("LG", 1920, 1080, 60, List.of(60), 144, 16, PacesetterStatus.APPLIED, null));
        assertEquals(List.of(60), all(v));
        assertTrue(v.pickMissing());
    }

    @Test void 고를_수_없는_폰에서는_보기만() {
        assertFalse(window.open(dell(60, 0)).canPick());
        assertTrue(window.open(dell(60, 120)).canPick());
    }
}
