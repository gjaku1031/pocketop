package io.github.gjaku1031.pocketop.screen.phone;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import java.util.List;

/** 모니터 요약 (#464) */
class MonitorSummaryTest {
    private static MonitorSummary monitor(double hz, List<Integer> rates, int picked) {
        return new MonitorSummary("X", 1920, 1080, hz, rates, picked, null);
    }

    private static MonitorSummary.Rate rate(int hz, boolean current, boolean picked) { return new MonitorSummary.Rate(hz, current, picked); }

    @Test void 주사율_목록은_모니터가_알리는_것과_지금_것_고른_것_표시() {
        assertEquals(List.of(rate(60, false, false), rate(120, true, true)), monitor(119.998, List.of(60, 120), 120).rateList());
        assertEquals(List.of(rate(60, false, false), rate(120, false, true)), monitor(0, List.of(60, 120), 120).rateList(), "도는 주사율을 모르면 지금 표시 없음");
        assertEquals(List.of(rate(60, false, false), rate(120, false, true), rate(144, true, false)), monitor(144, List.of(60, 120), 120).rateList(),
                "도는 주사율이 모드에 없으면 (F-39 처럼 모드가 낮게 알려도) 그 값을 끼워 표시");
        assertEquals(List.of(rate(60, true, false)), monitor(60, List.of(60), 120).rateList(), "고른 값이 모니터에 없으면 끼우지 않는다");
        assertEquals(List.of(), MonitorSummary.NONE.rateList());
        assertEquals("60Hz", rate(60, false, false).text());
    }

    @Test void 고른_주사율이_아직_안_걸렸으면_줄이_할_일을_말한다() {
        assertEquals("120Hz · 케이블을 다시 꽂으면 60Hz", monitor(120, List.of(60, 120), 60).rateText());
        assertEquals("—", monitor(0, List.of(60, 120), 60).rateText(), "도는 값을 재는 중");
        assertEquals("120Hz", monitor(119.998, List.of(60, 120), 120).rateText());
        assertEquals("60Hz", monitor(60, List.of(60), 120).rateText(), "기본값 120 이 없는 모니터에서는 적지 않는다");
        assertEquals("60Hz", monitor(60, List.of(60, 120), 0).rateText(), "이 폰에서 고를 수 없다");
    }

    @Test void 해상도는_모르면_줄표() {
        assertEquals("1920×1080", monitor(60, List.of(60), 60).resolution());
        assertEquals("—", new MonitorSummary("X", 0, 0, 0, List.of(), 60, null).resolution());
    }

    @Test void 모니터에_없는_값을_골랐는지_안다() {
        assertEquals(true, monitor(60, List.of(60), 120).pickMissing());
        assertEquals(false, monitor(60, List.of(60, 120), 120).pickMissing());
        assertEquals(false, monitor(144, List.of(60), 144).pickMissing(), "목록에 없어도 지금 그렇게 돈다");
        assertEquals(false, monitor(0, List.of(60), 120).pickMissing(), "도는 값을 재는 중");
        assertEquals(false, monitor(60, List.of(60), 0).pickMissing(), "고를 수 없는 폰");
        assertEquals(false, monitor(60, List.of(60), 0).canPick());
    }

    @Test void 설정이_받는_범위만_고를_수_있다() {
        assertEquals(false, rate(24, false, false).settable());
        for (int hz : new int[]{30, 50, 60, 75, 144, 240}) assertEquals(true, rate(hz, false, false).settable(), hz + "Hz");
    }

    @Test void 걸_수_있는_주사율은_지금_해상도의_모드와_대체_주사율() {
        int[] w = {2560, 2560, 1920};
        int[] h = {1440, 1440, 1080};
        float[] hz = {59.951f, 100f, 144f};
        float[][] alt = {{119.998f}, null, {72f}};
        assertEquals(List.of(60, 100, 120), MonitorSummary.rates(2560, 1440, w, h, hz, alt));
    }
}
