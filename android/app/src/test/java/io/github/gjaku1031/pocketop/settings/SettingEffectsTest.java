package io.github.gjaku1031.pocketop.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** 설정 반영 표 (#459): 설정 키마다 '화면 없이 할 일 / 화면이 있으면 할 일' */
class SettingEffectsTest {
    private final List<String> did = new ArrayList<>();

    private final SettingEffects.Apps apps = new SettingEffects.Apps() {
        @Override public void keepAwake() { did.add("keepAwake"); }
        @Override public void pacesetter() { did.add("pacesetter"); }
        @Override public void monitorHz() { did.add("monitorHz"); }
        @Override public void mic() { did.add("mic"); }
        @Override public void camera() { did.add("camera"); }
        @Override public void language() { did.add("language"); }
        @Override public void developer() { did.add("developer"); }
        @Override public void crashReports() { did.add("crashReports"); }
        @Override public void updateChannel() { did.add("updateChannel"); }
        @Override public void wirelessUse() { did.add("wirelessUse"); }
        @Override public void shellInput() { did.add("shellInput"); }
        @Override public void gameStreaming() { did.add("gameStreaming"); }
        @Override public void clipHistory() { did.add("clipHistory"); }
        @Override public void serverAgents() { did.add("serverAgents"); }
    };

    private final SettingEffects.Screen screen = new SettingEffects.Screen() {
        @Override public void phoneTextSize() { did.add("화면:phoneTextSize"); }
        @Override public void spacing() { did.add("화면:spacing"); }
        @Override public void cursorScale() { did.add("화면:cursorScale"); }
        @Override public void mouseSpeed() { did.add("화면:mouseSpeed"); }
        @Override public void termFont() { did.add("화면:termFont"); }
        @Override public void hangulFont() { did.add("화면:hangulFont"); }
        @Override public void look() { did.add("화면:look"); }
        @Override public void hangulToggle() { did.add("화면:hangulToggle"); }
        @Override public void pocketopLook() { did.add("화면:pocketopLook"); }
        @Override public void language() { did.add("화면:language"); }
        @Override public void monitorNotices() { did.add("화면:monitorNotices"); }
        @Override public void keyboardLayout() { did.add("화면:keyboardLayout"); }
        @Override public void search() { did.add("화면:search"); }
    };

    @Test void 화면이_없어도_카메라_방향을_바꾸면_찍는_쪽에_반영한다() {
        // 예전엔 화면이 없을 때의 갈래(PocketopMcp)에 cameraOrientation 이 빠져, MCP 로 방향을 바꾸면 찍는 중에 반영되지 않았다
        SettingEffects e = new SettingEffects(apps);
        e.changed(PocketopSettings.CAMERA_ORIENTATION);
        assertEquals(List.of("camera"), did);
    }

    @Test void 화면이_있으면_화면_할_일도() {
        SettingEffects e = new SettingEffects(apps);
        e.attach(screen);
        e.changed(PocketopSettings.CAMERA_ORIENTATION);
        assertEquals(List.of("camera"), did, "폰 화면 타일은 화면 할 일이 아니다: 듣는 쪽(폰 화면 상태 모으기)이 다시 그린다");
        did.clear();
        e.changed(PocketopSettings.PHONE_TEXT_SIZE);
        assertEquals(List.of("화면:phoneTextSize"), did);
        did.clear();
        e.detach(screen);
        e.changed(PocketopSettings.PHONE_TEXT_SIZE);
        assertEquals(List.of(), did, "화면이 내려가면 화면 할 일은 다음 화면이 설정을 읽으며 한다");
    }

    @Test void 바뀐_키는_할_일을_한_뒤_듣는_쪽에() {
        // 폰 화면 상태 모으기(#485)가 붙는다: 마이크·카메라 타일 부제, 모니터 정보의 폰 터미널 글자 크기. 화면이 없어도 듣는다
        SettingEffects e = new SettingEffects(apps);
        java.util.function.Consumer<String> pocketop = k -> did.add("바뀜:" + k);
        e.addObserver(pocketop);
        e.changed(PocketopSettings.MIC_DEVICE);
        assertEquals(List.of("mic", "바뀜:" + PocketopSettings.MIC_DEVICE), did, "쓰는 중이면 바꾼 뒤에 (머리줄의 '고른 마이크 없음' 이 새 값)");
        did.clear();
        e.changed("없는키");
        assertEquals(List.of(), did, "표에 없는 키는 아무 일 없다");
        e.removeObserver(pocketop);
        e.changed(PocketopSettings.PHONE_TEXT_SIZE);
        assertEquals(List.of(), did);
    }

    @Test void 다른_앱을_열어도_모니터로는_화면이_없어도_반영한다() {
        // 설정 화면·MCP·디버그가 모두 이 표를 지난다 (#85)
        new SettingEffects(apps).changed(PocketopSettings.SHELL_INPUT);
        assertEquals(List.of("shellInput"), did);
    }

    @Test void 떼는_화면이_다른_화면이면_그대로() {
        // 새 Activity 가 먼저 붙고 옛 Activity 가 나중에 내려가도 새 화면이 남는다
        SettingEffects e = new SettingEffects(apps);
        e.attach(screen);
        e.detach(new SettingEffects.Screen() {
            @Override public void phoneTextSize() { } @Override public void spacing() { } @Override public void cursorScale() { }
            @Override public void mouseSpeed() { } @Override public void termFont() { } @Override public void hangulFont() { }
            @Override public void look() { } @Override public void hangulToggle() { }
            @Override public void pocketopLook() { } @Override public void language() { } @Override public void monitorNotices() { } @Override public void keyboardLayout() { } @Override public void search() { }
        });
        e.changed(PocketopSettings.MOUSE_SPEED);
        assertEquals(List.of("화면:mouseSpeed"), did);
    }

    @Test void 표에_모든_설정_키의_줄이_있다() {
        // MCP 가 바꿀 수 있는 키 = ITEMS + 테마 (mcp.SettingsCommands.keys)
        List<String> missing = new ArrayList<>();
        for (PocketopSettings.Item i : PocketopSettings.ITEMS) if (!SettingEffects.keys().contains(i.key)) missing.add(i.key);
        if (!SettingEffects.keys().contains(PocketopSettings.TERM_THEME)) missing.add(PocketopSettings.TERM_THEME);
        assertEquals(List.of(), missing);
        for (String k : SettingEffects.keys()) {
            if (List.of(PocketopSettings.AUTO_START, PocketopSettings.HOME_TILES, PocketopSettings.DESKTOP_PAGE_TILES, PocketopSettings.HOME_TILES_WIDE, PocketopSettings.DESKTOP_PAGE_TILES_WIDE, PocketopSettings.FAVOURITES, PocketopSettings.TILE_ICONS, PocketopSettings.SIDE_COLUMN, PocketopSettings.SEARCH_FIND, PocketopSettings.EXTENSION_ASKS, PocketopSettings.EXTENSIONS_BLOCKED, PocketopSettings.EXTENSIONS_MUTED, PocketopSettings.EXTENSION_TARGETS_MUTED, PocketopSettings.WIDGETS, PocketopSettings.WIDGET_PRESETS, PocketopSettings.THEME, PocketopSettings.PHONE_WALLPAPERS).contains(k)) continue;   // 바꿀 때 할 일이 없다: 폰을 켤 때, 듣는 쪽(폰 화면)이 다시 그릴 때 읽는다
            did.clear();
            SettingEffects e = new SettingEffects(apps);
            e.attach(screen);
            e.changed(k);
            assertTrue(!did.isEmpty(), k + ": 표의 줄은 할 일이 하나는 있다");
        }
    }
}
