package io.github.gjaku1031.pocketop.widget;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.moonlight.StreamUsage;
import io.github.gjaku1031.pocketop.usage.UsageSnapshot;
import io.github.gjaku1031.pocketop.widget.WidgetValue.Bar;
import io.github.gjaku1031.pocketop.widget.WidgetValue.Line;
import io.github.gjaku1031.pocketop.widget.WidgetValue.Tone;

import org.junit.jupiter.api.Test;

import java.util.List;

/** 폰 사용량 패널(#283·#464)의 막대와 줄: 무엇을 어떤 글로 보이는지 */
class UsageRowsTest {
    private static UsageSnapshot full() {
        UsageSnapshot s = new UsageSnapshot();
        s.phoneCpu = 46.4f;
        s.pocketopCpu = 22.2f;
        s.phoneGpu = 21f;
        s.pocketopGpu = 15f;
        s.memTotalKb = 11350572;
        s.memUsedKb = 7_025_459;   // 6.7G
        s.ubuntuKb = 1_992_294;    // 1.9G
        s.apC = 43.2f;
        s.skinC = 38.6f;
        s.thermalStatus = 0;
        return s;
    }

    private static Line row(List<Line> rows, String label) {
        for (Line r : rows) if (r.label().equals(label)) return r;
        throw new AssertionError(label + " 줄 없음: " + rows);
    }

    // ================= 막대 안 숫자 (#464 완료 조건) =================
    @Test
    void 막대는_한_줄에_셋이고_숫자는_전체_퍼센트만() {
        List<Bar> ms = UsageRows.meters(full());
        assertEquals(List.of("CPU", "GPU", "메모리"), ms.stream().map(Bar::label).toList());
        Bar cpu = ms.get(0);
        assertEquals("46%", cpu.text(), "Pocketop 몫은 숫자가 아니라 진한 색 구간으로만 (#474)");
        assertEquals(0.464f, cpu.total(), 0.001);
        assertEquals(0.222f, cpu.part(), 0.001, "Pocketop 몫을 막대 안에 겹친다");
        assertEquals("21%", ms.get(1).text());
        Bar mem = ms.get(2);
        assertEquals("6.7G", mem.text(), "메모리는 전체 사용량");
        assertEquals(1_992_294f / 11350572, mem.part(), 0.001, "겹친 몫은 우분투");
    }

    @Test
    void 전체를_모르면_줄표() {
        UsageSnapshot s = full();
        s.pocketopGpu = Float.NaN;   // Pocketop GPU 는 셸 권한이 있어야 (#464 메인 결정)
        s.phoneCpu = Float.NaN;  // 폰 전체 CPU 도 셸 권한
        List<Bar> ms = UsageRows.meters(s);
        assertEquals("—", ms.get(0).text(), "전체를 모르면 줄표");
        assertTrue(Float.isNaN(ms.get(0).total()));
        assertEquals(Tone.MUTED, ms.get(0).tone());
        assertEquals("21%", ms.get(1).text(), "Pocketop 을 몰라도 숫자는 전체 그대로");
        assertTrue(Float.isNaN(ms.get(1).part()), "Pocketop 몫을 모르면 진한 구간이 없다");
        s.memTotalKb = -1;
        assertEquals("—", UsageRows.meters(s).get(2).text());
        UsageSnapshot none = new UsageSnapshot();
        assertEquals("—", UsageRows.meters(none).get(0).text());
    }

    @Test
    void 폰_전체의_GPU_를_읽을_길이_없으면_막대를_뺀다() {
        UsageSnapshot s = full();
        s.phoneGpu = Float.NaN;
        assertEquals(List.of("CPU", "메모리"), UsageRows.meters(s).stream().map(Bar::label).toList());
    }

    @Test
    void 줄에는_모니터_배터리가_없고_온도는_남는다() {
        List<Line> rows = UsageRows.of(full(), null);
        assertEquals(1, rows.size(), "문라이트가 아니면 스트림 줄이 없고, 셸이 붙어 있으면 안내 줄도 없다: " + rows);
        assertEquals("AP 43° · 표면 39°", row(rows, "온도").value());
        for (Line r : rows) assertFalse(r.label().equals("모니터") || r.label().equals("배터리"), r.label());
    }

    @Test
    void 셸이_없으면_표면_온도는_모르고_까닭을_한_줄로() {
        UsageSnapshot s = full();
        s.skinC = Float.NaN;
        s.shellNote = "무선 디버깅 꺼짐";
        List<Line> rows = UsageRows.of(s, null);
        assertEquals("AP 43° · 표면 —", row(rows, "온도").value());
        assertEquals("셸 권한: 무선 디버깅 꺼짐", rows.get(rows.size() - 1).value());
    }

    @Test
    void 문라이트면_스트림_줄에_fps_지연_왕복_손실() {
        StreamUsage u = new StreamUsage(59.9f, 0.25f, 4, 2.8f, 18.4f);
        List<Line> rows = UsageRows.of(full(), u);
        Line st = row(rows, "스트림");
        assertEquals("60 fps · 지연 23ms", st.value(), "문라이트 fps 는 디코더 값이라 정확해 스트림 줄에 붙인다 (#464 결정 11)");
        assertEquals("rtt 4ms · 손실 0.3%", st.note());
        assertEquals(Tone.WARN, st.noteTone());
    }

    @Test
    void 발열_상태가_높으면_온도_줄에_알린다() {
        UsageSnapshot s = full();
        s.thermalStatus = 3;
        Line t = row(UsageRows.of(s, null), "온도");
        assertEquals("발열 심함", t.note());
        assertEquals(Tone.BAD, t.noteTone());
    }
}
