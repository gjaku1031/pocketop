package io.github.gjaku1031.pocketop.backup;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.settings.PocketopSettings;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Pocketop 백업의 설정(SharedPreferences 전부): 값의 종류(int·long·float…)까지 그대로 돌아와야 한다 (#231) */
class BackupPrefsTest {

    @Test
    void 종류별_값이_그대로_돌아온다() throws IOException {
        Map<String, Object> pocketop = new LinkedHashMap<>();
        pocketop.put("phoneTextSize", 14);
        pocketop.put("lastSeen", 1_764_000_000_000L);
        pocketop.put("lineHeight", 1.25f);
        pocketop.put("keepAwake", true);
        pocketop.put("font", "D2Coding \"따옴표\"\n줄");
        pocketop.put("usage", new HashSet<>(List.of("claude", "other")));
        Map<String, Map<String, ?>> all = new LinkedHashMap<>();
        all.put("pocketop", pocketop);
        all.put("moonlight", Map.of("pc.cert", "-----BEGIN CERTIFICATE-----"));

        Map<String, Map<String, Object>> back = BackupPrefs.fromJson(BackupPrefs.toJson(all));

        assertEquals(pocketop, back.get("pocketop"));
        assertEquals(Integer.class, back.get("pocketop").get("phoneTextSize").getClass(), "int 를 long 으로 넣으면 getInt 가 ClassCastException");
        assertEquals(Long.class, back.get("pocketop").get("lastSeen").getClass());
        assertEquals(Float.class, back.get("pocketop").get("lineHeight").getClass());
        assertEquals(Set.of("claude", "other"), back.get("pocketop").get("usage"));
        assertEquals(Map.of("pc.cert", "-----BEGIN CERTIFICATE-----"), back.get("moonlight"));
    }

    @Test
    void 이_폰에서만_풀리는_업데이트_토큰은_담지_않는다() {
        assertFalse(BackupPrefs.included("pocketop-update"), "Keystore 열쇠로 암호화돼 다른 폰·패키지에선 못 푼다 (ADR-0013)");
        assertFalse(BackupPrefs.included(io.github.gjaku1031.pocketop.setup.Guide.PREFS), "권한은 폰마다 다시 받는다 (ADR-0043)");
        assertTrue(BackupPrefs.included("pocketop"));
        assertTrue(BackupPrefs.included("moonlight"));
    }

    @Test
    void 개발자_옵션은_담지_않고_복원해도_이_폰의_것이_남는다() throws IOException {
        String key = PocketopSettings.DEVELOPER;
        assertEquals(Map.of("pocketop", Map.of("phoneTextSize", 14)), BackupPrefs.fromJson(BackupPrefs.toJson(Map.of("pocketop", Map.of(key, true, "phoneTextSize", 14)))));

        // 손으로 지어낸 백업
        Map<String, Object> old = BackupPrefs.fromJson("{\"pocketop\":{\"" + key + "\":{\"b\":true},\"phoneTextSize\":{\"i\":14}}}").get("pocketop");
        assertEquals(Map.of("phoneTextSize", 14), BackupPrefs.replaced("pocketop", old, Map.of("phoneTextSize", 20), false), "켠 적 없는 폰");
        assertEquals(Map.of("phoneTextSize", 14, key, false), BackupPrefs.replaced("pocketop", old, Map.of(key, false), false), "끈 사람");
        assertEquals(Map.of("phoneTextSize", 14, key, true), BackupPrefs.replaced("pocketop", Map.of("phoneTextSize", 14), Map.of(key, true), false), "켠 사람");
        assertEquals(old, BackupPrefs.replaced("moonlight", old, Map.of(), false));
    }

    @Test
    void 설정을_넣는_길은_이_폰의_값을_지키는_곳_하나다() throws IOException {
        String backup = java.nio.file.Files.readString(java.nio.file.Path.of("src/main/java/io/github/gjaku1031/pocketop/backup/Backup.java"));
        assertEquals(1, backup.split("\\.edit\\(\\)", -1).length - 1);
        assertTrue(backup.contains("BackupPrefs.replaced(f.getKey(), f.getValue(), now.getAll(), keepLocked)"));
    }

    @Test
    void 파일_이름으로_쓸_수_없는_설정_이름은_거절() {
        // getSharedPreferences(name) 은 shared_prefs/<name>.xml 을 만든다
        assertThrows(IOException.class, () -> BackupPrefs.fromJson("{\"../pocketop\":{}}"));
        assertThrows(IOException.class, () -> BackupPrefs.fromJson("{\"pocketop\":{\"k\":{\"q\":1}}}"), "모르는 종류");
        assertThrows(IOException.class, () -> BackupPrefs.fromJson("이건 JSON 아님"));
    }

    @Test void 즐겨찾기_타일은_백업에_들고_돌아온다() throws Exception {
        Map<String, Object> pocketop = Map.of("favourites", "[{\"no\":1,\"kind\":\"command\",\"name\":\"a\",\"value\":\"echo \\\"b\\\"\"}]", "homeTiles", "ubuntu,fav:1");
        assertEquals(pocketop, BackupPrefs.replaced("pocketop", BackupPrefs.fromJson(BackupPrefs.toJson(Map.of("pocketop", pocketop))).get("pocketop"), Map.of(), false));
    }

    @Test void 명령으로_시작한_복원은_명령으로_바뀌지_않는_열쇠를_지금_값_그대로_둔다() throws IOException {
        // 무선 디버깅 쓰기를 켜 둔 때의 백업 (리뷰 B1)
        Map<String, Object> old = BackupPrefs.fromJson("{\"pocketop\":{\"wirelessDebugging\":{\"s\":\"on\"},\"phoneTextSize\":{\"i\":14}}}").get("pocketop");
        String w = PocketopSettings.WIRELESS_USE;
        assertEquals(Map.of("phoneTextSize", 14, w, "off"), BackupPrefs.replaced("pocketop", old, Map.of(w, "off"), true), "끈 폰은 끈 채");
        assertEquals(Map.of("phoneTextSize", 14), BackupPrefs.replaced("pocketop", old, Map.of(), true), "값이 없던 폰은 없는 채 (기본값)");
        assertEquals(Map.of("phoneTextSize", 14, w, "on"), BackupPrefs.replaced("pocketop", old, Map.of(w, "off"), false), "폰 화면에서 한 복원은 백업대로");
        for (String k : io.github.gjaku1031.pocketop.settings.CommandLocked.POCKETOP)
            assertEquals(Map.of(k, "지금"), BackupPrefs.replaced("pocketop", Map.of(k, "백업"), Map.of(k, "지금"), true), k);
    }

    @Test void 명령으로_시작한_복원은_꺼진_입력_상주를_켜지_않는다() throws IOException {
        // 켜려면 폰 허용이 필요한 열쇠 (settings.AskToTurnOn): 백업 되돌리기를 허용한 것은 입력 상주를 켜는 허용이 아니다
        Map<String, Object> old = BackupPrefs.fromJson("{\"pocketop\":{\"shellInput\":{\"s\":\"on\"},\"phoneTextSize\":{\"i\":14}}}").get("pocketop");
        String s = PocketopSettings.SHELL_INPUT;
        assertEquals(Map.of("phoneTextSize", 14, s, "on"), BackupPrefs.replaced("pocketop", old, Map.of(), true), "값이 없던 폰은 이미 켜져 있다");
        assertEquals(Map.of("phoneTextSize", 14, s, "off"), BackupPrefs.replaced("pocketop", Map.of("phoneTextSize", 14), Map.of(s, "off"), true), "백업에 열쇠가 빠져 있어도 끈 폰은 끈 채");
        assertEquals(Map.of("phoneTextSize", 14, s, "off"), BackupPrefs.replaced("pocketop", old, Map.of(s, "off"), true), "끈 폰은 끈 채");
        assertEquals(Map.of("phoneTextSize", 14, s, "on"), BackupPrefs.replaced("pocketop", old, Map.of(s, "on"), true), "켠 폰은 켠 채");
        assertEquals(Map.of(s, "off"), BackupPrefs.replaced("pocketop", Map.of(s, "off"), Map.of(s, "on"), true), "끄는 값은 넣는다");
        assertEquals(Map.of("phoneTextSize", 14, s, "on"), BackupPrefs.replaced("pocketop", old, Map.of(s, "off"), false), "폰 화면에서 한 복원은 백업대로");
    }

    @Test void 명령으로_시작한_복원은_꺼진_카메라와_마이크를_켜지_않는다() throws IOException {
        // 기본값이 켜짐인 열쇠: 백업에 켜는 값이 있어도, 열쇠가 빠져(지운 뒤 넣는 복원에서 기본값이 되어도) 켜지 않는다 (보안 리뷰 cmd-more B1)
        String cam = PocketopSettings.CAMERA_FACING, mic = PocketopSettings.MIC_DEVICE;
        Map<String, Object> on = BackupPrefs.fromJson("{\"pocketop\":{\"cameraFacing\":{\"s\":\"front\"},\"phoneTextSize\":{\"i\":14}}}").get("pocketop");
        Map<String, Object> now = Map.of(cam, "off", mic, "mute");
        assertEquals(Map.of("phoneTextSize", 14, cam, "off", mic, "mute"), BackupPrefs.replaced("pocketop", on, now, true), "켜는 값과 빠진 열쇠 모두 지금 값");
        assertEquals(java.util.List.of(cam, mic), BackupPrefs.keptOff("pocketop", on, now, true), "답에 적을 열쇠 (지우고 넣는 복원)");
        assertEquals(java.util.List.of(cam), BackupPrefs.keptOff("pocketop", on, now, false), "얹는 복원에서 빠진 열쇠는 그대로라 적지 않는다");
        assertEquals(Map.of("phoneTextSize", 14, cam, "front"), BackupPrefs.replaced("pocketop", on, Map.of(cam, "back"), true), "켜진 폰은 백업대로 (켜짐 → 켜짐)");
        assertEquals(Map.of(cam, "off"), BackupPrefs.replaced("pocketop", Map.of(cam, "off"), Map.of(cam, "front"), true), "끄는 값은 넣는다");
        assertEquals(Map.of("phoneTextSize", 14, cam, "front"), BackupPrefs.replaced("pocketop", on, now, false), "폰 화면에서 한 복원은 백업대로");
    }
}
