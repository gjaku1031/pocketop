package io.github.gjaku1031.pocketop;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.gjaku1031.pocketop.pacesetter.PacesetterStatus;

import org.junit.jupiter.api.Test;

import java.util.List;

/** 모니터 요약 (#464): ⓘ 모니터 타일 부제와 모니터 정보 페이지 */
class MonitorSummaryTest {
    private static MonitorSummary dell(double hz) {
        return new MonitorSummary("DELL S2725DC", 2560, 1440, hz, List.of(60, 120), 16, PacesetterStatus.APPLIED, null);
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
        MonitorSummary none = new MonitorSummary(null, 0, 0, 0, List.of(), 28, PacesetterStatus.NO_MONITOR, "외부 모니터 없음");
        assertEquals(List.of(
                new MonitorSummary.Row("상태", "외부 모니터 없음", MonitorSummary.Row.Kind.PROBLEM),
                new MonitorSummary.Row("이름", "없음"),
                new MonitorSummary.Row("폰 터미널 글자 크기", "28px"),
                new MonitorSummary.Row("기준 화면", "모니터 없음")), none.rows());
    }

    @Test void 상태_줄은_문제_글_주사율_줄은_목록_창_나머지는_보통_줄() {
        // 그리는 쪽이 줄 이름 글을 견주지 않고 종류로 고른다: 문제 글은 주황, 주사율 줄은 누르면 주사율 목록 창 (#474)
        MonitorSummary m = new MonitorSummary("DELL S2725DC", 2560, 1440, 120, List.of(60, 120), 16, PacesetterStatus.APPLIED, "모니터 깨어나는 중");
        List<MonitorSummary.Row.Kind> kinds = new java.util.ArrayList<>();
        for (MonitorSummary.Row r : m.rows()) kinds.add(r.kind());
        assertEquals(List.of(MonitorSummary.Row.Kind.PROBLEM, MonitorSummary.Row.Kind.PLAIN, MonitorSummary.Row.Kind.PLAIN,
                MonitorSummary.Row.Kind.RATES, MonitorSummary.Row.Kind.PLAIN, MonitorSummary.Row.Kind.PLAIN), kinds);
    }

    @Test void 주사율을_모르면_줄표() {
        assertEquals(new MonitorSummary.Row("주사율", "—", MonitorSummary.Row.Kind.RATES), dell(0).rows().get(2));
    }

    @Test void 주사율_목록은_걸_수_있는_것과_지금_것_표시() {
        assertEquals(List.of(new MonitorSummary.Rate("60Hz", false), new MonitorSummary.Rate("120Hz", true)), dell(119.998).rateList());
        assertEquals(List.of(new MonitorSummary.Rate("60Hz", false), new MonitorSummary.Rate("120Hz", false)), dell(0).rateList(),
                "도는 주사율을 모르면 표시 없음");
        assertEquals(List.of(new MonitorSummary.Rate("60Hz", false), new MonitorSummary.Rate("120Hz", false), new MonitorSummary.Rate("144Hz", true)),
                new MonitorSummary("X", 1, 1, 144, List.of(60, 120), 16, PacesetterStatus.APPLIED, null).rateList(),
                "도는 주사율이 모드에 없으면 (F-39 처럼 모드가 낮게 알려도) 그 값을 끼워 표시");
        assertEquals(List.of(), MonitorSummary.NONE.rateList());
    }

    @Test void 걸_수_있는_주사율은_지금_해상도의_모드와_대체_주사율() {
        int[] w = {2560, 2560, 1920};
        int[] h = {1440, 1440, 1080};
        float[] hz = {59.951f, 100f, 144f};
        float[][] alt = {{119.998f}, null, {72f}};
        assertEquals(List.of(60, 100, 120), MonitorSummary.rates(2560, 1440, w, h, hz, alt));
    }
}
