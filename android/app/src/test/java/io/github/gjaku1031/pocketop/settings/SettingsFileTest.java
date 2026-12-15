package io.github.gjaku1031.pocketop.settings;

import io.github.gjaku1031.pocketop.failure.ShownFailure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

/** 설정 내보내기·가져오기 파일 (#229) */
class SettingsFileTest {
    @Test
    void 값의_꼴을_그대로_옮기고_다른_저장소는_담지_않는다() throws Exception {
        Map<String, Object> pocketop = new LinkedHashMap<>();
        pocketop.put("phoneTextSize", 30);
        pocketop.put("lineHeight", 1.25f);
        pocketop.put("machines", "[{\"name\":\"dev\"}]");
        pocketop.put("flag", true);
        pocketop.put("big", 1L << 40);
        pocketop.put("sidebarFolded", Set.of("a", "b"));
        Map<String, Map<String, ?>> stores = new LinkedHashMap<>();
        stores.put("pocketop", pocketop);
        stores.put("pocketop-update", Map.of("token", "비밀"));

        String text = SettingsFile.encode(stores);
        assertFalse(text.contains("비밀"), "업데이트 토큰 저장소는 담지 않는다");
        Map<String, Map<String, Object>> back = SettingsFile.decode(text);
        assertEquals(pocketop, back.get("pocketop"));
        assertFalse(back.containsKey("pocketop-update"));
    }

    @Test
    void 다른_파일이나_더_새_판은_거절한다() {
        assertThrows(ShownFailure.class, () -> SettingsFile.decode("{깨짐"));
        assertThrows(ShownFailure.class, () -> SettingsFile.decode("{\"format\":\"x\"}"));
        ShownFailure e = assertThrows(ShownFailure.class,
                () -> SettingsFile.decode("{\"format\":\"pocketop-settings\",\"version\":99}"));
        assertTrue(e.getMessage().contains("더 새"));
    }

    private static Map<String, Map<String, Object>> pocketop(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        Map<String, Map<String, Object>> out = new LinkedHashMap<>();
        out.put("pocketop", m);
        return out;
    }

    @Test
    void 가져오기는_꼴과_값이_맞는_것만_받는다() {
        // 꼴이 다른 값을 넣으면 앱이 읽을 때마다 ClassCastException (#229 리뷰)
        Map<String, Map<String, Object>> file = pocketop(
                PocketopSettings.PHONE_TEXT_SIZE, 30,         // 맞음 (정수 슬라이더)
                PocketopSettings.LINE_HEIGHT, "1.2",          // 꼴이 다름 (실수여야)
                PocketopSettings.MOUSE_SPEED, 99f,            // 범위 밖
                PocketopSettings.CURSOR_SHAPE, "bar",         // 고를 값
                PocketopSettings.KEEP_AWAKE, "maybe",         // 고를 값이 아님
                PocketopSettings.TERM_THEMES, Set.of("x"),    // ITEMS 밖 키의 꼴이 다름 (글이어야)
                PocketopSettings.TERM_THEME, "mocha",         // ITEMS 밖 꼴 (글)
                "audioTarget", "hdmi",
                "누구도모름", "x",                         // 규칙도 지금 값도 모름
                "지금있음", 5);                            // 규칙은 모르지만 지금 정수로 저장돼 있음
        Map<String, Map<String, ?>> current = new LinkedHashMap<>();
        current.put("pocketop", Map.of("지금있음", 1));
        SettingsFile.Checked c = SettingsFile.check(file, current, PocketopSettings.IMPORT_RULE);
        assertEquals(Set.of(PocketopSettings.PHONE_TEXT_SIZE, PocketopSettings.CURSOR_SHAPE, PocketopSettings.TERM_THEME, "audioTarget", "지금있음"),
                c.accepted.get("pocketop").keySet());
        assertEquals(5, c.rejected.size(), c.rejected.toString());
    }

