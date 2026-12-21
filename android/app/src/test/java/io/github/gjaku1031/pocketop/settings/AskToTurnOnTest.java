package io.github.gjaku1031.pocketop.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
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

    @Test void 목록의_열쇠는_끈_값과_기본값이_설정의_것과_같고_입력_상주는_기본값이_끔이다() {
        for (String x : AskToTurnOn.POCKETOP) {
            PocketopSettings.Choice c = null;
            for (PocketopSettings.Item i : PocketopSettings.ITEMS) if (i.key.equals(x)) c = (PocketopSettings.Choice) i;
            AskToTurnOn.Rule r = AskToTurnOn.rule(x);
            assertTrue(c != null && java.util.Arrays.asList(c.values).contains(r.off()), x + ": 끈 값이 고를 수 있는 값");
            assertEquals(c.def, r.def(), x + ": 기본값이 설정과 같아야 되돌리기·지우기의 판정이 맞다");
        }
        assertFalse(AskToTurnOn.rule(k).onByDefault());
        assertTrue(java.util.Arrays.asList(((PocketopSettings.Choice) PocketopSettings.ITEMS.stream().filter(i -> i.key.equals(k)).findFirst().orElseThrow()).values).contains(AskToTurnOn.ON));
        assertNotEquals(AskToTurnOn.ON, AskToTurnOn.rule(k).def(), "입력 상주의 기본값이 켬이면 settings reset·reset-all·가져오기의 지우기가 켠다");
        assertNull(AskToTurnOn.rule(k).onCommand(), "입력 상주는 settings set 이 폰 허용으로 켠다");
        assertEquals("pocketop camera on", AskToTurnOn.rule(PocketopSettings.CAMERA_FACING).onCommand());
        assertEquals("pocketop mic on", AskToTurnOn.rule(PocketopSettings.MIC_DEVICE).onCommand());
        assertEquals("pocketop phone-files on", AskToTurnOn.rule(PocketopSettings.PHONE_FILES).onCommand());
        assertFalse(AskToTurnOn.rule(PocketopSettings.PHONE_FILES).onByDefault());
    }

    @Test void 카메라와_마이크는_끈_값_말고는_모두_켜짐이고_빠진_열쇠도_켜짐이다() {
        String cam = PocketopSettings.CAMERA_FACING, mic = PocketopSettings.MIC_DEVICE;
        for (String v : new String[]{"front", "back", "back:tele3", "usb:2"}) assertTrue(AskToTurnOn.turnsOn("pocketop", cam, v), v);
        assertTrue(AskToTurnOn.turnsOn("pocketop", cam, null), "값 없음 = 기본 front");
        assertFalse(AskToTurnOn.turnsOn("pocketop", cam, "off"));
        assertTrue(AskToTurnOn.turnsOn("pocketop", mic, "3:Buds"));
        assertFalse(AskToTurnOn.turnsOn("pocketop", mic, "mute"));
        assertTrue(AskToTurnOn.held("pocketop", cam, null, Map.of(cam, "off")), "끈 것을 지우면(기본값) 켜진다 → 둔다");
        assertTrue(AskToTurnOn.held("pocketop", cam, "front", Map.of(cam, "off")));
        assertFalse(AskToTurnOn.held("pocketop", cam, "front", Map.of()), "값 없음 = 이미 켜짐");
        assertFalse(AskToTurnOn.held("pocketop", cam, "off", Map.of()), "끄기는 된다");
        Map<String, Object> in = new HashMap<>(Map.of("phoneTextSize", 14));
        assertEquals(java.util.List.of(cam, mic), AskToTurnOn.keepNow("pocketop", in, Map.of(cam, "off", mic, "mute")));
        assertEquals(Map.of("phoneTextSize", 14, cam, "off", mic, "mute"), in, "가져오는 파일에 빠진 열쇠도 지금 값으로 채운다");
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
        assertTrue(src.contains("if (keepLocked && AskToTurnOn.held(st.getKey(), kv.getKey(), kv.getValue(), now)) { kept.add(kv.getKey()); continue; }"), "SettingsTransfer.apply: 넣는 값");
        assertTrue(src.contains("if (keepLocked && AskToTurnOn.held(st.getKey(), k, null, now)) { kept.add(k); continue; }"), "SettingsTransfer.apply: 파일에 빠져 지우는 열쇠 (기본값이 켜짐인 카메라·마이크)");
        String backup = Files.readString(Path.of("src/main/java/io/github/gjaku1031/pocketop/backup/BackupPrefs.java"));
        assertTrue(backup.contains("AskToTurnOn.keepNow(file, out, now)"), "BackupPrefs.replaced");
    }
}
