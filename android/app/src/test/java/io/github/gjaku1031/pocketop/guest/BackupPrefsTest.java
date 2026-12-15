package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.settings.DeckSettings;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Deck 백업의 설정(SharedPreferences 전부): 값의 종류(int·long·float…)까지 그대로 돌아와야 한다 (#231) */
class BackupPrefsTest {

    @Test
    void 종류별_값이_그대로_돌아온다() throws IOException {
        Map<String, Object> deck = new LinkedHashMap<>();
        deck.put("phoneTextSize", 14);
        deck.put("lastSeen", 1_764_000_000_000L);
        deck.put("lineHeight", 1.25f);
        deck.put("keepAwake", true);
        deck.put("font", "D2Coding \"따옴표\"\n줄");
        deck.put("usage", new HashSet<>(List.of("claude", "other")));
        Map<String, Map<String, ?>> all = new LinkedHashMap<>();
        all.put("deck", deck);
        all.put("moonlight", Map.of("pc.cert", "-----BEGIN CERTIFICATE-----"));

        Map<String, Map<String, Object>> back = BackupPrefs.fromJson(BackupPrefs.toJson(all));

        assertEquals(deck, back.get("deck"));
        assertEquals(Integer.class, back.get("deck").get("phoneTextSize").getClass(), "int 를 long 으로 넣으면 getInt 가 ClassCastException");
        assertEquals(Long.class, back.get("deck").get("lastSeen").getClass());
        assertEquals(Float.class, back.get("deck").get("lineHeight").getClass());
        assertEquals(Set.of("claude", "other"), back.get("deck").get("usage"));
        assertEquals(Map.of("pc.cert", "-----BEGIN CERTIFICATE-----"), back.get("moonlight"));
    }

    @Test
    void 이_폰에서만_풀리는_업데이트_토큰은_담지_않는다() {
        assertFalse(BackupPrefs.included("deck-update"), "Keystore 열쇠로 암호화돼 다른 폰·패키지에선 못 푼다 (ADR-0013)");
        assertFalse(BackupPrefs.included(io.github.gjaku1031.pocketop.setup.Guide.PREFS), "권한은 폰마다 다시 받는다 (ADR-0043)");
        assertTrue(BackupPrefs.included("deck"));
        assertTrue(BackupPrefs.included("moonlight"));
    }

    @Test
    void 크래시_보고의_동의는_담지_않고_복원해도_이_폰의_것이_남는다() throws IOException {
        String key = DeckSettings.CRASH_REPORTS;
        assertEquals(Map.of("deck", Map.of("phoneTextSize", 14)), BackupPrefs.fromJson(BackupPrefs.toJson(Map.of("deck", Map.of(key, true, "phoneTextSize", 14)))));

        // 동의를 담던 때의 백업이거나 손으로 지어낸 백업
        Map<String, Object> old = BackupPrefs.fromJson("{\"deck\":{\"" + key + "\":{\"b\":true},\"phoneTextSize\":{\"i\":14}}}").get("deck");
        assertEquals(Map.of("phoneTextSize", 14), BackupPrefs.replaced("deck", old, Map.of("phoneTextSize", 20)), "물은 적 없는 폰");
        assertEquals(Map.of("phoneTextSize", 14, key, false), BackupPrefs.replaced("deck", old, Map.of(key, false)), "끈 사람");
        assertEquals(Map.of("phoneTextSize", 14, key, true), BackupPrefs.replaced("deck", Map.of("phoneTextSize", 14), Map.of(key, true)), "켠 사람");
        assertEquals(old, BackupPrefs.replaced("moonlight", old, Map.of()));
    }

    @Test
    void 서버의_에이전트_스위치는_담지_않고_복원해도_이_폰의_것이_남는다() throws IOException {
        String key = DeckSettings.SERVER_AGENTS;
        assertEquals(Map.of("deck", Map.of("phoneTextSize", 14)), BackupPrefs.fromJson(BackupPrefs.toJson(Map.of("deck", Map.of(key, true, "phoneTextSize", 14)))));
        Map<String, Object> made = BackupPrefs.fromJson("{\"deck\":{\"" + key + "\":{\"b\":true},\"phoneTextSize\":{\"i\":14}}}").get("deck");
        assertEquals(Map.of("phoneTextSize", 14, key, false), BackupPrefs.replaced("deck", made, Map.of(key, false)), "지어낸 백업이 켜지 못한다");
        assertEquals(Map.of("phoneTextSize", 14), BackupPrefs.replaced("deck", made, Map.of()));
    }

    @Test
    void 설정을_넣는_길은_이_폰의_값을_지키는_곳_하나다() throws IOException {
        String backup = java.nio.file.Files.readString(java.nio.file.Path.of("src/main/java/io/github/gjaku1031/pocketop/guest/Backup.java"));
        assertEquals(1, backup.split("\\.edit\\(\\)", -1).length - 1);
        assertTrue(backup.contains("BackupPrefs.replaced(f.getKey(), f.getValue(), now.getAll())"));
    }

    @Test
    void 파일_이름으로_쓸_수_없는_설정_이름은_거절() {
        // getSharedPreferences(name) 은 shared_prefs/<name>.xml 을 만든다
        assertThrows(IOException.class, () -> BackupPrefs.fromJson("{\"../deck\":{}}"));
        assertThrows(IOException.class, () -> BackupPrefs.fromJson("{\"deck\":{\"k\":{\"q\":1}}}"), "모르는 종류");
        assertThrows(IOException.class, () -> BackupPrefs.fromJson("이건 JSON 아님"));
    }

    @Test void 즐겨찾기_타일은_백업에_들고_돌아온다() throws Exception {
        Map<String, Object> deck = Map.of("favourites", "[{\"no\":1,\"kind\":\"command\",\"name\":\"a\",\"value\":\"echo \\\"b\\\"\"}]", "homeTiles", "ubuntu,fav:1");
        assertEquals(deck, BackupPrefs.replaced("deck", BackupPrefs.fromJson(BackupPrefs.toJson(Map.of("deck", deck))).get("deck"), Map.of()));
    }
}
