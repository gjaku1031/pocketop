package io.github.gjaku1031.pocketop;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.gjaku1031.pocketop.pacesetter.PacesetterStatus;

import org.junit.jupiter.api.Test;

import java.util.List;

/** 모니터 요약 (#464): ⓘ 모니터 타일 부제와 모니터 정보 페이지 */
class MonitorSummaryTest {
    private static MonitorSummary dell(double hz) {
        return new MonitorSummary("DELL S2725DC", 2560, 1440, hz, List.of(60, 120), 120, 16, PacesetterStatus.APPLIED, null);
    }

    @Test void 부제는_이름_앞_낱말과_도는_주사율() {
        assertEquals("DELL · 120Hz", dell(119.998).tileSub());
        assertEquals("DELL", dell(0).tileSub(), "주사율을 모르면 이름만");
        assertEquals("없음", MonitorSummary.NONE.tileSub());
    }

    @Test void 정보_페이지는_이름_해상도_주사율_글자_크기_기준_화면() {
        assertEquals(List.of(
                new MonitorSummary.Row("이름", "DELL S2725DC"),
                new MonitorSummary.Row("해상도", "2560×1440"),
                new MonitorSummary.Row("주사율", "120Hz", MonitorSummary.Row.Kind.RATES),
                new MonitorSummary.Row("폰 터미널 글자 크기", "16px"),
                new MonitorSummary.Row("기준 화면", "모니터")), dell(119.998).rows());
    }

    @Test void 모니터가_없으면_상태와_이름_없음() {
        MonitorSummary none = new MonitorSummary(null, 0, 0, 0, List.of(), 120, 28, PacesetterStatus.NO_MONITOR, "외부 모니터 없음");
        assertEquals(List.of(
                new MonitorSummary.Row("상태", "외부 모니터 없음", MonitorSummary.Row.Kind.PROBLEM),
                new MonitorSummary.Row("이름", "없음"),
                new MonitorSummary.Row("폰 터미널 글자 크기", "28px"),
                new MonitorSummary.Row("기준 화면", "모니터 없음")), none.rows());
    }

    @Test void 상태_줄은_문제_글_주사율_줄은_목록_창_나머지는_보통_줄() {
        // 그리는 쪽이 줄 이름 글을 견주지 않고 종류로 고른다: 문제 글은 주황, 주사율 줄은 누르면 주사율 목록 창 (#474)
        MonitorSummary m = new MonitorSummary("DELL S2725DC", 2560, 1440, 120, List.of(60, 120), 120, 16, PacesetterStatus.APPLIED, "모니터 깨어나는 중");
        List<MonitorSummary.Row.Kind> kinds = new java.util.ArrayList<>();
        for (MonitorSummary.Row r : m.rows()) kinds.add(r.kind());
        assertEquals(List.of(MonitorSummary.Row.Kind.PROBLEM, MonitorSummary.Row.Kind.PLAIN, MonitorSummary.Row.Kind.PLAIN,
                MonitorSummary.Row.Kind.RATES, MonitorSummary.Row.Kind.PLAIN, MonitorSummary.Row.Kind.PLAIN), kinds);
    }

    @Test void 주사율을_모르면_줄표() {
        assertEquals(new MonitorSummary.Row("주사율", "—", MonitorSummary.Row.Kind.RATES), dell(0).rows().get(2));
    }

    private static MonitorSummary monitor(double hz, List<Integer> rates, int picked) {
        return new MonitorSummary("X", 1920, 1080, hz, rates, picked, 16, PacesetterStatus.APPLIED, null);
    }

    private static MonitorSummary.Rate rate(int hz, boolean current, boolean picked) { return new MonitorSummary.Rate(hz, current, picked); }

    private static String rateRow(MonitorSummary m) {
        return m.rows().stream().filter(r -> r.kind() == MonitorSummary.Row.Kind.RATES).findFirst().orElseThrow().value();
    }

    @Test void 주사율_목록은_모니터가_알리는_것과_지금_것_고른_것_표시() {
        assertEquals(List.of(rate(60, false, false), rate(120, true, true)), dell(119.998).rateList());
        assertEquals(List.of(rate(60, false, false), rate(120, false, true)), dell(0).rateList(), "도는 주사율을 모르면 지금 표시 없음");
        assertEquals(List.of(rate(60, false, false), rate(120, false, true), rate(144, true, false)), monitor(144, List.of(60, 120), 120).rateList(),
                "도는 주사율이 모드에 없으면 (F-39 처럼 모드가 낮게 알려도) 그 값을 끼워 표시");
        assertEquals(List.of(rate(60, true, false)), monitor(60, List.of(60), 120).rateList(), "고른 값이 모니터에 없으면 끼우지 않는다");
        assertEquals(List.of(), MonitorSummary.NONE.rateList());
        assertEquals("60Hz", rate(60, false, false).text());
    }

    @Test void 고른_주사율이_아직_안_걸렸으면_줄이_할_일을_말한다() {
        assertEquals("120Hz · 케이블을 다시 꽂으면 60Hz", rateRow(monitor(120, List.of(60, 120), 60)));
        assertEquals("—", rateRow(monitor(0, List.of(60, 120), 60)), "도는 값을 재는 중");
        assertEquals("120Hz", rateRow(monitor(119.998, List.of(60, 120), 120)));
        assertEquals("60Hz", rateRow(monitor(60, List.of(60), 120)), "기본값 120 이 없는 모니터에서는 적지 않는다");
        assertEquals("60Hz", rateRow(monitor(60, List.of(60, 120), 0)), "이 폰에서 고를 수 없다");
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
