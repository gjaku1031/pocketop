package io.github.gjaku1031.pocketop.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.backup.ImportRule;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.settings.TermTheme;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 설정 명령: 값 확인·바꾸기·되돌리기 (#302 완료 조건 1) */
class SettingsCommandsTest {
    final Map<String, Object> store = new HashMap<>();
    final List<String> applied = new ArrayList<>();
    /** 이 폰에서 안 되는 설정 → 까닭 */
    final Map<String, String> unsupported = new HashMap<>();
    final Commands cs = new Commands();
    {
        SettingsCommands.add(cs, new SettingsCommands.Port() {
            @Override public Object stored(String key) { return store.get(key); }
            @Override public void store(String key, Object value) { if (value == null) store.remove(key); else store.put(key, value); }
            @Override public void applied(String key) { applied.add(key); }
            @Override public String unsupported(String key) { return unsupported.get(key); }
        });
    }

    Reply run(String line) {
        Commands.Parsed p = cs.parse(line);
        assertNull(p.error);
        Fakes.FakePhone phone = new Fakes.FakePhone();
        phone.allow = true;   // 모두 되돌리기는 폰 허용 뒤에 돈다
        return cs.run(new Call(p.command, p.args, Commands.phoneIo(phone, t -> { })));
    }

    @Test void 정수_슬라이더를_바꾸고_되돌린다() {
        Reply r = run("settings set phoneTextSize 28");
        assertFalse(r.error, r.text);
        assertEquals("폰 터미널 글자 크기 (phoneTextSize): 30 → 28", r.text);
        assertEquals(28, store.get(PocketopSettings.PHONE_TEXT_SIZE), "PocketopSettings 가 읽는 꼴(정수)로 저장한다");
        assertEquals("폰 터미널 글자 크기 (phoneTextSize): 28 → 기본값 30", run("settings reset phoneTextSize").text);
        assertFalse(store.containsKey(PocketopSettings.PHONE_TEXT_SIZE));
        assertEquals(List.of("phoneTextSize", "phoneTextSize"), applied, "바꿀 때마다 화면에 반영한다");
    }

    @Test void 이_폰에서_안_되는_설정은_까닭을_붙인다() {
        unsupported.put(PocketopSettings.PACESETTER, "이 폰에 sfdo 없음");
        assertTrue(run("settings get pacesetter").text.endsWith(" · 이 폰에서 지원 안 함: 이 폰에 sfdo 없음"));
        assertFalse(run("settings get monitorHz").text.contains("안 돼요"));
    }

    /** 켜 봐야 아무 일도 하지 않는데 됐다고 답하지 않는다 */
    @Test void 이_폰에서_안_되는_설정은_켜지_않고_끄기와_되돌리기는_받는다() {
        for (String[] kv : new String[][]{{"videoDecode", "on", "off"}, {"pacesetter", "on", "off"}, {"monitorHz", "144", "60"}, {"monitorHz", "120", "60"}}) {
            unsupported.clear();
            assertEquals(Exit.OK, run("settings set " + kv[0] + " " + kv[1]).exit, "되거나 아직 모르면 받는다: " + kv[0]);
            store.clear();
            applied.clear();
            unsupported.put(kv[0], "까닭");
            Reply no = run("settings set " + kv[0] + " " + kv[1]);
            assertEquals(Exit.FAILED, no.exit, kv[0]);
            assertTrue(no.text.contains(kv[0]) && no.text.contains("까닭"), no.text);
            assertTrue(store.isEmpty() && applied.isEmpty(), "저장도 반영도 하지 않는다");
            assertEquals(Exit.USAGE, run("settings set " + kv[0] + " 이상한값").exit);
            assertEquals(Exit.OK, run("settings set " + kv[0] + " " + kv[2]).exit);
            assertEquals(Exit.OK, run("settings reset " + kv[0]).exit);
        }
    }

    /** 능력에 기대는 설정을 더하면 끈 값도 맞아야 한다 */
    @Test void 능력에_기대는_설정의_끈_값은_고를_수_있는_값이다() {
        for (PocketopSettings.Item i : PocketopSettings.ITEMS)
            if (PocketopSettings.needs(i.key) != null) assertEquals(PocketopSettings.offValue(i.key), ((PocketopSettings.Choice) i).pick(PocketopSettings.offValue(i.key)), i.key);
    }

    @Test void 소수_슬라이더는_Float_로_저장한다() {
        assertFalse(run("settings set mouseSpeed 2.5").error);
        assertEquals(2.5f, store.get(PocketopSettings.MOUSE_SPEED));
        assertFalse(run("settings set mouseSpeed 1.2×").error, "단위를 붙여 줘도 받는다");
    }

    @Test void 범위_밖의_값은_넣지_않고_범위를_알린다() {
        Reply r = run("settings set phoneTextSize 500");
        assertTrue(r.error);
        assertTrue(r.text.contains("12~96px"), r.text);
        assertTrue(store.isEmpty() && applied.isEmpty());
        assertTrue(run("settings set phoneTextSize 크게").error);
    }

    @Test void 선택_항목은_값_이름만_받는다() {
        assertFalse(run("settings set termFont d2coding").error);
        assertEquals("d2coding", store.get(PocketopSettings.TERM_FONT));
        Reply r = run("settings set termFont comic");
        assertTrue(r.error);
        assertTrue(r.text.contains("openmono(OpenMono Nerd) | d2coding(D2Coding) | mono("), r.text);
    }

    @Test void 모니터_주사율은_60_120_144_와_커스텀_정수를_받는다() {
        // #389 정한 것: 60(경주 끔) / 120 / 144 / 커스텀 (RaceShell 의 목표 범위 30~360). 기본 120
        assertEquals("monitorHz = 120 (기본값) — 모니터 주사율 (60이 아니면 연결 순간에 걸기, 무선 디버깅 필요, 다음 연결부터)"
                + " [60(60Hz (경주 끔)) | 120(120Hz) | 144(144Hz) | 커스텀: 30~360 정수]", run("settings get monitorHz").text);
        assertFalse(run("settings set monitorHz 144").error);
        assertEquals("144", store.get(PocketopSettings.MONITOR_HZ));
        assertFalse(run("settings set monitorHz 75Hz").error, "Hz 를 붙여도 받는다");
        assertEquals("75", store.get(PocketopSettings.MONITOR_HZ));
        assertFalse(run("settings set monitorHz 60Hz (경주 끔)").error, "보일 이름도 받는다");
        assertEquals("60", store.get(PocketopSettings.MONITOR_HZ));
        for (String bad : new String[]{"361", "29", "119.88", "빠르게"}) {
            Reply r = run("settings set monitorHz " + bad);
            assertTrue(r.error, bad);
            assertTrue(r.text.contains("커스텀: 30~360 정수"), r.text);
        }
        assertEquals("60", store.get(PocketopSettings.MONITOR_HZ), "틀린 값은 넣지 않는다");
        assertEquals(List.of("monitorHz", "monitorHz", "monitorHz"), applied, "바꿀 때마다 경주에 알린다");
    }

    @Test void 모니터_주사율_글을_Hz_로_읽는다() {
        assertEquals(120, PocketopSettings.monitorHzOf(null));
        assertEquals(144, PocketopSettings.monitorHzOf("144"));
        assertEquals(75, PocketopSettings.monitorHzOf("75"));
        assertEquals(120, PocketopSettings.monitorHzOf("1000"), "범위 밖(손으로 고친 저장소)은 기본값");
        assertEquals(120, PocketopSettings.monitorHzOf("on"));
        // 설정 파일 가져오기도 같은 규칙 (커스텀 정수는 받고 범위 밖·소수는 거절)
        assertTrue(ImportRule.RULE.valid("pocketop", PocketopSettings.MONITOR_HZ, "75"));
        assertFalse(ImportRule.RULE.valid("pocketop", PocketopSettings.MONITOR_HZ, "1000"));
        assertFalse(ImportRule.RULE.valid("pocketop", PocketopSettings.MONITOR_HZ, "119.88"));
    }

    @Test void 폰_터미널의_없앤_설정은_받지_않는다() {
        // 결정 114: 글꼴 파일·줄 간격·글자 폭·커서는 없앴다
        assertTrue(run("settings set termFont file").error);
        for (String key : new String[]{"lineHeight", "cellWidth", "cursorShape", "cursorBlink"}) assertTrue(run("settings get " + key).error, key);
        assertTrue(store.isEmpty());
    }

    @Test void 색_테마는_있는_이름만() {
        assertFalse(run("settings set termTheme catppuccin mocha").error);
        assertEquals("Catppuccin Mocha", store.get(PocketopSettings.TERM_THEME));
        assertTrue(run("settings set termTheme 없는테마").error);
    }

    @Test void 모르는_키는_있는_키를_알려_준다() {
        Reply r = run("settings get nope");
        assertTrue(r.error);
        assertTrue(r.text.contains("phoneTextSize") && r.text.contains("keepAwake"));
    }

    @Test void 전부_되돌리기는_바뀐_것만_건드린다() {
        run("settings set phoneTextSize 28");
        run("settings set keepAwake off");
        applied.clear();
        Reply r = run("settings reset-all");
        assertTrue(r.text.contains("2개") && r.text.contains("phoneTextSize") && r.text.contains("keepAwake"), r.text);
        assertTrue(store.isEmpty());
        assertEquals(2, applied.size());
        assertTrue(run("settings reset-all").text.contains("이미 기본값"));
    }

    @Test void 목록에_모든_설정이_지금_값과_함께_나온다() {
        run("settings set phoneTextSize 28");
        String t = run("settings list").text;
        assertTrue(t.contains("phoneTextSize = 28 (기본값 30)"), t);
        for (PocketopSettings.Item i : PocketopSettings.ITEMS) assertTrue(t.contains(i.key + " = "), i.key);
        assertTrue(t.contains("termTheme = Pocketop 기본 (기본값)"), t);
    }
}