    @Test
    void 옛_설정_파일의_모니터_글자_크기는_말없이_건너뛴다() {
        // #412 ②·ADR-0031 결정 9: textSize(모니터 터미널)는 없앴다. 저장소에 남은 값만 처음 실행 때 phoneTextSize 로 옮긴다 (PocketopSettings.migrateTextSize)
        SettingsFile.Checked c = SettingsFile.check(pocketop("textSize", 28, PocketopSettings.PHONE_TEXT_SIZE, 20), new LinkedHashMap<>(), PocketopSettings.IMPORT_RULE);
        assertEquals(Set.of(PocketopSettings.PHONE_TEXT_SIZE), c.accepted.get("pocketop").keySet());
        assertTrue(c.rejected.isEmpty(), "버린 것으로 알리지 않는다 (없앤 키)");
        assertTrue(PocketopSettings.RETIRED.contains("textSize"));
    }

    @Test
    void 웹캠_카메라_방향은_고를_값만_받고_기본은_전면_가로() {
        // #420: 옛 백업에는 이 키가 없다 → 가져오기가 지금 값을 지워 기본값(전면·가로)이 된다 (SettingsTransfer.apply)
        PocketopSettings.Choice f = (PocketopSettings.Choice) PocketopSettings.item(PocketopSettings.CAMERA_FACING);
        PocketopSettings.Choice o = (PocketopSettings.Choice) PocketopSettings.item(PocketopSettings.CAMERA_ORIENTATION);
        assertEquals("front", f.def);
        assertEquals("landscape", o.def);
        assertEquals("cameraFacing", PocketopSettings.CAMERA_FACING, "카메라 워커가 읽는 키 이름");
        assertEquals("cameraOrientation", PocketopSettings.CAMERA_ORIENTATION);
        Map<String, Map<String, Object>> file = new LinkedHashMap<>();
        Map<String, Object> pocketop = new LinkedHashMap<>();
        pocketop.put(PocketopSettings.CAMERA_FACING, "back");
        pocketop.put(PocketopSettings.CAMERA_ORIENTATION, "sideways");
        file.put("pocketop", pocketop);
        SettingsFile.Checked c = SettingsFile.check(file, new LinkedHashMap<>(), PocketopSettings.IMPORT_RULE);
        assertEquals(Map.of(PocketopSettings.CAMERA_FACING, "back"), c.accepted.get("pocketop"));
        assertEquals(1, c.rejected.size(), c.rejected.toString());
        assertEquals("portrait", o.pick("세로 720×1280"));
    }

    @Test
    void 카메라_마이크_고르기_열쇠는_꼴만_보고_받는다() {
        // #420 고르기: cameraFacing 은 키 이름 그대로 카메라 열쇠(렌즈·USB 포함)를, micDevice 는 장치 열쇠를 받는다.
        // 옛 백업의 front·back 은 그대로 같은 뜻 (옮길 것이 없다)
        Map<String, Map<String, Object>> file = new LinkedHashMap<>();
        Map<String, Object> pocketop = new LinkedHashMap<>();
        pocketop.put(PocketopSettings.CAMERA_FACING, "back:ultrawide");
        pocketop.put(PocketopSettings.MIC_DEVICE, "7:Galaxy Buds2 Pro");
        file.put("pocketop", pocketop);
        SettingsFile.Checked c = SettingsFile.check(file, new LinkedHashMap<>(), PocketopSettings.IMPORT_RULE);
        assertEquals(pocketop, c.accepted.get("pocketop"));
        pocketop.put(PocketopSettings.CAMERA_FACING, "selfie");
        pocketop.put(PocketopSettings.MIC_DEVICE, "buds");
        c = SettingsFile.check(file, new LinkedHashMap<>(), PocketopSettings.IMPORT_RULE);
        assertEquals(2, c.rejected.size(), c.rejected.toString());
        PocketopSettings.Choice m = (PocketopSettings.Choice) PocketopSettings.item(PocketopSettings.MIC_DEVICE);
        assertEquals("builtin", m.def);
        assertEquals("mute", m.pick("무음"));
        assertEquals("off", ((PocketopSettings.Choice) PocketopSettings.item(PocketopSettings.CAMERA_FACING)).pick("끄기"));
    }

