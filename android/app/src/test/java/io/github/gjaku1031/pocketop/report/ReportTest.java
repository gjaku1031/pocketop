package io.github.gjaku1031.pocketop.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.settings.DeckSettings;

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

    @Test void 설정은_표에_있는_값만() {
        List<String> s = Report.settings(Map.of(DeckSettings.MONITOR_HZ, "144", DeckSettings.MIC_DEVICE, "7:지어낸 이어폰", "machines", "지어낸 머신",
                DeckSettings.TERM_THEMES, "지어낸 테마"));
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
