package io.github.gjaku1031.pocketop.settings;

import android.content.Context;
import android.content.SharedPreferences;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.extension.MutedTargets;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.ui.PocketopColors;
import io.github.gjaku1031.pocketop.ui.PocketopLook;
import io.github.gjaku1031.pocketop.ui.Palette;
import io.github.gjaku1031.pocketop.widget.WidgetLayout;

import java.io.File;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Pocketop 설정. 슬라이더·선택 항목은 ITEMS 에 등록한다. 값은 설정 화면과 MCP 가 같은 명령 {@code settings_*} 로 바꾼다 (ADR-0035).
 * 설정 화면에 보일 항목은 {@code SettingsPage} 가 고른다.
 * 새 설정 추가: 키 상수 + ITEMS 에 Slider/Choice 한 줄 + 설정 반영 표({@link SettingEffects})에 할 일 한 줄 (화면 없이 / 화면이 있으면, #459).
 * 값을 바꾸는 길(MCP·폰 타일·디버그)은 저장한 뒤 {@link SettingEffects#changed} 를 부른다.
 * 그 꼴에 맞지 않는 설정(예: MACHINES 의 머신 목록)은 전용 읽기·쓰기 메서드를 둔다.
 */
public final class PocketopSettings {
    public static final String CURSOR_SCALE = "cursorScale", MOUSE_SPEED = "mouseSpeed",
            ENGINE = "engine", LINE_HEIGHT = "lineHeight", CELL_WIDTH = "cellWidth",
            KEEP_AWAKE = "keepAwake",
            /** 터미널 기본 커서 모양 "block"·"bar"·"underline" 과 깜박임 (#229) */
            CURSOR_SHAPE = "cursorShape", CURSOR_BLINK = "cursorBlink",
            /** 한/영 바꾸기 키 ({@code input.HangulInput.ToggleKey}, "auto" = 폰 언어로, #229) */
            HANGUL_TOGGLE = "hangulToggle",
            /** 터미널 글꼴 "openmono"(예전 "meslo" 는 PocketopActivity.loadTypeface 가 옮김)·"d2coding"·"mono"(시스템 고정폭)·"file"(filesDir/font.ttf) 과 한글 글꼴 ({@code ui.Fonts.Hangul} 이름 소문자) (#229) */
            TERM_FONT = "termFont", HANGUL_FONT = "hangulFont";
    /**
     * 모니터를 꽂을 때마다 기준 화면을 모니터로 거는지 "on"/"off" (#242, 기본 켬, ADR-0025). ITEMS 의 선택 항목.
     * 페어링·상태는 설정의 연결과 권한과 MCP 로, 모니터가 아니면 폰 머리줄이 알린다 (#303). 페어링 여부·포트는 기기 것이라 이 저장소가 아니라 {@code pocketop-pacesetter} 에 둔다 (내보내지 않는다)
     */
    public static final String PACESETTER = "pacesetter";
    /**
     * 모니터에서도 알림 받기 "on"/"off" (#19, 기본 켬, 결정 41): 켜면 기다리는 요청이 모니터 모달로, 잠깐 알림이 모니터 구석에도 뜬다.
     * 끄면 폰에만 뜬다. ITEMS 의 선택 항목
     */
    public static final String MONITOR_NOTICES = "monitorNotices";
    /**
     * 게스트 데스크탑이 키를 푸는 키보드 배열 (#30, 결정 73·91): "auto"(기본, 안드로이드의 물리 키보드 배열을 따름. 읽지 못하는 폰에서는
     * 미국 배열)나 {@code input.KeyboardLayout} 의 값. 고른 값이 늘 먼저다. ITEMS 의 선택 항목
     */
    public static final String KEYBOARD_LAYOUT = "keyboardLayout";
    /**
     * 모니터 주사율: 정수 Hz 글 "60"·"120"·"144" 또는 커스텀({@value #MONITOR_HZ_MIN}~{@value #MONITOR_HZ_MAX} 정수) (#270·#389, 기본 120,
     * ADR-0030 개정). 60 이 아니면 모니터를 꽂는 순간 연결 순간 경주로 그 주사율의 모드를 건다 (셸 uid 의 상주, 무선 디버깅이 켜져 있어야
     * 한다). 모니터가 그 주사율(±1Hz)의 모드를 내놓지 않으면 걸지 않고 선호 모드로 붙는다 (상주 로그·{@code race status} 한 줄).
     * 60 이면 상주를 내린다: 모니터는 연결 순간의 모드(EDID 선호, 60)대로 붙는다 (F-01). 다음에 꽂을 때부터 바뀐다.
     * ITEMS 의 선택 항목이다. 사람은 설정의 모니터 묶음에서 고른다: 모니터가 알리는 값만 보인다 (#31). 읽기는 {@link #monitorHz}
     */
    public static final String MONITOR_HZ = "monitorHz";
    /**
     * 게스트 웹캠으로 낼 폰 카메라와 영상 방향 "landscape"(가로 1280×720)·"portrait"(세로 720×1280) (#420, 기본 전면·가로).
     * 카메라 값은 카메라 고르기의 열쇠 ({@code camera.CameraList}, 사용자 12-06 '카메라 고르기'): "front"(전면)·"back"(후면)·"off"(끄기),
     * 따로 열리는 렌즈는 "back:ultrawide"·"back:tele3" 처럼, USB 카메라는 "usb"·"usb:2". ITEMS 에는 어느 폰에나 있는 셋만 두고,
     * 나머지 열쇠는 폰 화면 카메라 타일·{@code gui "camera use"} 가 쓴다 (가져오기는 꼴만 본다, {@link #cameraKey}).
     * 키 이름은 고르기 전의 전면·후면 설정(cameraFacing) 그대로 둔다: 옛 백업의 front·back 이 그대로 같은 뜻이라 옮길 것이 없다.
     * 카메라도 방향도 쓰는 중에 바로 바뀐다(장치 크기는 그대로: 방향을 바꾸면 그 프레임 가운데에 넣고 남는 곳은 검정). 방향의 크기는 게스트가 카메라를 다음에 열 때부터.
     * 이 키가 없는 옛 백업을 가져오면 기본값 그대로
     */
    public static final String CAMERA_FACING = "cameraFacing", CAMERA_ORIENTATION = "cameraOrientation";
    /**
     * 게스트 'Pocketop 마이크' 로 낼 폰 입력 장치 (#420, 사용자 12-06 '마이크 고르기'): {@code media.MicChoice} 의 열쇠.
     * "builtin"(폰 내장, 기본)·"mute"(무음), 그 밖의 장치는 "<종류>:<이름>" (예: "7:Galaxy Buds2"). ITEMS 에는 앞의 둘만 두고,
     * 장치 열쇠는 폰 화면 마이크 타일·{@code gui "mic use"} 가 쓴다 (가져오기는 꼴만 본다, {@link #micKey}). 쓰는 중에도 바로 바뀐다
     */
    public static final String MIC_DEVICE = "micDevice";
    /** {@link #MONITOR_HZ} 의 커스텀 범위: 경주 상주가 받는 목표 범위 그대로 ({@code connectrace.RaceShell}) */
    public static final int MONITOR_HZ_MIN = io.github.gjaku1031.pocketop.connectrace.ConnectRace.MIN_HZ, MONITOR_HZ_MAX = io.github.gjaku1031.pocketop.connectrace.ConnectRace.MAX_HZ;
    /** {@link #MONITOR_HZ} 가 이 값이면 연결 순간 경주를 끈다 */
    public static final int MONITOR_HZ_OFF = 60;
    /** 없앤 모니터 터미널 글자 크기의 키 ({@link #RETIRED}, 값은 {@link #PHONE_TEXT_SIZE} 로 옮긴다) */
    static final String OLD_TEXT_SIZE = "textSize";
    /**
     * 없앤 설정 키: 저장소에 남은 값은 지우고, 설정 파일(Pocketop 백업)에 든 것은 말없이 건너뛴다.
     * <ul>
     * <li>"cursorPredict": 그려지는 커서의 움직임 예측(#244) — 게임에서 클릭 자리와 보이는 커서가 어긋나고 커서가 떨려 #256 에서 뺐다 (사용자 12-01)</li>
     * <li>"panelBrightness"·"screensaver": Pocketop 이 정하던 폰 화면 밝기(기본 0.3)와 폰 화면 보호기(#265) — 폰 밝기는 안드로이드 설정을
     *     그대로 따르기로 하고 둘 다 뺐다 (#284, 사용자 12-01)</li>
     * <li>"sidebarWidth"·"sidebarFolded"·"usageProviders": 모니터 사이드바의 너비·접은 줄·USAGE 제공자 순서 — 모니터가 herdr TUI 가 되며
     *     사이드바와 다른 사용량 펼침을 없앴다 (#337, ADR-0029)</li>
     * <li>"machines"·"machine"·"herdrTarget": 터미널 머신 기록(주소·키·프록시)·고른 머신과, 잠깐 둔 모니터 herdr 의 붙을 대상 —
     *     모니터 터미널이 게스트 셸이 되고 사용자가 셸에서 머신 이름을 쳐서 붙으며 없앴다 (#332, 사용자 12-05)</li>
     * <li>"guestUrls"·"webUrl"·"webZoom": 게스트가 연 주소의 행선지(웹 칸 / 데스크탑 Chrome), 웹 칸의 마지막 주소·호스트별 배율 —
     *     WebView 웹 칸을 없애고 웹은 게스트 Chrome 하나가 되었다 (#355, 사용자 12-05)</li>
     * <li>"textSize": 모니터 터미널의 글자 크기 — 모니터 터미널을 없앴다 (#412 ②, ADR-0031). 저장소에 남은 값은 지우기 전에
     *     {@link #PHONE_TEXT_SIZE} 가 없을 때 그리로 옮긴다 (예전 폰 터미널의 처음 크기가 이 값이었다)</li>
     * </ul>
     */
    public static final Set<String> RETIRED = Collections.unmodifiableSet(new HashSet<>(Arrays.asList("cursorPredict", "panelBrightness", "screensaver",
            "sidebarWidth", "sidebarFolded", "usageProviders", "machines", "machine", "herdrTarget", "guestUrls", "webUrl", "webZoom", OLD_TEXT_SIZE)));
    /** 폰 터미널의 글자 크기 (ITEMS 의 슬라이더, Ctrl + / − / 0 으로도, #101) */
    public static final String PHONE_TEXT_SIZE = "phoneTextSize";
    /** 터미널 색 테마 이름과 가져온 테마들 ({@code terminal.TermTheme#encode} 저장 글자) (ITEMS 밖, #229) */
    public static final String TERM_THEME = "termTheme", TERM_THEMES = "termThemes";
    /** 앱 글과 게스트 {@code LANG} 의 언어 "auto"(기기 따라)·"en"·"ko", 폰 화면 배경색 ({@code ui.Palette#pocketop}) (#15) */
    public static final String LANGUAGE = "language", PHONE_COLOR = "phoneColor";
    /**
     * 무선 디버깅 쓰기 "on"/"off" (#18, 결정 50·69, 기본 켬). 끄면 Pocketop 이 이 폰의 무선 디버깅에 붙지 않고 켜 달라고도 하지 않는다.
     * 폰의 무선 디버깅 스위치({@code pacesetter.WirelessDebugging})와는 다른 것이다: 그것은 다른 컴퓨터도 쓴다
     */
    public static final String WIRELESS_USE = "wirelessDebugging";
    /** 자동 시작 "on"/"off": 폰을 켜거나 Pocketop 을 업데이트한 뒤, 그리고 Pocketop 이 꺼진 채 남았을 때 세션을 스스로 띄운다 (#28, #65, 기본 켬). 끄면 Pocketop 을 열 때만 돈다 */
    public static final String AUTO_START = "autoStart";
    /**
     * 개발자 옵션 (참·거짓, #15). ITEMS 에 없다: 켜려면 본인 확인이 있어야 하므로 {@code settings_set} 과 설정 가져오기가 켜지 못하게 하고,
     * 명령 {@code developer_on} 만 바꾼다
     */
    public static final String DEVELOPER = "developer";
    /**
     * 서버의 에이전트가 Pocketop 쓰기 (참·거짓, #210, 기본 끔). 개발자 옵션 안의 스위치이고 그것이 꺼져 있으면 꺼진 것이다 ({@link #serverAgents}).
     * ITEMS 에 없다: 켜기는 명령 {@code server_agents_on} 만 (본인 확인과 경고). 개발자 옵션을 끄면 이것도 끈다
     */
    public static final String SERVER_AGENTS = "serverAgents";
    /**
     * 크래시 자동 보고에 동의했다 (참·거짓, #23, 기본 끔). ITEMS 에 없다: 폰 밖으로 보내는 동의라 사람이 화면(설정, 설치 가이드)에서만 켠다.
     * {@code settings_set} 과 설정 가져오기는 바꾸지 못한다 (ADR-0056)
     */
    public static final String CRASH_REPORTS = "crashReports";
    /** 업데이트 채널 "stable"/"dev" (#28, ADR-0039). 처음은 안정판. 읽는 쪽은 {@code update.Channel#of} */
    public static final String UPDATE_CHANNEL = "updateChannel";
    /**
     * 다른 앱을 열어도 모니터로 "on"/"off" (#85, ADR-0037, 기본 끔): 바깥 키보드와 마우스를 셸에서 읽는다 ({@code shellinput.ShellInput}).
     * 디버그 명령 {@code gui "shellinput on|off"} 도 이 값을 바꾼다
     */
    public static final String SHELL_INPUT = "shellInput";
    /** 확장의 요청 받기 "on"/"off" (#70, ADR-0048, 기본 켬): 끄면 확장이 폰 모달·알림·공유 시트를 부탁해도 받지 않는다 */
    public static final String EXTENSION_ASKS = "extensionAsks";
    /** 요청을 받지 않기로 한 확장의 id 들, 빈칸으로 이어서. ITEMS 에 없다: 확장의 모달에서 막고 설정 화면에서 푼다 */
    public static final String EXTENSIONS_BLOCKED = "extensionsBlocked";
    /** 알림을 끈 확장의 id 들. 꼴은 {@link #EXTENSIONS_BLOCKED} 와 같다. ITEMS 에 없다: 확장의 알림에서 끄고 설정 화면에서 켠다 */
    public static final String EXTENSIONS_MUTED = "extensionsMuted";
    /** 알림을 끈 대상들 ({@link MutedTargets}). ITEMS 에 없다: MCP 의 {@code alerts_mute} 나 확장의 명령으로 끄고, 설정 화면에서도 켠다 */
    public static final String EXTENSION_TARGETS_MUTED = "extensionTargetsMuted";
    /**
     * 테마가 적은 폰 화면의 색({@link PocketopColors#write} 의 글), 글꼴의 이름, 배경 그림의 이름({@code ui.Wallpaper}) (#43). ITEMS 에 없다: 따로 고르는 화면이 없다.
     * 바탕색은 사람이 고르는 {@link #PHONE_COLOR} 하나이고, 테마는 거기에 {@code #rrggbb} 를 적는다
     */
    public static final String PHONE_COLORS = "phoneColors", PHONE_FONT = "phoneFont", PHONE_WALLPAPER = "phoneWallpaper";
    /** 배경 그림을 정한 테마와 확장들의 차례 ({@code extension.WallpaperTurns}, #40). {@link #PHONE_WALLPAPER} 는 그 맨 뒤의 그림이고, 둘 다 거기서만 쓴다 */
    public static final String PHONE_WALLPAPERS = "phoneWallpapers";
    /** 입힌 테마의 기록 ({@code extension.WornTheme}, #43): 무엇을 입었고 입히기 전의 값이 무엇이었나. 쓰는 것은 {@code extension.Themes} 뿐이다 */
    public static final String THEME = "theme";
    /** 홈 타일의 자리 ({@link HomeSlots}, #27). ITEMS 에 없다: 폰에서 끌어서 바꾼다. 없으면 처음 배치 */
    /** 확장 chrome 을 권해서 답을 받았다 (#187, {@code extension.ChromeMove}): "yes". ITEMS 에 없다. 0.6 에서 뺀다 */
    private static final String CHROME_MOVE_ANSWERED = "chromeMoveAnswered";
    public static final String HOME_TILES = "homeTiles";
    /** 데스크탑 페이지 타일의 자리 (#129). 홈과 같은 규칙이다 ({@link HomeSlots.Area}) */
    public static final String DESKTOP_PAGE_TILES = "desktopPageTiles";
    /**
     * 폰 화면의 오른쪽 칸 보이기 "on"/"off" (#140, 처음 값 켬). ITEMS 에 없다: 위젯 배치 화면에서 바꾸고, 처음 끌 때 그 화면이 타일의 자리도 정한다
     */
    public static final String SIDE_COLUMN = "sideColumn";
    /** 오른쪽 칸을 껐을 때의 타일 자리 ({@link HomeSlots.Area#when}) */
    public static final String HOME_TILES_WIDE = "homeTilesWide", DESKTOP_PAGE_TILES_WIDE = "desktopPageTilesWide";
    /** 폰 화면 위젯의 배치 ({@link WidgetLayout}, #42). ITEMS 에 없다. 없으면 생성자가 한 번 정해 적는다 */
    public static final String WIDGETS = "widgets";
    /** 배치를 바꾼 위젯 묶음의 기록 ({@code extension.WidgetPresets}, #160). ITEMS 에 없다: 거기서만 쓴다 */
    public static final String WIDGET_PRESETS = "widgetPresets";
    /**
     * 앱에 실려 나오는 확장 '게임 스트리밍' 이 깔렸는지 "on"/"off" (#41, ADR-0054). ITEMS 에 없다: 확장이라 마켓에서 깔고 지운다.
     * 없으면 생성자가 한 번 정해 적는다. 켜졌는지는 이 값이 아니라 {@code extension.AppFeatures} 에 묻는다
     */
    public static final String GAME_STREAMING = "gameStreaming";
    /**
     * 즐겨찾기 타일의 목록 ({@code favourite.Favourites}, #157, ADR-0058). ITEMS 에 없고 설정 파일로도 오가지 않는다({@link SettingsFile#DEVICE_ONLY}):
     * 명령을 담으므로, 만들고 고치는 길은 폰의 화면뿐이다. 사람이 폰에서 허용하는 전체 백업에는 든다
     */
    public static final String FAVOURITES = "favourites";
    /**
     * 폰 홈 타일의 아이콘 이미지 ({@link TileIcons}, 사용자 12-15). ITEMS 에 없고 설정 파일로도 오가지 않는다({@link SettingsFile#DEVICE_ONLY}):
     * 그림 파일은 이 폰에만 있다. 전체 백업에는 그림 파일({@link TileIcons#DIR})과 함께 든다
     */
    public static final String TILE_ICONS = "tileIcons";
    /**
     * 모니터의 검색창 (#160, ADR-0061): 쓰기 "on"/"off", 여닫는 키({@code search.SearchKey#read} 의 글), 찾을 것({@link Find} 의 낱말을 빈칸으로 이어서).
     * ITEMS 에 없다: 런처 확장이 깔려 있을 때만 있는 기능이라 그 확장의 설정이 연 화면에서만 바꾼다
     */
    public static final String SEARCH_BOX = "searchBox", SEARCH_KEY = "searchKey", SEARCH_FIND = "searchFind";
    /**
     * 클립보드 기록 "on"/"off" (#160, 처음 값 끔). 복사한 글을 모으는 일이라 사람이 폰의 화면에서만 켠다: ITEMS 에 없고
     * 설정 파일로도 오가지 않는다 ({@link SettingsFile#DEVICE_ONLY}). 글 자체는 어디에도 저장하지 않는다 ({@code search.ClipHistory})
     */
    public static final String CLIP_HISTORY = "clipHistory";

    /** 검색창이 찾는 것 */
    public enum Find {
        APPS, WINDOWS, ACTIONS, CALC;
        final String word = name().toLowerCase(Locale.ROOT);
        private static final String ALL = "apps windows actions calc";
    }

    /** 게임 스트리밍의 홈 타일. 저장된 자리({@link #HOME_TILES})에 남는 이름이라 바꾸면 자리가 끊긴다 */
    public static final String STREAMING_TILE = "moonlight";

    public abstract static class Item {
        public final String key;
        private final int label;
        Item(String key, int label) { this.key = key; this.label = label; }
        public String label() { return Texts.get(label); }
    }

    public static final class Slider extends Item {
        public final float min, max, step, def;
        public final boolean integer;
        public final String unit;
        Slider(String key, int label, float min, float max, float step, float def, boolean integer, String unit) {
            super(key, label);
            this.min = min; this.max = max; this.step = step; this.def = def; this.integer = integer; this.unit = unit;
        }
        public String format(float v) { return (integer ? String.valueOf((int) v) : String.format(step < 0.1f ? "%.2f" : "%.1f", v)) + unit; }
    }

    public static final class Choice extends Item {
        public final String[] values;
        /** 보일 이름: 글의 번호(Integer), 어느 언어에서나 같은 이름은 글 그대로 */
        private final Object[] labels;
        public final String def;
        /** 고를 값 밖에 넣을 수 있는 정수의 범위 (커스텀, #389). 없으면 둘 다 0 */
        public final int customMin, customMax;
        Choice(String key, int label, String[] values, Object[] labels, String def) {
            this(key, label, values, labels, def, 0, 0);
        }
        Choice(String key, int label, String[] values, Object[] labels, String def, int customMin, int customMax) {
            super(key, label);
            this.values = values; this.labels = labels; this.def = def; this.customMin = customMin; this.customMax = customMax;
        }

        /** values[n] 의 보일 이름 */
        public String label(int n) { return labels[n] instanceof Integer ? Texts.get((Integer) labels[n]) : (String) labels[n]; }

        /** 커스텀 정수를 받는다 */
        public boolean custom() { return customMax > 0; }

        /**
         * 저장할 값: 고를 값(값 이름·보일 이름, 대소문자 무시)이면 그 값 이름, 커스텀 범위의 정수(뒤에 "Hz" 를 붙여도 된다)면 그 정수 글.
         * 아니면 null
         */
        public String pick(String text) {
            String t = text.trim();
            for (int n = 0; n < values.length; n++) if (values[n].equalsIgnoreCase(t) || label(n).equals(t)) return values[n];
            if (!custom()) return null;
            String num = t.regionMatches(true, Math.max(0, t.length() - 2), "Hz", 0, 2) ? t.substring(0, t.length() - 2).trim() : t;
            if (!num.matches("\\d{1,4}")) return null;
            int v = Integer.parseInt(num);
            return v >= customMin && v <= customMax ? String.valueOf(v) : null;
        }
    }

    public static final List<Item> ITEMS = Arrays.asList(
            new Slider(PHONE_TEXT_SIZE, R.string.setting_phone_text, 12, 96, 1, 30, true, "px"),
            new Slider(LINE_HEIGHT, R.string.setting_line_height, 0.8f, 2.0f, 0.05f, 1.0f, false, "×"),
            new Slider(CELL_WIDTH, R.string.setting_cell_width, 0.8f, 1.5f, 0.05f, 1.0f, false, "×"),
            new Slider(CURSOR_SCALE, R.string.setting_cursor_scale, 0.5f, 2.5f, 0.1f, 1.0f, false, "×"),
            new Slider(MOUSE_SPEED, R.string.setting_mouse_speed, 0.3f, 4.0f, 0.1f, 1.6f, false, "×"),
            new Choice(TERM_FONT, R.string.setting_term_font, new String[]{"openmono", "d2coding", "mono", "file"},
                    new Object[]{"OpenMono Nerd", "D2Coding", R.string.setting_font_mono, R.string.setting_font_file}, "openmono"),
            new Choice(HANGUL_FONT, R.string.setting_hangul_font, new String[]{"pretendard", "d2coding", "system"},
                    new Object[]{"Pretendard", "D2Coding", R.string.setting_font_system}, "pretendard"),
            new Choice(CURSOR_SHAPE, R.string.setting_cursor_shape, new String[]{"block", "bar", "underline"}, new Object[]{R.string.setting_cursor_block, R.string.setting_cursor_bar, R.string.setting_cursor_underline}, "block"),
            new Choice(CURSOR_BLINK, R.string.setting_cursor_blink, new String[]{"off", "on"}, new Object[]{R.string.setting_blink_off, R.string.setting_blink_on}, "off"),
            new Choice(HANGUL_TOGGLE, R.string.setting_hangul_toggle, new String[]{"auto", "ctrl-space", "shift-space", "lang-key", "off"},
                    new Object[]{R.string.setting_toggle_auto, "Ctrl+Space", "Shift+Space", R.string.setting_toggle_lang_key, R.string.setting_off}, "auto"),
            new Choice(KEEP_AWAKE, R.string.setting_keep_awake, new String[]{"on", "off"}, new Object[]{R.string.setting_on, R.string.setting_off}, "on"),
            new Choice(PACESETTER, R.string.setting_pacesetter, new String[]{"on", "off"}, new Object[]{R.string.setting_on, R.string.setting_off}, "on"),
            new Choice(MONITOR_NOTICES, R.string.setting_monitor_notices, new String[]{"on", "off"}, new Object[]{R.string.setting_on, R.string.setting_off}, "on"),
            new Choice(MONITOR_HZ, R.string.setting_monitor_hz, new String[]{"60", "120", "144"},
                    new Object[]{R.string.setting_hz_60, "120Hz", "144Hz"}, "120", MONITOR_HZ_MIN, MONITOR_HZ_MAX),
            new Choice(CAMERA_FACING, R.string.setting_camera, new String[]{"front", "back", "off"},
                    new Object[]{R.string.setting_camera_front, R.string.setting_camera_back, R.string.setting_camera_off}, "front"),
            new Choice(CAMERA_ORIENTATION, R.string.setting_camera_orientation, new String[]{"landscape", "portrait"},
                    new Object[]{R.string.setting_landscape, R.string.setting_portrait}, "landscape"),
            new Choice(MIC_DEVICE, R.string.setting_mic, new String[]{"builtin", "mute"},
                    new Object[]{R.string.setting_mic_phone, R.string.setting_mic_mute}, "builtin"),
            new Choice(PHONE_COLOR, R.string.settings_pocketop_color, new String[]{"navy", "black", "graphite", "forest", "plum"},
                    new Object[]{R.string.settings_color_navy, R.string.settings_color_black, R.string.settings_color_graphite,
                            R.string.settings_color_forest, R.string.settings_color_plum}, "navy"),
            new Choice(LANGUAGE, R.string.settings_language, new String[]{"auto", "en", "ko"},
                    new Object[]{R.string.settings_language_auto, Locale.ENGLISH.getDisplayLanguage(Locale.ENGLISH), Locale.KOREAN.getDisplayLanguage(Locale.KOREAN)}, "auto"),
            keyboardLayouts(),
            new Choice(SHELL_INPUT, R.string.setting_shell_input, new String[]{"on", "off"}, new Object[]{R.string.setting_on, R.string.setting_off}, "off"),
            new Choice(WIRELESS_USE, R.string.setting_wireless_use, new String[]{"on", "off"}, new Object[]{R.string.setting_on, R.string.setting_off}, "on"),
            new Choice(AUTO_START, R.string.setting_auto_start, new String[]{"on", "off"}, new Object[]{R.string.setting_on, R.string.setting_off}, "on"),
            new Choice(UPDATE_CHANNEL, R.string.settings_channel, new String[]{"stable", "dev"},
                    new Object[]{R.string.settings_channel_stable, R.string.settings_channel_dev}, "stable"),
            new Choice(EXTENSION_ASKS, R.string.setting_extension_asks, new String[]{"on", "off"}, new Object[]{R.string.setting_on, R.string.setting_off}, "on")
    );

    /** {@link #KEYBOARD_LAYOUT} 의 고를 값: 따름 + 배열 표의 차례 그대로 */
    private static Choice keyboardLayouts() {
        io.github.gjaku1031.pocketop.input.KeyboardLayout[] all = io.github.gjaku1031.pocketop.input.KeyboardLayout.values();
        String[] values = new String[all.length + 1];
        Object[] labels = new Object[all.length + 1];
        values[0] = io.github.gjaku1031.pocketop.input.KeyboardLayout.AUTO;
        labels[0] = R.string.keyboard_layout_auto;
        for (int n = 0; n < all.length; n++) { values[n + 1] = all[n].id; labels[n + 1] = all[n].label; }
        return new Choice(KEYBOARD_LAYOUT, R.string.setting_keyboard_layout, values, labels, values[0]);
    }

    /** 저장된 언어. 우분투 프로세스에서도 부르므로 저장소를 고치는 생성자를 거치지 않는다 */
    public static String language(Context c) { return c.getSharedPreferences("pocketop", Context.MODE_PRIVATE).getString(LANGUAGE, "auto"); }

    /** {@link #UPDATE_CHANNEL}. 아무 스레드에서 */
    public static String updateChannel(Context c) { return c.getSharedPreferences("pocketop", Context.MODE_PRIVATE).getString(UPDATE_CHANNEL, "stable"); }

    /** {@link #WIRELESS_USE}. 아무 스레드에서 */
    public static boolean wirelessUse(Context c) { return switchedOn(c, WIRELESS_USE); }

    /** {@link #SHELL_INPUT}. 아무 스레드에서 */
    public static boolean shellInput(Context c) { return switchedOn(c, SHELL_INPUT); }

    /** {@link #AUTO_START} */
    public static boolean autoStart(Context c) { return switchedOn(c, AUTO_START); }

    /** {@link #CRASH_REPORTS}. 아무 스레드에서 */
    public static boolean chromeMoveAnswered(Context c) { return c.getSharedPreferences("pocketop", Context.MODE_PRIVATE).contains(CHROME_MOVE_ANSWERED); }

    public static void keepChromeMoveAnswered(Context c) { c.getSharedPreferences("pocketop", Context.MODE_PRIVATE).edit().putString(CHROME_MOVE_ANSWERED, "yes").apply(); }

    public static boolean crashReports(Context c) { return c.getSharedPreferences("pocketop", Context.MODE_PRIVATE).getBoolean(CRASH_REPORTS, false); }

    /** 사람이 보낼지 말지를 고른 적이 있다 */
    public static boolean crashReportsAnswered(Context c) { return c.getSharedPreferences("pocketop", Context.MODE_PRIVATE).contains(CRASH_REPORTS); }

    /** 화면에서 사람이 답했다. 저장한 뒤 {@link SettingEffects#changed} 를 부르는 것은 부른 쪽의 몫이다 */
    public static void setCrashReports(Context c, boolean on) { c.getSharedPreferences("pocketop", Context.MODE_PRIVATE).edit().putBoolean(CRASH_REPORTS, on).apply(); }

    /** {@link #EXTENSION_ASKS}. 아무 스레드에서 */
    public static boolean extensionAsks(Context c) { return switchedOn(c, EXTENSION_ASKS); }

    /** {@link #EXTENSIONS_BLOCKED}. 아무 스레드에서 */
    public static Set<String> extensionsBlocked(Context c) { return extensions(c, EXTENSIONS_BLOCKED); }

    /** {@link #EXTENSIONS_MUTED}. 아무 스레드에서 */
    public static Set<String> extensionsMuted(Context c) { return extensions(c, EXTENSIONS_MUTED); }

    /** {@link #EXTENSION_TARGETS_MUTED}. 아무 스레드에서 */
    public static MutedTargets mutedTargets(Context c) { return MutedTargets.read(c.getSharedPreferences("pocketop", Context.MODE_PRIVATE).getString(EXTENSION_TARGETS_MUTED, "")); }

    /** 저장한 뒤 {@link SettingEffects#changed} 를 부르는 것은 부른 쪽의 몫이다 */
    public static synchronized void muteTarget(Context c, String ext, String target, boolean off) {
        MutedTargets m = mutedTargets(c);
        c.getSharedPreferences("pocketop", Context.MODE_PRIVATE).edit().putString(EXTENSION_TARGETS_MUTED, (off ? m.with(ext, target) : m.without(ext, target)).write()).apply();
    }

    private static Set<String> extensions(Context c, String key) { return extensionIds(c.getSharedPreferences("pocketop", Context.MODE_PRIVATE).getString(key, "")); }

    public static Set<String> extensionIds(String stored) {
        Set<String> out = new java.util.TreeSet<>(Arrays.asList(stored.split(" ")));
        out.remove("");
        return out;
    }

    /**
     * 목록에 넣거나 (id) 모두 뺀다 (null). 저장한 뒤 {@link SettingEffects#changed} 를 부르는 것은 부른 쪽의 몫이다
     *
     * @param key {@link #EXTENSIONS_BLOCKED} 나 {@link #EXTENSIONS_MUTED}
     */
    public static synchronized void putExtension(Context c, String key, String id) {
        Set<String> ids = id == null ? Set.of() : extensions(c, key);
        if (id != null) ids.add(id);
        c.getSharedPreferences("pocketop", Context.MODE_PRIVATE).edit().putString(key, String.join(" ", ids)).apply();
    }

    private static boolean switchedOn(Context c, String key) { return "on".equals(c.getSharedPreferences("pocketop", Context.MODE_PRIVATE).getString(key, ((Choice) item(key)).def)); }

    /** {@link #CAMERA_FACING} 에 둘 수 있는 열쇠 꼴: front·back·off, 그 뒤 ":" 와 영문·숫자 (렌즈), usb·usb:숫자 */
    public static boolean cameraKey(String v) { return v != null && v.matches("(front|back|usb)(:[a-z0-9]{1,16})?|off"); }

    /** {@link #MIC_DEVICE} 에 둘 수 있는 열쇠 꼴: builtin·mute, 또는 "<종류 숫자>:<이름>" (이름 128자까지) */
    public static boolean micKey(String v) { return v != null && (v.equals("builtin") || v.equals("mute") || v.matches("\\d{1,3}:[^\\n]{0,128}")); }

    /**
     * 설정 가져오기의 규칙 (#229 리뷰, {@link SettingsFile#check}): pocketop 은 ITEMS(범위·고를 값)와 ITEMS 밖 키의 꼴,
     * moonlight 는 모두 글이고 PC 기록·화질 값이 읽히는 것만. 화면 상태(#400 전의 pcCursorHidden 등)는 옮기지 않는다
     */
    public static final SettingsFile.Rule IMPORT_RULE = new SettingsFile.Rule() {
        @Override public Class<?> type(String store, String key) {
            if (store.equals("moonlight")) return key.equals("pc") || key.equals("pcs") || key.startsWith("set.") ? String.class : null;
            for (Item i : ITEMS) {
                if (!i.key.equals(key)) continue;
                if (i instanceof Slider) return ((Slider) i).integer ? Integer.class : Float.class;
                return String.class;
            }
            switch (key) {
                case TERM_THEME: case TERM_THEMES: case HOME_TILES: case DESKTOP_PAGE_TILES: case HOME_TILES_WIDE: case DESKTOP_PAGE_TILES_WIDE:
                case EXTENSIONS_BLOCKED: case EXTENSIONS_MUTED: case EXTENSION_TARGETS_MUTED: case WIDGETS: case SIDE_COLUMN: case GAME_STREAMING: case FAVOURITES: case TILE_ICONS:
                case SEARCH_BOX: case SEARCH_KEY: case SEARCH_FIND:
                case io.github.gjaku1031.pocketop.gui.AudioOut.PREF_TARGET:
                    return String.class;
                default: return null;
            }
        }

        @Override public boolean retired(String store, String key) { return store.equals("pocketop") && RETIRED.contains(key); }

        @Override public boolean valid(String store, String key, Object v) {
            if (store.equals("moonlight")) {
                String s = (String) v;
                if (key.equals("pc")) return io.github.gjaku1031.pocketop.moonlight.StreamPc.fromJson(s) != null;
                if (key.equals("pcs")) return !io.github.gjaku1031.pocketop.moonlight.StreamPc.decodeList(s).isEmpty() || s.equals("[]");
                return io.github.gjaku1031.pocketop.moonlight.StreamSettings.valid(key.substring(4), s);
            }
            if (key.equals(EXTENSIONS_BLOCKED) || key.equals(EXTENSIONS_MUTED)) return ((String) v).matches("[a-z0-9. -]{0,4000}");
            if (key.equals(EXTENSION_TARGETS_MUTED)) return MutedTargets.validStored((String) v);
            for (HomeSlots.Area a : HomeSlots.Area.values()) if (key.equals(a.key)) return HomeSlots.valid((String) v);
            if (key.equals(FAVOURITES)) return io.github.gjaku1031.pocketop.favourite.Favourites.valid((String) v);
            if (key.equals(TILE_ICONS)) return TileIcons.valid((String) v);
            if (key.equals(WIDGETS)) return WidgetLayout.valid((String) v);
            if (key.equals(SEARCH_KEY)) return v.equals(io.github.gjaku1031.pocketop.search.SearchKey.read((String) v));
            if (key.equals(SEARCH_FIND)) return ((String) v).matches("[a-z ]{0,100}");
            if (key.equals(GAME_STREAMING) || key.equals(SIDE_COLUMN) || key.equals(SEARCH_BOX)) return v.equals("on") || v.equals("off");
            if (key.equals(PHONE_COLOR) && PocketopColors.parse((String) v) != null) return true;
            for (Item i : ITEMS) {
                if (!i.key.equals(key)) continue;
                if (i instanceof Slider) {
                    Slider sl = (Slider) i;
                    float f = v instanceof Integer ? (Integer) v : (Float) v;
                    return f >= sl.min && f <= sl.max;
                }
                Choice c = (Choice) i;
                if (key.equals(CAMERA_FACING)) return cameraKey((String) v);
                if (key.equals(MIC_DEVICE)) return micKey((String) v);
                return Arrays.asList(c.values).contains(v) || (c.custom() && v.equals(c.pick((String) v)));
            }
            return true;
        }
    };

    /** 게스트의 /run/pocketop 이 되는 폴더 (filesDir 안). 어느 판이든 상주 서비스가 처음 뜰 때 만든다 ({@code mcp.McpSocket}) */
    static final String RUN_DIR = ".wayland-rt";

    private final SharedPreferences p;

    public PocketopSettings(Context c) {
        p = c.getSharedPreferences("pocketop", Context.MODE_PRIVATE);
        firstValues(p, c.getFilesDir());
        migrateTextSize(p);
        dropRetiredWidgets(p);
        // 없앤 키가 저장소에 남아 내보내기에 실려 다니지 않게
        for (String key : RETIRED) if (p.contains(key)) p.edit().remove(key).apply();
    }

    /**
     * 처음 값이 사람마다 다른 설정을 한 번 정해 적는다. 이미 쓰던 사람에게는 업데이트 앞과 같은 모습이다.
     * <ul>
     * <li>위젯 (#42): 쓰던 사람은 위젯이 생기기 전의 오른쪽 칸, 처음 깐 사람은 시계·배터리만 (결정 23).</li>
     * <li>홈 타일 (#134): 쓰던 사람은 모니터 타일이 있던 때의 자리. 처음 깐 사람은 빈 글 = {@link HomeSlots} 의 처음 배치.</li>
     * <li>게임 스트리밍 (#41): 쓰던 사람은 켜진 채 제자리에, 처음 깐 사람은 깔지 않은 채.</li>
     * </ul>
     * 앞 판이 남긴 것이 있으면 쓰던 사람이다: 저장된 설정 하나, 또는 {@link #RUN_DIR}. 설정을 바꾼 적이 없어도 v0.1.0 부터는 위젯 배치가 적혀 있고,
     * 그 앞의 판은 폴더만 남긴다. 설치 시각은 보지 않는다: 앱 데이터를 지운 사람은 처음 깐 사람인데 시각은 남는다.
     * 한 번 정해 적어야 한다: 나중에 보면 누구나 쓰던 사람이다. 그래서 {@code PocketopApp} 이 이 앱이 폴더를 만들기 전에 저장소를 열고,
     * 생성자가 다른 설정보다 먼저 셋을 함께 정한다. 이 값들이 없던 때의 백업을 복원해도 이리로 와서 그때의 모습이 된다
     */
    static void firstValues(SharedPreferences p, File files) {
        boolean widgets = !p.contains(WIDGETS), home = !p.contains(HOME_TILES), streaming = !p.contains(GAME_STREAMING);
        if (!widgets && !home && !streaming) return;
        boolean used = !p.getAll().isEmpty() || new File(files, RUN_DIR).isDirectory();
        String tiles = !home ? p.getString(HOME_TILES, "") : used ? HomeSlots.HOME_WITH_MONITOR : "";
        // 한 번에 적는다: 나눠 적으면 그 사이에 이 저장소를 연 다른 스레드가 처음 깐 사람을 쓰던 사람으로 본다
        SharedPreferences.Editor e = p.edit();
        if (widgets) e.putString(WIDGETS, (used ? WidgetLayout.BEFORE_WIDGETS : WidgetLayout.FIRST).save());
        if (home) e.putString(HOME_TILES, tiles);
        if (streaming) streaming(p, tiles, e, used);
        e.apply();
    }

    /** 앱에서 뺀 위젯을 저장된 배치에서 지운다 (오른쪽 칸과 바탕의 패널 목록, 0.5.4). 백업을 복원해도 다음에 열 때 지운다 */
    static void dropRetiredWidgets(SharedPreferences p) {
        String saved = p.getString(WIDGETS, null);
        String now = retiredDropped(saved);
        if (now != null) p.edit().putString(WIDGETS, now).apply();
    }

    /** 뺀 위젯을 지운 글. 고칠 것이 없거나 꼴이 틀린 글이면 null (꼴이 틀린 글은 읽는 쪽이 처음 배치로 본다) */
    public static String retiredDropped(String saved) {
        if (!WidgetLayout.valid(saved)) return null;
        String now = WidgetLayout.of(saved).save();
        return now.equals(saved) ? null : now;
    }

    /** 켤 때 타일의 자리도 적는다: 적지 않으면 그 뒤에 깐 확장의 타일이 그 칸에 선다 */
    private static void streaming(SharedPreferences p, String tiles, SharedPreferences.Editor e, boolean on) {
        e.putString(GAME_STREAMING, on ? "on" : "off");
        if (on) placeStreaming(p, tiles, e);
    }

    /** 오른쪽 칸을 끈 적이 없으면 그때의 자리는 아직 없다: 처음 끌 때 홈의 차례대로 생긴다 */
    private static void placeStreaming(SharedPreferences p, String tiles, SharedPreferences.Editor e) {
        e.putString(HOME_TILES, withStreaming(HomeSlots.Area.HOME, tiles));
        String wide = p.getString(HOME_TILES_WIDE, "");
        if (!wide.isEmpty()) e.putString(HOME_TILES_WIDE, withStreaming(HomeSlots.Area.HOME_WIDE, wide));
    }

    private static String withStreaming(HomeSlots.Area area, String tiles) { return HomeSlots.of(area, tiles).and(STREAMING_TILE).save(); }

    /** 스위치가 아니라 다른 확장이 게임 스트리밍을 켰을 때도 타일의 자리를 적는다. 이미 있으면 그 자리다 */
    public void placeStreamingTile() {
        SharedPreferences.Editor e = p.edit();
        placeStreaming(p, p.getString(HOME_TILES, ""), e);
        e.apply();
    }

    public boolean gameStreaming() { return "on".equals(p.getString(GAME_STREAMING, "off")); }
    public void setGameStreaming(boolean on) {
        SharedPreferences.Editor e = p.edit();
        streaming(p, p.getString(HOME_TILES, ""), e, on);
        e.apply();
    }

    public static Item item(String key) {
        for (Item i : ITEMS) if (i.key.equals(key)) return i;
        throw new IllegalArgumentException(key);
    }

    public float getFloat(String key) {
        Slider s = (Slider) item(key);
        return s.integer ? p.getInt(key, (int) s.def) : p.getFloat(key, s.def);
    }

    public void setFloat(String key, float v) {
        Slider s = (Slider) item(key);
        v = Math.max(s.min, Math.min(s.max, v));
        if (s.integer) p.edit().putInt(key, Math.round(v)).apply(); else p.edit().putFloat(key, v).apply();
    }

    /**
     * 모니터 터미널의 글자 크기(textSize, #412 ② 에서 없앰)를 폰 터미널 글자 크기로 옮긴다: 폰 터미널 크기를 따로 정한 적이 없으면
     * 그 크기가 처음 값이었다. 따로 정했으면 그대로 둔다. 옛 키는 {@link #RETIRED} 로 지운다
     */
    static void migrateTextSize(SharedPreferences p) {
        if (!p.contains(OLD_TEXT_SIZE) || p.contains(PHONE_TEXT_SIZE)) return;
        Slider s = (Slider) item(PHONE_TEXT_SIZE);
        int v;
        try { v = p.getInt(OLD_TEXT_SIZE, (int) s.def); } catch (ClassCastException e) { return; }
        p.edit().putInt(PHONE_TEXT_SIZE, Math.round(Math.max(s.min, Math.min(s.max, v)))).apply();
    }

    /** 폰 터미널 글자 크기 (px) */
    public int phoneTextSize() { return (int) getFloat(PHONE_TEXT_SIZE); }

    /** 범위는 슬라이더 그대로 (넘으면 자른다) */
    public void setPhoneTextSize(int px) { setFloat(PHONE_TEXT_SIZE, px); }

    public List<io.github.gjaku1031.pocketop.terminal.TermTheme> importedThemes() { return io.github.gjaku1031.pocketop.terminal.TermTheme.decode(p.getString(TERM_THEMES, "")); }
    public void setImportedThemes(List<io.github.gjaku1031.pocketop.terminal.TermTheme> ts) { p.edit().putString(TERM_THEMES, io.github.gjaku1031.pocketop.terminal.TermTheme.encode(ts)).apply(); }
    /** 고른 색 테마 (없거나 사라졌으면 기본) */
    public io.github.gjaku1031.pocketop.terminal.TermTheme termTheme() {
        return io.github.gjaku1031.pocketop.terminal.TermTheme.find(importedThemes(), p.getString(TERM_THEME, ""));
    }
    public void setTermTheme(String name) { p.edit().putString(TERM_THEME, name).apply(); }

    /** 저장된 타일 자리. 없으면 빈 글 = 처음 배치 */
    public String tiles(HomeSlots.Area a) { return p.getString(a.key, ""); }
    public void setTiles(HomeSlots.Area a, String v) { p.edit().putString(a.key, v).apply(); }

    /** 즐겨찾기 타일의 목록 ({@link #FAVOURITES}) */
    public io.github.gjaku1031.pocketop.favourite.Favourites favourites() { return io.github.gjaku1031.pocketop.favourite.Favourites.of(p.getString(FAVOURITES, "")); }
    public void setFavourites(io.github.gjaku1031.pocketop.favourite.Favourites f) { p.edit().putString(FAVOURITES, f.save()).apply(); }

    /** 홈 타일의 아이콘 이미지 ({@link #TILE_ICONS}) */
    public TileIcons tileIcons() { return TileIcons.of(p.getString(TILE_ICONS, "")); }
    public void setTileIcons(TileIcons t) { p.edit().putString(TILE_ICONS, t.save()).apply(); }

    /** 폰 화면의 오른쪽 칸을 보인다 ({@link #SIDE_COLUMN}) */
    public boolean sideColumn() { return !"off".equals(p.getString(SIDE_COLUMN, "on")); }
    public void setSideColumn(boolean on) { p.edit().putString(SIDE_COLUMN, on ? "on" : "off").apply(); }

    public boolean searchBox() { return !"off".equals(p.getString(SEARCH_BOX, "on")); }

    /** 검색창을 여닫는 키 */
    public String searchKey() {
        String key = io.github.gjaku1031.pocketop.search.SearchKey.read(p.getString(SEARCH_KEY, ""));
        return key == null ? io.github.gjaku1031.pocketop.search.SearchKey.DEFAULT : key;
    }

    /** 검색창이 이것을 찾는다 */
    public boolean finds(Find f) { return Arrays.asList(p.getString(SEARCH_FIND, Find.ALL).split(" ")).contains(f.word); }

    public void setFinds(Find f, boolean on) {
        List<String> out = new java.util.ArrayList<>();
        for (Find x : Find.values()) if (x == f ? on : finds(x)) out.add(x.word);
        setString(SEARCH_FIND, String.join(" ", out));
    }

    /** 사람이 켰다. 검색창을 쓰는 동안에만 모은다 ({@code PocketopApp.clipHistory}) */
    public boolean clipHistory() { return "on".equals(p.getString(CLIP_HISTORY, "off")); }

    /** 검색창의 값을 모두 처음으로 (런처를 '같이 지우기' 로 지웠다) */
    public void eraseSearch() { p.edit().remove(SEARCH_BOX).remove(SEARCH_KEY).remove(SEARCH_FIND).remove(CLIP_HISTORY).apply(); }

    public PocketopLook pocketopLook() {
        return new PocketopLook(PocketopColors.of(PocketopColors.read(p.getString(PHONE_COLORS, "")), Palette.pocketop(getString(PHONE_COLOR))),
                p.getString(PHONE_FONT, "default"), p.getString(PHONE_WALLPAPER, ""));
    }

    /** 배경 그림을 두는 폴더 */
    public static File wallpapers(Context c) { return new File(c.getFilesDir(), "wallpaper"); }

    /** 입힌 테마의 기록 ({@code WornTheme}). 없으면 null */
    public String theme() { return p.getString(THEME, null); }

    public WidgetLayout widgets() { return WidgetLayout.of(p.getString(WIDGETS, null)); }
    public void setWidgets(WidgetLayout v) { p.edit().putString(WIDGETS, v.save()).apply(); }

    public boolean developer() { return p.getBoolean(DEVELOPER, false); }
    public boolean serverAgents() { return developer() && p.getBoolean(SERVER_AGENTS, false); }

    /** 저장된 적이 있는지 (기본값과 구별: 예전 판에서 올라온 값 옮기기) */
    public boolean has(String key) { return p.contains(key); }

    public String getString(String key) { return p.getString(key, ((Choice) item(key)).def); }

    /** 모니터 주사율 설정 (Hz, {@link #MONITOR_HZ}). {@link #MONITOR_HZ_OFF} 면 연결 순간 경주를 끈다 */
    public int monitorHz() { return monitorHzOf(getString(MONITOR_HZ)); }

    /** {@link #MONITOR_HZ} 글을 Hz 로. 받을 수 없는 글(손으로 고친 저장소)이면 기본값 */
    public static int monitorHzOf(String stored) {
        Choice c = (Choice) item(MONITOR_HZ);
        String v = stored == null ? null : c.pick(stored);
        return Integer.parseInt(v != null ? v : c.def);
    }
    public void setString(String key, String v) { p.edit().putString(key, v).apply(); }

    /** 고른 마이크 열쇠 ({@link #MIC_DEVICE}). 꼴이 틀리면(손으로 고친 저장소) 기본 */
    public String micDevice() { String v = getString(MIC_DEVICE); return micKey(v) ? v : "builtin"; }

    /** 고른 카메라 열쇠 ({@link #CAMERA_FACING}). 꼴이 틀리면 기본 */
    public String camera() { String v = getString(CAMERA_FACING); return cameraKey(v) ? v : "front"; }
}