    @Test
    void 없앤_설정_키는_말없이_건너뛴다() {
        // #256: 커서 예측(cursorPredict)을 뺐다. #284: Pocketop 의 폰 밝기(panelBrightness)·폰 화면 보호기(screensaver)를 뺐다.
        // #337: 모니터 사이드바(너비·접은 줄·USAGE 제공자 순서)를 뺐다.
        // 옛 Pocketop 이 내보낸 파일에 남아 있어도 가져오지 않고 버린 것으로 알리지도 않는다
        Map<String, Map<String, Object>> in = new java.util.LinkedHashMap<>();
        Map<String, Object> pocketop = new java.util.LinkedHashMap<>();
        pocketop.put("cursorPredict", "on");
        pocketop.put("panelBrightness", 0.3f);
        pocketop.put("screensaver", "30");
        pocketop.put("sidebarWidth", 440);
        pocketop.put("sidebarFolded", Set.of("s0"));
        pocketop.put("usageProviders", "claude,-other");
        pocketop.put(PocketopSettings.KEEP_AWAKE, "off");
        in.put("pocketop", pocketop);
        // 옛 값이 저장소에 아직 남아 있어도 (꼴을 그것에서 따오지 않는다)
        Map<String, Map<String, Object>> now = Map.of("pocketop", Map.of("cursorPredict", "on"));

        SettingsFile.Checked c = SettingsFile.check(in, now, PocketopSettings.IMPORT_RULE);

        assertEquals(Map.of(PocketopSettings.KEEP_AWAKE, "off"), c.accepted.get("pocketop"));
        assertTrue(c.rejected.isEmpty(), c.rejected.toString());
    }

    @Test
    void 문라이트는_화질_키와_읽히는_PC_기록만_받고_기기_ID_는_옮기지_않는다() {
        Map<String, Object> moon = new LinkedHashMap<>();
        moon.put("set.res", "1920x1080");
        moon.put("set.fps", "엉뚱");
        moon.put("set.pcCursorHidden", "uuid");
        moon.put("pc", "깨짐");
        Map<String, Map<String, Object>> file = new LinkedHashMap<>();
        file.put("moonlight", moon);
        SettingsFile.Checked c = SettingsFile.check(file, new LinkedHashMap<>(), PocketopSettings.IMPORT_RULE);
        assertEquals(Set.of("set.res"), c.accepted.get("moonlight").keySet());

        Map<String, Map<String, ?>> stores = new LinkedHashMap<>();
        stores.put("moonlight", Map.of("uniqueId", "abc", "set.res", "1280x720"));
        assertFalse(SettingsFile.encode(stores).contains("abc"));
        assertTrue(SettingsFile.deviceOnly("moonlight", "uniqueId"));
    }

    @Test
    void 파일로는_개발자_옵션을_켤_수_없다() {
        Map<String, Map<String, Object>> file = new LinkedHashMap<>();
        file.put("pocketop", new LinkedHashMap<>(Map.of(PocketopSettings.DEVELOPER, true, PocketopSettings.CRASH_REPORTS, true, PocketopSettings.LANGUAGE, "en")));
        Map<String, Map<String, ?>> now = new LinkedHashMap<>();
        now.put("pocketop", Map.of(PocketopSettings.DEVELOPER, false));
        assertEquals(Map.of(PocketopSettings.LANGUAGE, "en"), SettingsFile.check(file, now, PocketopSettings.IMPORT_RULE).accepted.get("pocketop"));
        assertFalse(SettingsFile.encode(now).contains(PocketopSettings.DEVELOPER));
    }

    @Test
    void 파일로는_서버의_에이전트를_켤_수_없다() {
        Map<String, Map<String, Object>> file = new LinkedHashMap<>();
        file.put("pocketop", new LinkedHashMap<>(Map.of(PocketopSettings.SERVER_AGENTS, true, PocketopSettings.LANGUAGE, "en")));
        Map<String, Map<String, ?>> now = new LinkedHashMap<>();
        now.put("pocketop", Map.of(PocketopSettings.SERVER_AGENTS, false));   // 켰다 끈 폰: 값의 꼴이 이미 있다
        assertEquals(Map.of(PocketopSettings.LANGUAGE, "en"), SettingsFile.check(file, now, PocketopSettings.IMPORT_RULE).accepted.get("pocketop"));
        assertTrue(SettingsFile.deviceOnly("pocketop", PocketopSettings.SERVER_AGENTS));
        Map<String, Map<String, ?>> on = new LinkedHashMap<>();
        on.put("pocketop", Map.of(PocketopSettings.SERVER_AGENTS, true));
        assertFalse(SettingsFile.encode(on).contains(PocketopSettings.SERVER_AGENTS));
    }

