package io.github.gjaku1031.pocketop.settings;

import android.content.Context;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * 설정 반영 표 (#459, 용어집): 설정 키마다 값이 바뀌면 할 일을 한 표로. 설정을 바꾸는 길(MCP {@code settings_*}, 폰 화면 타일,
 * 디버그 {@code mic use}·{@code camera use})은 값을 저장한 뒤 모두 {@link #changed} 를 부른다.
 * 프로세스에 하나 ({@link #of}). 메인 스레드에서 부른다.
 */
public final class SettingEffects {
    /** 화면 없이 하는 일이 닿는 곳 (진짜는 PocketopApp: 서비스·기준 화면·경주·마이크·카메라). 각자 저장된 값을 읽는다 */
    public interface Apps {
        void keepAwake();
        void pacesetter();
        void monitorHz();
        void mic();
        void camera();
        void language();
        void developer();
        void wirelessUse();
        /** 다른 앱을 열어도 모니터로 (#85): 입력 상주를 띄우거나 내린다 */
        void shellInput();
        void updateChannel();
        /** 크래시 자동 보고 (#23): 끄면 폰에 남은 것을 지운다 */
        void crashReports();
        /** 게임 스트리밍을 깔거나 지웠다 (#41): 꺼졌으면 하던 스트리밍을 멈춘다 */
        void gameStreaming();
        /** 클립보드 기록 (#160): 꺼졌거나 검색창을 쓰지 않게 되면 담은 것을 바로 비운다 */
        void clipHistory();
        /** 서버의 에이전트가 Pocketop 쓰기 (#210): 끄면 서버에서 온 MCP 연결을 바로 끊는다 */
        void serverAgents();
    }

    /** 화면(PocketopActivity)이 떠 있으면 하는 일. 각자 저장된 값을 읽는다 */
    public interface Screen {
        void phoneTextSize();
        void spacing();
        void cursorScale();
        void mouseSpeed();
        void termFont();
        void hangulFont();
        void look();
        void hangulToggle();
        /** 폰 화면의 색·글꼴·배경 그림 */
        void pocketopLook();
        void language();
        /** 모니터에서도 알림 받기 (#19): 끄면 떠 있는 모니터 모달과 구석 알림을 닫고, 켜면 기다리는 요청을 띄운다 */
        void monitorNotices();
        /** 키보드 배열 (#30): 다시 정해 게스트 데스크탑에 알린다. 화면이 없으면 데스크탑도 없어 다음에 뜰 때 읽는다 */
        void keyboardLayout();
        /** 검색창 (#160): 여는 키를 다시 읽는다. 쓰지 않게 되었으면 열린 것을 닫는다 */
        void search();
    }

    /**
     * 표 한 줄: 화면 없이 할 일(화면이 있어도 늘 한다), 화면이 있으면 더 할 일. 둘 다 없을 수도 있다.
     * 예전엔 '화면이 있을 때'·'없을 때' 두 벌이 따로 같은 일을 적어 어긋났다 (화면이 없을 때 cameraOrientation 이 빠짐)
     */
    private static final class Row {
        final Consumer<Apps> app;
        final Consumer<Screen> screen;
        Row(Consumer<Apps> app, Consumer<Screen> screen) { this.app = app; this.screen = screen; }
    }

    private static final Map<String, Row> TABLE = new LinkedHashMap<>();

    private static void row(String key, Consumer<Apps> app, Consumer<Screen> screen) { TABLE.put(key, new Row(app, screen)); }

    static {
        //  키                                  화면 없이 할 일        화면이 있으면 할 일
        row(PocketopSettings.PHONE_TEXT_SIZE,     null,                  Screen::phoneTextSize);
        row(PocketopSettings.LINE_HEIGHT,         null,                  Screen::spacing);
        row(PocketopSettings.CELL_WIDTH,          null,                  Screen::spacing);
        row(PocketopSettings.CURSOR_SCALE,        null,                  Screen::cursorScale);
        row(PocketopSettings.MOUSE_SPEED,         null,                  Screen::mouseSpeed);
        row(PocketopSettings.TERM_FONT,           null,                  Screen::termFont);
        row(PocketopSettings.HANGUL_FONT,         null,                  Screen::hangulFont);
        row(PocketopSettings.CURSOR_SHAPE,        null,                  Screen::look);
        row(PocketopSettings.CURSOR_BLINK,        null,                  Screen::look);
        row(PocketopSettings.TERM_THEME,          null,                  Screen::look);
        row(PocketopSettings.HANGUL_TOGGLE,       null,                  Screen::hangulToggle);
        row(PocketopSettings.KEEP_AWAKE,          Apps::keepAwake,       null);
        row(PocketopSettings.PACESETTER,          Apps::pacesetter,      null);
        row(PocketopSettings.MONITOR_HZ,          Apps::monitorHz,       null);
        row(PocketopSettings.MONITOR_NOTICES,     null,                  Screen::monitorNotices);
        row(PocketopSettings.KEYBOARD_LAYOUT,     null,                  Screen::keyboardLayout);
        row(PocketopSettings.MIC_DEVICE,          Apps::mic,             null);
        row(PocketopSettings.CAMERA_FACING,       Apps::camera,          null);
        row(PocketopSettings.CAMERA_ORIENTATION,  Apps::camera,          null);
        row(PocketopSettings.PHONE_COLOR,          null,                  Screen::pocketopLook);
        row(PocketopSettings.PHONE_COLORS,         null,                  Screen::pocketopLook);
        row(PocketopSettings.PHONE_FONT,           null,                  Screen::pocketopLook);
        row(PocketopSettings.PHONE_WALLPAPER,      null,                  Screen::pocketopLook);
        row(PocketopSettings.LANGUAGE,            Apps::language,        Screen::language);
        row(PocketopSettings.DEVELOPER,           Apps::developer,       null);
        row(PocketopSettings.SERVER_AGENTS,       Apps::serverAgents,    null);
        row(PocketopSettings.WIRELESS_USE,        Apps::wirelessUse,     null);
        row(PocketopSettings.SHELL_INPUT,         Apps::shellInput,      null);
        row(PocketopSettings.CRASH_REPORTS,       Apps::crashReports,    null);
        row(PocketopSettings.UPDATE_CHANNEL,      Apps::updateChannel,   null);
        row(PocketopSettings.AUTO_START,          null,                  null);   // 폰을 켤 때·감시 작업이 돌 때 읽는다
        row(PocketopSettings.HOME_TILES,          null,                  null);
        row(PocketopSettings.DESKTOP_PAGE_TILES,  null,                  null);
        row(PocketopSettings.HOME_TILES_WIDE,     null,                  null);
        row(PocketopSettings.DESKTOP_PAGE_TILES_WIDE, null,              null);
        row(PocketopSettings.FAVOURITES,          null,                  null);
        row(PocketopSettings.TILE_ICONS,          null,                  null);
        row(PocketopSettings.SIDE_COLUMN,         null,                  null);
        row(PocketopSettings.EXTENSION_ASKS,      null,                  null);   // 확장이 부탁할 때 읽는다
        row(PocketopSettings.EXTENSIONS_BLOCKED,  null,                  null);
        row(PocketopSettings.EXTENSIONS_MUTED,    null,                  null);
        row(PocketopSettings.EXTENSION_TARGETS_MUTED, null,              null);
        row(PocketopSettings.WIDGETS,             null,                  null);
        row(PocketopSettings.WIDGET_PRESETS,      null,                  null);
        row(PocketopSettings.GAME_STREAMING,      Apps::gameStreaming,   null);
        row(PocketopSettings.SEARCH_BOX,          Apps::clipHistory,     Screen::search);
        row(PocketopSettings.SEARCH_KEY,          null,                  Screen::search);
        row(PocketopSettings.SEARCH_FIND,         null,                  null);   // 검색창을 열 때 읽는다
        row(PocketopSettings.CLIP_HISTORY,        Apps::clipHistory,     null);
        row(PocketopSettings.THEME,               null,                  null);
        row(PocketopSettings.PHONE_WALLPAPERS,     null,                  null);
        // 폰 화면(타일 자리·위젯·부제·설정 화면)은 표가 아니라 듣는 쪽({@link #addObserver}, 폰 화면 상태 모으기 #485)이 다시 그린다
    }

    /** 표에 줄이 있는 키 */
    public static Set<String> keys() { return Collections.unmodifiableSet(TABLE.keySet()); }

    /** 프로세스에 하나인 표 ({@code PocketopApp}) */
    public static SettingEffects of(Context c) { return ((io.github.gjaku1031.pocketop.PocketopApp) c.getApplicationContext()).settingEffects(); }

    private final Apps apps;
    /** 떠 있는 화면 (없으면 null) */
    private Screen screen;
    /** 바뀐 키를 듣는 쪽 (폰 화면 상태 모으기, 폰 화면이 보이는 동안만 #485). 부르는 곳은 모두 메인 스레드다 (MCP 는 onMainRun 으로 넘겨 부른다) */
    private final java.util.List<Consumer<String>> observers = new java.util.concurrent.CopyOnWriteArrayList<>();

    public SettingEffects(Apps apps) { this.apps = apps; }

    /** 화면이 떴다: 그 화면의 할 일을 표에 붙인다 */
    public void attach(Screen s) { screen = s; }

    /** 화면이 내려간다: 그 화면이 붙어 있으면 뗀다 (새 화면이 먼저 붙었으면 그대로) */
    public void detach(Screen s) { if (screen == s) screen = null; }

    /** 표에 줄이 있는 키가 바뀌면 그 키로 o 를 부른다 (할 일을 한 뒤) */
    public void addObserver(Consumer<String> o) { observers.add(o); }

    public void removeObserver(Consumer<String> o) { observers.remove(o); }

    /** 저장된 값이 바뀌었다: 화면 없이 할 일을 하고, 화면이 떠 있으면 화면 할 일도, 그 뒤 듣는 쪽에 알린다. 모르는 키면 아무 일 없다 */
    public void changed(String key) {
        Row r = TABLE.get(key);
        if (r == null) return;
        if (r.app != null) r.app.accept(apps);
        Screen s = screen;
        if (s != null && r.screen != null) r.screen.accept(s);
        for (Consumer<String> o : observers) o.accept(key);
    }
}
