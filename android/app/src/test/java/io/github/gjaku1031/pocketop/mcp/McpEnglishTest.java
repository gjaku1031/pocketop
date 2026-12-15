package io.github.gjaku1031.pocketop.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.failure.FailureText;
import io.github.gjaku1031.pocketop.pacesetter.PacesetterStatus;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.terminal.TermTheme;
import io.github.gjaku1031.pocketop.text.TestTexts;
import io.github.gjaku1031.pocketop.update.UpdateFailure;

import org.json.JSONObject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 기기 언어가 영어면 MCP 명령의 설명과 답, 그 답에 섞이는 상태 글에 한글이 없다 (#11) */
class McpEnglishTest {
    @TempDir File dir;
    final Map<String, Object> store = new HashMap<>();

    @BeforeEach void english() { TestTexts.use("en"); }

    private static void noHangul(String t) { assertFalse(t.matches("(?s).*[ㄱ-ㅎㅏ-ㅣ가-힣].*"), t); }

    private Commands settings() {
        Commands cs = new Commands();
        SettingsCommands.add(cs, new SettingsCommands.Port() {
            @Override public Object stored(String key) { return store.get(key); }
            @Override public void store(String key, Object value) { store.put(key, value); }
            @Override public void applied(String key) { }
            @Override public String unsupported(String key) { return null; }
            @Override public boolean hasUserFont() { return false; }
            @Override public List<TermTheme> importedThemes() { return new ArrayList<>(); }
        });
        return cs;
    }

    private static Reply run(Commands cs, String line) {
        Commands.Parsed p = cs.parse(line);
        return cs.run(new Call(p.command, p.args, Commands.phoneIo(new Fakes.FakePhone(), t -> { })));
    }

    @Test void 명령의_제목과_설명과_인자() {
        Jobs jobs = new Jobs(dir, r -> { }, why -> { });
        Commands cs = settings();
        LogCommands.add(cs, null);
        FileCommands.add(cs, null, jobs);
        UpdateCommands.add(cs, null, jobs);
        GuestCommands.add(cs, null, jobs, null);
        BackupCommands.add(cs, null, null, jobs, null);
        MoonlightCommands.add(cs, null);
        PacesetterCommands.add(cs, null);
        AlertCommands.add(cs, null, new AlertCommands.Port() {
            @Override public List<String> machines() { return List.of(); }
            @Override public io.github.gjaku1031.pocketop.connect.MachineAlerts read(String machine) { return null; }
            @Override public io.github.gjaku1031.pocketop.connect.MachineAlerts edit(String machine, boolean mute, String name) { return null; }
        });
        DeveloperCommands.add(cs, new DeveloperCommands.Port() {
            @Override public void set(boolean on) { }
            @Override public boolean on() { return true; }
            @Override public void serverAgents(boolean on) { }
        });
        ExtensionCommands.add(cs, null);
        assertTrue(cs.all().size() > 25);
        for (Command c : cs.all()) {
            noHangul(c.title);
            noHangul(c.description());
            noHangul(c.inputSchema().toString());
            for (boolean byHand : new boolean[]{false, true}) noHangul(Commands.approvalText(c, new JSONObject(), byHand));
            noHangul(Commands.approvalText(c, new JSONObject(), false, "dev"));
        }
    }

    @Test void 설정의_목록과_틀린_값의_답() {
        noHangul(run(settings(), "settings list").text.replace("ko(한국어)", "ko"));   // 언어의 이름은 어느 언어에서나 제 이름으로 보인다
        for (String bad : new String[]{"phoneTextSize 999", "phoneTextSize x", "cursorShape x", "monitorHz 1", "termTheme x", "termFont file", "nope 1"}) {
            Reply r = run(settings(), "settings set " + bad);
            assertTrue(r.error, bad);
            noHangul(r.text);
        }
    }

    /** 저장된 값은 언어와 상관없이 같은 열쇠다: 영어 이름으로 골라도 한국어로 바꾼 뒤 그대로 읽힌다 */
    @Test void 기본_색_테마는_보이는_이름만_바뀐다() {
        assertFalse(run(settings(), "settings set termTheme pocketop default").error);
        assertEquals(TermTheme.BUILT_IN.get(0).name, store.get(PocketopSettings.TERM_THEME));
        assertTrue(run(settings(), "settings get termTheme").text.startsWith("termTheme = Pocketop default "));
        TestTexts.use("ko");
        assertTrue(run(settings(), "settings get termTheme").text.startsWith("termTheme = Pocketop 기본 "));
    }

    @Test void 예약한_일과_상태와_까닭() {
        List<Runnable> later = new ArrayList<>();
        Jobs jobs = new Jobs(dir, later::add, why -> { });
        noHangul(jobs.schedule("Import settings", job -> { throw new java.io.IOException("x"); }).text);
        noHangul(McpStatus.lastJob());
        noHangul(jobs.schedule("Import settings", job -> "").text);
        later.get(0).run();
        noHangul(McpStatus.lastJob());
        for (PacesetterStatus s : PacesetterStatus.values()) { noHangul(s.sub()); noHangul(s.message()); }
        for (UpdateFailure.Reason r : UpdateFailure.Reason.values()) noHangul(r.tile());
        for (FailureText.Reason r : FailureText.Reason.values()) noHangul(r.text());
    }
}
