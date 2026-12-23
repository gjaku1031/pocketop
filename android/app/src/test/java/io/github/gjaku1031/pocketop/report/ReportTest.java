package io.github.gjaku1031.pocketop.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.text.Texts;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** 보고 한 장 (#29): 나가는 모든 줄이 가려지고, 미리보기와 파일이 같은 글이다 */
class ReportTest {
    private final Redactor redactor = new Redactor(List.of("지어낸방송"));

    @Test void 머리와_제목과_줄이_모두_가려진다() {
        Report r = Report.of("Pocketop\n지어낸방송 폰", List.of(new Report.Section("지어낸방송 로그", List.of("password=hunter two", "192.0.2.4 에 붙음"))), redactor);
        assertFalse(r.text().contains("지어낸방송") || r.text().contains("two") || r.text().contains("192.0.2.4"), r.text());
        assertFalse(r.summary().contains("지어낸방송"));
        assertEquals(String.join("\n", r.lines()) + "\n", r.text());
    }

    @Test void 두르지_않고_적은_기기_이름도_지운다() {
        Redactor r = new Redactor(List.of("FAKE U2799X"));
        List<Report.Section> s = List.of(Report.Section.facts("모니터", List.of("FAKE U2799X 60Hz")), new Report.Section("로그", List.of("Fake U2799X 붙음",
                "12-13 20:20:01.001  1  2 I PocketopShellInput: ⟦Nobody Keys⟧ 키보드", "Nobody Keys 뗌")));
        assertEquals(List.of("p", "", "== 모니터 ==", "<가림> 60Hz", "", "== 로그 ==", "<가림> 붙음", "12-13 20:20:01.001  1  2 I PocketopShellInput: <가림> 키보드", "<가림> 뗌"), Report.of("p", s, r).lines());
    }

    @Test void 이름을_다_모으지_못했으면_로그를_빼고_뺐다고_적는다() {
        List<Report.Section> s = List.of(Report.Section.facts("설정", List.of("monitorHz = 144")), new Report.Section("로그", List.of("지어낸 줄")), new Report.Section("빈 로그", List.of()));
        assertEquals(List.of("p", "", "== 설정 ==", "monitorHz = 144", "", "== 로그 ==", Texts.get(R.string.report_no_names), "", "== 빈 로그 ==", Texts.get(R.string.report_nothing)),
                Report.of("p", s, new Redactor(List.of(), false)).lines());
    }

    @Test void logcat_을_실행하지_못했으면_남은_기록의_마지막_시각을_적는다() {
        List<String> kept = List.of("12-22 06:04:31.000  1  2 I PocketopGui: 앞", "12-22 06:04:32.123  1  2 I PocketopGui: 끝", "이어진 줄");
        assertEquals(Texts.get(R.string.report_app_log_unread, "12-22 06:04:32.123"), Report.unreadNote(false, kept));
        assertEquals(Texts.get(R.string.report_app_log_unread_empty), Report.unreadNote(false, List.of()));
        assertEquals(null, Report.unreadNote(true, kept));
    }

    @Test void 묶음의_말은_줄이_넘쳐_앞이_잘려도_남는다() {
        String note = Report.unreadNote(false, List.of("12-22 06:04:32.123  1  2 I PocketopGui: 끝"));
        List<String> r = Report.of("p", List.of(new Report.Section("s", Collections.nCopies(2000, "y".repeat(500)), true, note)), redactor).lines();
        assertEquals(note, r.get(3), "가려도 시각이 남는다");
    }

    @Test void 긴_줄은_가린_뒤에_자른다() {
        String token = "github_pat_" + "a1B2".repeat(10);
        Report r = Report.of("p", List.of(new Report.Section("s", List.of("x ".repeat(Report.LINE_CHARS / 2 - 3) + token))), redactor);
        assertFalse(r.text().contains("github_pat"));
    }

    @Test void 큰_묶음은_새것을_남긴다() {
        Report r = Report.of("p", List.of(new Report.Section("s", Collections.nCopies(2000, "y".repeat(500))), new Report.Section("t", List.of("끝줄"))), redactor);
        assertTrue(r.text().length() < Report.SECTION_CHARS + 2000);
        assertTrue(r.lines().contains("끝줄"));
    }

    @Test void 넘치면_10초_줄부터_뺀다() {
        String every = "12-13 08:40:37.775  1 2 I DroidDeckWayland: [pace] 최근 10초: " + "y".repeat(400), event = "12-13 08:40:37.775  1 2 I PocketopGui : 일 ";
        List<String> log = new java.util.ArrayList<>();
        for (int n = 0; n < 1000; n++) {
            log.add(every + n);
            if (n % 100 == 0) log.add(event + n);
        }
        List<String> r = Report.of("p", List.of(new Report.Section("s", log)), redactor).lines();
        assertTrue(String.join("\n", r).length() < Report.SECTION_CHARS + 2000);
        for (int n = 0; n < 1000; n += 100) assertTrue(r.contains(event + n), "일이 일어난 줄은 남는다: " + n);
        assertTrue(r.contains(every + 999) && !r.contains(every + 0), "10초 줄은 새것이 남는다");
        assertTrue(r.stream().filter(l -> l.startsWith(every)).count() > 300, "넘치는 만큼만 뺀다");
        assertEquals(List.of(every + 1), Report.of("p", List.of(new Report.Section("s", List.of(every + 1))), redactor).lines().subList(3, 4), "넘치지 않으면 그대로");
    }

    @Test void 설정은_표에_있는_값만() {
        List<String> s = Report.settings(Map.of(PocketopSettings.MONITOR_HZ, "144", PocketopSettings.MIC_DEVICE, "7:지어낸 이어폰", "machines", "지어낸 머신",
                "termThemes", "지어낸 테마"));
        assertEquals(2, s.size(), s.toString());
        assertTrue(s.contains("monitorHz = 144"));
        assertFalse(s.toString().contains("지어낸"));
    }

    @Test void 링크를_거친_로그는_읽지_않는다(@TempDir Path dir) throws Exception {
        Path files = Files.createDirectories(dir.resolve("files/gui")), secret = Files.writeString(dir.resolve("secret"), "지어낸 비밀\n");
        Files.createSymbolicLink(files.resolve("app.log"), secret);
        Files.createSymbolicLink(files.resolveSibling("report"), dir);
        assertTrue(GuestLogs.tail(files.resolve("app.log").toFile(), 100, l -> true).isEmpty());
        assertTrue(GuestLogs.tail(new File(files.getParent().toFile(), "report/secret"), 100, l -> true).isEmpty());
        Files.writeString(files.resolve("b.log"), "첫 줄\n둘째\n셋째\n");
        assertEquals(List.of("셋째"), GuestLogs.tail(files.resolve("b.log").toFile(), 12, l -> true));
    }
}
