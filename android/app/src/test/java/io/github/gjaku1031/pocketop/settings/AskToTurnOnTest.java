package io.github.gjaku1031.pocketop.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/** 켜려면 폰 허용이 필요한 열쇠: 입력 상주는 명령으로 켜지 못하고(허용 없이), 끄기는 된다 (small-060) */
class AskToTurnOnTest {
    final String k = PocketopSettings.SHELL_INPUT;

    @Test void 입력_상주가_목록에_있고_명령으로_바뀌지_않는_열쇠와_겹치지_않는다() {
        assertTrue(AskToTurnOn.listed("pocketop", k));
        assertFalse(AskToTurnOn.listed("moonlight", k));
        for (String x : AskToTurnOn.POCKETOP) assertFalse(CommandLocked.locked("pocketop", x), x + ": 잠긴 열쇠는 허용으로도 안 된다");
    }

    @Test void 목록의_열쇠는_켬_끔_선택이고_기본값이_끔이라_되돌리기로_켜지지_않는다() {
        for (String x : AskToTurnOn.POCKETOP) {
            PocketopSettings.Choice c = null;
            for (PocketopSettings.Item i : PocketopSettings.ITEMS) if (i.key.equals(x)) c = (PocketopSettings.Choice) i;
            assertTrue(c != null && java.util.Arrays.asList(c.values).contains(AskToTurnOn.ON), x);
            assertNotEquals(AskToTurnOn.ON, c.def, x + ": 기본값이 켬이면 settings reset·reset-all·가져오기의 지우기가 켠다");
        }
    }

    @Test void 켜지_않은_것을_켜려는_값만_막는다() {
        assertTrue(AskToTurnOn.held("pocketop", k, "on", Map.of()), "값 없음(기본 끔) → 켬");
        assertTrue(AskToTurnOn.held("pocketop", k, "on", Map.of(k, "off")));
        assertFalse(AskToTurnOn.held("pocketop", k, "on", Map.of(k, "on")), "이미 켜진 것은 그대로");
        assertFalse(AskToTurnOn.held("pocketop", k, "off", Map.of(k, "on")), "끄기는 된다");
        assertFalse(AskToTurnOn.held("pocketop", "phoneTextSize", "on", Map.of()));
    }

    @Test void 가져오는_값_묶음에서_켜는_값을_지금_값으로_바꾼다() {
        Map<String, Object> in = new HashMap<>(Map.of(k, "on", "phoneTextSize", 14));
        AskToTurnOn.keepNow("pocketop", in, Map.of());
        assertEquals(Map.of("phoneTextSize", 14), in, "값이 없던 폰은 없는 채 (기본 끔)");
        in = new HashMap<>(Map.of(k, "on"));
        AskToTurnOn.keepNow("pocketop", in, Map.of(k, "off"));
        assertEquals(Map.of(k, "off"), in);
        in = new HashMap<>(Map.of(k, "off"));
        AskToTurnOn.keepNow("pocketop", in, Map.of(k, "on"));
        assertEquals(Map.of(k, "off"), in, "끄는 값은 넣는다");
        in = new HashMap<>(Map.of(k, "on"));
        AskToTurnOn.keepNow("moonlight", in, Map.of());
        assertEquals(Map.of(k, "on"), in, "다른 저장소는 건드리지 않는다");
    }

    @Test void 설정_가져오기는_명령으로_시작했을_때_켜는_값을_넣지_않는다() throws IOException {
        // SettingsTransfer.apply 는 Context 를 써서 단위 시험으로 돌리지 못한다: 판정이 이 클래스를 지나는지 본다
        String src = Files.readString(Path.of("src/main/java/io/github/gjaku1031/pocketop/settings/SettingsTransfer.java"));
        assertTrue(src.contains("if (keepLocked && AskToTurnOn.held(st.getKey(), kv.getKey(), kv.getValue(), p.getAll())) continue;"), "SettingsTransfer.apply");
        String backup = Files.readString(Path.of("src/main/java/io/github/gjaku1031/pocketop/guest/BackupPrefs.java"));
        assertTrue(backup.contains("AskToTurnOn.keepNow(file, out, now)"), "BackupPrefs.replaced");
    }
}
