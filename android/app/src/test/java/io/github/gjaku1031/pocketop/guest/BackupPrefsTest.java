package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
    void 파일_이름으로_쓸_수_없는_설정_이름은_거절() {
        // getSharedPreferences(name) 은 shared_prefs/<name>.xml 을 만든다
        assertThrows(IOException.class, () -> BackupPrefs.fromJson("{\"../deck\":{}}"));
        assertThrows(IOException.class, () -> BackupPrefs.fromJson("{\"deck\":{\"k\":{\"q\":1}}}"), "모르는 종류");
        assertThrows(IOException.class, () -> BackupPrefs.fromJson("이건 JSON 아님"));
    }
}