    @Test
    void 타일의_자리도_옮기고_꼴이_틀리면_버린다() {
        for (HomeSlots.Area a : HomeSlots.Area.values()) {
            String moved = HomeSlots.of(a, "").move(a.when(true) == HomeSlots.Area.HOME ? "ubuntu" : "mouse", 3).save();
            assertEquals(Map.of(a.key, moved),
                    SettingsFile.check(pocketop(a.key, moved), new LinkedHashMap<>(), PocketopSettings.IMPORT_RULE).accepted.get("pocketop"));
            assertFalse(SettingsFile.check(pocketop(a.key, "a,a"), new LinkedHashMap<>(), PocketopSettings.IMPORT_RULE)
                    .accepted.getOrDefault("pocketop", Map.of()).containsKey(a.key));
        }
    }

    @Test
    void 테마만_바꾸는_값은_옮기지_않는다() {
        Map<String, Object> m = Map.of(PocketopSettings.PHONE_COLOR, "#ececec", PocketopSettings.THEME, "{}", PocketopSettings.PHONE_COLORS, "card=#ffffff", PocketopSettings.PHONE_FONT, "mono",
                PocketopSettings.PHONE_WALLPAPER, "x.png");
        SettingsFile.Checked c = SettingsFile.check(Map.of("pocketop", m), new LinkedHashMap<>(), PocketopSettings.IMPORT_RULE);
        assertEquals(Map.of(PocketopSettings.PHONE_COLOR, "#ececec"), c.accepted.get("pocketop"));
        c = SettingsFile.check(Map.of("pocketop", Map.of(PocketopSettings.PHONE_COLOR, "#ecec")), new LinkedHashMap<>(), PocketopSettings.IMPORT_RULE);
        assertEquals(1, c.rejected.size());
        for (String key : new String[] {PocketopSettings.THEME, PocketopSettings.PHONE_COLORS, PocketopSettings.PHONE_FONT, PocketopSettings.PHONE_WALLPAPER, PocketopSettings.PHONE_WALLPAPERS}) assertTrue(SettingsFile.deviceOnly("pocketop", key));
    }

    @Test
    void 즐겨찾기_타일은_설정_파일로_오가지_않는다() {
        // 명령을 담는다: 게스트의 프로그램도 부르는 MCP settings_import 로 만들 수 있으면 안 된다 (#157, ADR-0058)
        String tiles = "[{\"no\":1,\"kind\":\"command\",\"name\":\"a\",\"value\":\"ls\"}]";
        SettingsFile.Checked c = SettingsFile.check(pocketop(PocketopSettings.FAVOURITES, tiles), new LinkedHashMap<>(), PocketopSettings.IMPORT_RULE);
        assertTrue(c.accepted.getOrDefault("pocketop", Map.of()).isEmpty());
        Map<String, Map<String, ?>> now = new LinkedHashMap<>();
        now.put("pocketop", Map.of(PocketopSettings.FAVOURITES, tiles));
        assertFalse(SettingsFile.encode(now).contains(PocketopSettings.FAVOURITES));
        assertTrue(SettingsFile.deviceOnly("pocketop", PocketopSettings.FAVOURITES), "가져올 때 지금 것을 지우지도 않는다");
    }

    @Test void 클립보드_기록은_파일로_켜지_못하고_검색창의_값은_꼴을_본다() {
        assertTrue(SettingsFile.deviceOnly("pocketop", PocketopSettings.CLIP_HISTORY));
        Map<String, Object> bad = Map.of(PocketopSettings.SEARCH_KEY, "a", PocketopSettings.SEARCH_BOX, "maybe", PocketopSettings.SEARCH_FIND, "apps;rm");
        Map<String, Object> good = Map.of(PocketopSettings.SEARCH_KEY, "Alt+Space", PocketopSettings.SEARCH_BOX, "off", PocketopSettings.SEARCH_FIND, "apps windows calc");
        bad.forEach((k, v) -> assertFalse(PocketopSettings.IMPORT_RULE.valid("pocketop", k, v), k));
        good.forEach((k, v) -> assertTrue(PocketopSettings.IMPORT_RULE.valid("pocketop", k, v), k));
    }
}
