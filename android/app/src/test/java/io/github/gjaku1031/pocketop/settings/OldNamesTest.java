package io.github.gjaku1031.pocketop.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.guest.BackupPrefs;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** 이름을 바꾸기 전(앱 0.5.4 전)의 설정을 지금 이름으로 읽기 (#201): 쓰던 폰, 옛 백업, 옛 설정 파일 */
class OldNamesTest {
    @Test void 설정_파일_이름() {
        assertEquals("pocketop", OldNames.store("deck"));
        assertEquals("pocketop-opened", OldNames.store("deck-opened"));
        assertEquals("moonlight", OldNames.store("moonlight"));
        assertTrue(OldNames.oldStore("deck-later"));
        assertFalse(OldNames.oldStore("pocketop"));
        assertFalse(OldNames.oldStore("decks"));
    }

    @Test void 폰_화면_모양의_키() {
        assertEquals("phoneColors", OldNames.key("pocketop", "deckColors"));
        assertEquals("phoneColor", OldNames.key("pocketop", "deckColor"));
        assertEquals("phoneWallpapers", OldNames.key("pocketop", "deckWallpapers"));
        assertEquals("language", OldNames.key("pocketop", "language"));
        assertEquals("deckColors", OldNames.key("moonlight", "deckColors"), "다른 파일의 키는 그대로");
    }

    @Test void 홈_배치와_위젯_배치와_테마_기록의_값() {
        assertEquals("phoneterm,ubuntu,pocketopquit,,moonlight", OldNames.value("pocketop", "homeTiles", "phoneterm,ubuntu,deckquit,,moonlight"));
        assertEquals("{\"phone-side\":[\"pocketop/clock\",\"widget-pack/usage\"],\"phone-top\":[\"pocketop/battery\"]}",
                OldNames.value("pocketop", "widgets", "{\"deck-side\":[\"deck/clock\",\"widget-pack/usage\"],\"deck-top\":[\"deck/battery\"]}"));
        assertEquals("{\"was\":{\"phoneColors\":\"x\"}}", OldNames.value("pocketop", "theme", "{\"was\":{\"deckColors\":\"x\"}}"));
        assertEquals(Set.of("pocketopquit"), OldNames.value("pocketop", "x", Set.of("deckquit")));
        assertEquals("pocketop", OldNames.value("moonlight", "pacing", "deck"));
    }

    @Test void 사람이_쓴_글은_그대로() {
        assertEquals("cd ~/deck/ && deckquit", OldNames.value("pocketop", PocketopSettings.FAVOURITES, "cd ~/deck/ && deckquit"));
        assertEquals("ls /run/deck/x", OldNames.value("pocketop", "other", "ls /run/deck/x"), "경로 속의 deck/ 는 앱 위젯이 아니다");
        assertEquals(14, OldNames.value("pocketop", "phoneTextSize", 14));
    }

    @Test void 옛_백업의_설정() throws IOException {
        Map<String, Map<String, Object>> m = BackupPrefs.fromJson(
                "{\"deck\":{\"deckFont\":{\"s\":\"mono\"},\"homeTiles\":{\"s\":\"deckquit\"}},\"deck-off\":{\"off\":{\"b\":true}},\"moonlight\":{\"pacing\":{\"s\":\"deck\"}}}");
        assertEquals(Set.of("pocketop", "pocketop-off", "moonlight"), m.keySet());
        assertEquals("mono", m.get("pocketop").get("phoneFont"));
        assertEquals("pocketopquit", m.get("pocketop").get("homeTiles"));
        assertEquals(true, m.get("pocketop-off").get("off"));
        assertEquals("pocketop", m.get("moonlight").get("pacing"));
    }

    @Test void 옛_설정_파일() throws Exception {
        Map<String, Map<String, Object>> m = SettingsFile.decode(
                "{\"format\":\"deck-settings\",\"version\":1,\"stores\":{\"deck\":{\"deckColor\":{\"s\":\"black\"}},\"moonlight\":{\"pacing\":{\"s\":\"deck\"}}}}");
        assertEquals("black", m.get("pocketop").get("phoneColor"));
        assertEquals("pocketop", m.get("moonlight").get("pacing"));
    }

    @Test void 옮기기() {
        Map<String, Object> to = new LinkedHashMap<>();
        OldNames.move("deck", Map.of("deckColors", "a", "autoStart", "on"), to);
        assertEquals(Map.of("phoneColors", "a", "autoStart", "on"), to);
    }
}
