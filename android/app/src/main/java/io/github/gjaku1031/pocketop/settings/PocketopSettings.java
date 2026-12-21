package io.github.gjaku1031.pocketop.settings;

import android.content.Context;
import android.content.SharedPreferences;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.File;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Pocketop 설정. 슬라이더·선택 항목은 ITEMS 에 등록한다. 값은 설정 화면과 명령줄이 같은 명령 {@code pocketop settings …} 로 바꾼다 (ADR-0035).
 * 설정 화면에 보일 항목은 {@code SettingsPage} 가 고른다.
 * 새 설정 추가: 키 상수 + ITEMS 에 Slider/Choice 한 줄 + 설정 반영 표({@link SettingEffects})에 할 일 한 줄 (화면 없이 / 화면이 있으면).
 * 값을 바꾸는 길(명령·폰 타일·디버그)은 저장한 뒤 {@link SettingEffects#changed} 를 부른다.
 * 그 꼴에 맞지 않는 설정(예: MACHINES 의 머신 목록)은 전용 읽기·쓰기 메서드를 둔다.
 */
public final class PocketopSettings {
    public static final String CURSOR_SCALE = "cursorScale", MOUSE_SPEED = "mouseSpeed",
            KEEP_AWAKE = "keepAwake",
            /** 한/영 바꾸기 키 ({@code input.HangulInput.ToggleKey}, "auto" = 폰 언어로) */
            HANGUL_TOGGLE = "hangulToggle",
            /** 터미널 글꼴 "openmono"·"d2coding"·"mono"(시스템 고정폭). 옛 판의 "file"(가져온 글꼴)은 앱이 열 때 지운다 ({@link #dropRetired}) */
            TERM_FONT = "termFont";
    /**
     * 모니터를 꽂을 때마다 기준 화면을 모니터로 거는지 "on"/"off" (기본 켬, ADR-0025). ITEMS 의 선택 항목.
     * 페어링·상태는 설정의 연결과 권한과 명령 pocketop pacesetter 로, 모니터가 아니면 폰 머리줄이 알린다. 페어링 여부·포트는 기기 것이라 이 저장소가 아니라 {@code pocketop-pacesetter} 에 둔다 (내보내지 않는다)
     */
    public static final String PACESETTER = "pacesetter";
    /**
     * 모니터 주사율: 정수 Hz 글 "60"·"120"·"144" 또는 커스텀({@value #MONITOR_HZ_MIN}~{@value #MONITOR_HZ_MAX} 정수) (기본 120,
     * ADR-0030 개정). 60 이 아니면 모니터를 꽂는 순간 연결 순간 경주로 그 주사율의 모드를 건다 (셸 uid 의 상주, 무선 디버깅이 켜져 있어야
     * 한다). 모니터가 그 주사율(±1Hz)의 모드를 내놓지 않으면 걸지 않고 선호 모드로 붙는다 (상주 로그·{@code race status} 한 줄).
     * 60 이면 상주를 내린다: 모니터는 연결 순간의 모드(EDID 선호, 60)대로 붙는다 (F-01). 다음에 꽂을 때부터 바뀐다.
     * ITEMS 의 선택 항목이다. 사람은 설정의 모니터 묶음에서 고른다: 모니터가 알리는 값만 보인다. 읽기는 {@link #monitorHz}
     */
    public static final String MONITOR_HZ = "monitorHz";
    /**
     * 게스트 웹캠으로 낼 폰 카메라와 영상 방향 "landscape"(가로 1280×720)·"portrait"(세로 720×1280) (기본 전면·가로).
     * 카메라 값은 카메라 고르기의 열쇠 ({@code camera.CameraList}, 사용자 12-06 '카메라 고르기'): "front"(전면)·"back"(후면)·"off"(끄기),
     * 따로 열리는 렌즈는 "back:ultrawide"·"back:tele3" 처럼, USB 카메라는 "usb"·"usb:2". ITEMS 에는 어느 폰에나 있는 셋만 두고,
     * 나머지 열쇠는 폰 화면 카메라 타일·{@code debug camera use} 가 쓴다 (가져오기는 꼴만 본다, {@link #cameraKey}).
     * 키 이름은 고르기 전의 전면·후면 설정(cameraFacing) 그대로 둔다: 옛 백업의 front·back 이 그대로 같은 뜻이라 옮길 것이 없다.
     * 카메라도 방향도 쓰는 중에 바로 바뀐다(장치 크기는 그대로: 방향을 바꾸면 그 프레임 가운데에 넣고 남는 곳은 검정). 방향의 크기는 게스트가 카메라를 다음에 열 때부터.
     * 이 키가 없는 옛 백업을 가져오면 기본값 그대로
     */
    public static final String CAMERA_FACING = "cameraFacing", CAMERA_ORIENTATION = "cameraOrientation";
    /**
     * 게스트 'Pocketop 마이크' 로 낼 폰 입력 장치 (사용자 12-06 '마이크 고르기'): {@code media.MicChoice} 의 열쇠.
     * "builtin"(폰 내장, 기본)·"mute"(무음), 그 밖의 장치는 "<종류>:<이름>" (예: "7:Galaxy Buds2"). ITEMS 에는 앞의 둘만 두고,
     * 장치 열쇠는 폰 화면 마이크 타일·{@code debug mic use} 가 쓴다 (가져오기는 꼴만 본다, {@link #micKey}). 쓰는 중에도 바로 바뀐다
     */
    public static final String MIC_DEVICE = "micDevice";
    /** {@link #MONITOR_HZ} 의 커스텀 범위 (Hz). 경주 상주가 받는 목표 범위도 이것이다 ({@code connectrace.ConnectRace.MIN_HZ}) */
    public static final int MONITOR_HZ_MIN = 30, MONITOR_HZ_MAX = 360;
    /** {@link #MONITOR_HZ} 가 이 값이면 연결 순간 경주를 끈다 */
    public static final int MONITOR_HZ_OFF = 60;
    /** 폰 터미널의 글자 크기 (ITEMS 의 슬라이더, Ctrl + / − / 0 으로도) */
    public static final String PHONE_TEXT_SIZE = "phoneTextSize";
    /** 터미널 색 테마 이름: 들어 있는 테마({@code terminal.TermTheme#BUILT_IN}) 가운데 하나 (ITEMS 밖) */
    public static final String TERM_THEME = "termTheme";
    /** 앱 글과 게스트 {@code LANG} 의 언어 "auto"(기기 따라)·"en"·"ko", 폰 화면 배경색 ({@code ui.Palette#pocketop}) */
    public static final String LANGUAGE = "language", PHONE_COLOR = "phoneColor";
    /**
     * 무선 디버깅 "on"/"off" (결정 50·69, 기본 켬). 0.5.5 부터 설정의 스위치 하나가 이 값과 폰의 무선 디버깅
     * ({@code pacesetter.WirelessDebugging}, {@code adb_wifi_enabled})을 함께 켜고 끈다. 끄면 Pocketop 이 붙지 않고 켜 달라고도 하지 않는다
     */
    public static final String WIRELESS_USE = "wirelessDebugging";
    /** 자동 시작 "on"/"off": 폰을 켜거나 Pocketop 을 업데이트한 뒤, 그리고 Pocketop 이 꺼진 채 남았을 때 세션을 스스로 띄운다 (기본 켬). 끄면 Pocketop 을 열 때만 돈다 */
    public static final String AUTO_START = "autoStart";
    /**
     * 개발자 옵션 (참·거짓). ITEMS 에 없다: 켜려면 본인 확인이 있어야 하므로 {@code settings_set} 과 설정 가져오기가 켜지 못하게 하고,
     * 명령 {@code developer_on} 만 바꾼다
     */
    public static final String DEVELOPER = "developer";
    /** 업데이트 채널 "stable"/"dev" (ADR-0039). 처음은 안정판. 읽는 쪽은 {@code update.Channel#of} */
    public static final String UPDATE_CHANNEL = "updateChannel";
    /**
     * 다른 앱을 열어도 모니터로 "on"/"off" (ADR-0037, 기본 끔): 바깥 키보드와 마우스를 셸에서 읽는다 ({@code shellinput.ShellInput}).
     * 디버그 명령 {@code debug shellinput on|off} 도 이 값을 바꾼다
     */
    public static final String SHELL_INPUT = "shellInput";
    /**
     * 우분투에서 폰 파일 쓰기 ({@code phonefiles.PhoneFiles}). 기본 끔. 켜짐은 이 값이 on 이고 안드로이드의 저장소 권한도 있을 때다:
     * 읽는 쪽은 이 값만 보지 말고 {@code PhoneFiles.on} 을 부른다. 명령으로 켜는 것은 {@code phone-files on} 뿐이다 ({@link AskToTurnOn})
     */
    public static final String PHONE_FILES = "phoneFiles";
    /**
     * 셸 상주가 다 살아 있으면 무선 디버깅을 스스로 끈다 ({@code pacesetter.WirelessAutoOff}, PRD 결정 131). USB 디버깅이 켜진 폰에서만.
     * 기본 켬이고 화면에 줄이 없다: 끄는 것은 명령 {@code settings set wirelessAutoOff off} 뿐이다 (adb 로 디버깅하는 개발자, 등급은 개발자 옵션).
     * 값을 저장한 적 없는 폰은 기본값을 따르고, 저장한 폰은 그 값을 따른다
     */
    public static final String WIRELESS_AUTO_OFF = "wirelessAutoOff";
    /**
     * 폰 화면 저절로 끄기: 모니터가 붙어 있고 폰을 이만큼 만지지 않으면 폰 화면만 끈다. "off"(기본)·"1"·"5" 분 ({@code phonescreen.PhoneDark})
     */
    public static final String PHONE_SCREEN_OFF = "phoneScreenOff";
    /**
     * 폰 화면의 색({@code ui.PocketopColors#write} 의 글)과 글꼴의 이름. ITEMS 에 없다.
     * 바탕색은 사람이 고르는 {@link #PHONE_COLOR} 하나이고, 거기에는 직접 고른 {@code #rrggbb} 도 든다 ({@link BackgroundColor})
     */
    public static final String PHONE_COLORS = "phoneColors", PHONE_FONT = "phoneFont";
    /**
     * 이것이 안 되면 뜻이 없는 설정 (설정 → 기기 능력). 기반의 능력표({@code capability})는 설정을 모르므로 이쪽이 잇는다.
     *
     * @param key 설정 키
     * @return 그 설정이 기대는 능력, 없으면 null
     */
    public static io.github.gjaku1031.pocketop.capability.Capability needs(String key) {
        if (PACESETTER.equals(key)) return io.github.gjaku1031.pocketop.capability.Capability.MONITOR_PACING;
        if (MONITOR_HZ.equals(key)) return io.github.gjaku1031.pocketop.capability.Capability.PLUG_HZ;
        return null;
    }

    /** {@link #PHONE_COLOR} 에 들 수 있는 {@code #rrggbb} 꼴 (색으로 푸는 것은 {@link BackgroundColor#parse}) */
    public static final String HEX_COLOR = "#[0-9a-fA-F]{6}";

    /** @param s 넣으려는 값 · @return {@link #HEX_COLOR} 꼴인지 (null 이면 아니다) */
    private static boolean hexColor(String s) { return s != null && s.matches(HEX_COLOR); }
    /** 홈 타일의 자리 ({@link HomeSlots}). ITEMS 에 없다: 폰에서 끌어서 바꾼다. 없으면 처음 배치 */
    public static final String HOME_TILES = "homeTiles";
    /** 데스크탑 페이지 타일의 자리. 홈과 같은 규칙이다 ({@link HomeSlots.Area}) */
    public static final String DESKTOP_PAGE_TILES = "desktopPageTiles";
    /**
     * 폰 화면의 오른쪽 칸 보이기 "on"/"off" (처음 값 켬). ITEMS 에 없다: 설정 › 모양의 스위치로 바꾸고, 처음 끌 때 폰 화면이 타일의 자리도 정한다
     */
    public static final String SIDE_COLUMN = "sideColumn";
    /** 오른쪽 칸을 껐을 때의 타일 자리 ({@link HomeSlots.Area#when}) */
    public static final String HOME_TILES_WIDE = "homeTilesWide", DESKTOP_PAGE_TILES_WIDE = "desktopPageTilesWide";
    /**
     * 없앤 기능의 설정 열쇠 (ADR-0069): 확장을 막거나 알림을 끈 목록, 확장들의 배경 차례, 위젯 배치와 위젯 묶음의 기록,
     * 크래시 자동 보고의 동의 {@code crashReports}, 폰 터미널의 가져온 색 테마 {@code termThemes}·줄 간격·글자 폭·커서 모양과 깜박임 (0.6.0 에서 없앰, 결정 114),
     * 폰 화면의 배경 사진 {@code phoneWallpaper} (0.6.0 에서 없앰, 사용자 12-20: 그림의 사본은 {@link RetiredAppFiles} 가 지운다). 앱이 열 때마다 지우고
     * ({@link #dropRetired}), 내보내지도 가져오지도 않는다 ({@link #portable}). 옛 백업을 복원해도 다음에 열 때 지운다
     */
    static final Set<String> RETIRED = Set.of("extensionsBlocked", "extensionsMuted", "extensionTargetsMuted", "phoneWallpapers", "widgets", "widgetPresets",
            "crashReports", "termThemes", "lineHeight", "cellWidth", "cursorShape", "cursorBlink", "phoneWallpaper");

    /**
     * 없앤 기능의 값: 가져온 글꼴을 고른 {@link #TERM_FONT} "file", 가져온 테마를 고른 {@link #TERM_THEME}. 열쇠는 남고 값만 기본으로 돌아간다
     *
     * @param key 설정 열쇠
     * @param v   저장된 값
     * @return 지울 값이다
     */
    static boolean retiredValue(String key, Object v) {
        if (key.equals(TERM_FONT)) return "file".equals(v);
        if (key.equals(TERM_THEME)) return !(v instanceof String) || !io.github.gjaku1031.pocketop.terminal.TermTheme.builtIn((String) v);
        return false;
    }
    /**
     * 즐겨찾기 타일의 목록 ({@code favourite.Favourites}, ADR-0058). ITEMS 에 없고 설정 파일로도 오가지 않는다({@link SettingsFile#DEVICE_ONLY}):
     * 명령을 담으므로, 만들고 고치는 길은 폰의 화면뿐이다. 사람이 폰에서 허용하는 전체 백업에는 든다
     */
    public static final String FAVOURITES = "favourites";
    /**
     * 폰 홈 타일의 아이콘 이미지 ({@link TileIcons}, 사용자 12-15). ITEMS 에 없고 설정 파일로도 오가지 않는다({@link SettingsFile#DEVICE_ONLY}):
     * 그림 파일은 이 폰에만 있다. 전체 백업에는 그림 파일({@link TileIcons#DIR})과 함께 든다
     */
    public static final String TILE_ICONS = "tileIcons";
    /** 게임 스트리밍의 홈 타일. 저장된 자리({@link #HOME_TILES})에 남는 이름이라 바꾸면 자리가 끊긴다 */
    public static final String STREAMING_TILE = "moonlight";

    /** 설정 화면과 명령 {@code settings_set} 이 다루는 설정 하나 ({@link #ITEMS}): 열쇠와 보일 이름 */
    public abstract static class Item {
        public final String key;
        private final int label;
        Item(String key, int label) { this.key = key; this.label = label; }
        /**
         * 보일 이름을 앱의 언어로.
         *
         * @return 설정 화면의 줄 제목
         */
        public String label() { return Texts.get(label); }
    }

    /** 수를 밀어 고르는 설정: 범위·눈금·기본값·단위. 정수면 int 로, 아니면 float 로 저장한다 */
    public static final class Slider extends Item {
        public final float min, max, step, def;
        public final boolean integer;
        public final String unit;
        Slider(String key, int label, float min, float max, float step, float def, boolean integer, String unit) {
            super(key, label);
            this.min = min; this.max = max; this.step = step; this.def = def; this.integer = integer; this.unit = unit;
        }
        /**
         * 값을 보일 글로.
         *
         * @param v 값
         * @return 정수면 그대로, 눈금이 0.1 보다 작으면 소수 둘째 자리, 아니면 첫째 자리까지에 단위를 붙인 글 (예: "1.6×")
         */
        public String format(float v) { return (integer ? String.valueOf((int) v) : String.format(step < 0.1f ? "%.2f" : "%.1f", v)) + unit; }
    }

    /** 몇 값 가운데 고르는 설정. 고를 값 밖의 정수(커스텀)를 받는 것도 있다 (모니터 주사율) */
    public static final class Choice extends Item {
        public final String[] values;
        /** 보일 이름: 글의 번호(Integer), 어느 언어에서나 같은 이름은 글 그대로 */
        private final Object[] labels;
        public final String def;
        /** 고를 값 밖에 넣을 수 있는 정수의 범위 (커스텀). 없으면 둘 다 0 */
        public final int customMin, customMax;
        Choice(String key, int label, String[] values, Object[] labels, String def) {
            this(key, label, values, labels, def, 0, 0);
        }
        Choice(String key, int label, String[] values, Object[] labels, String def, int customMin, int customMax) {
            super(key, label);
            this.values = values; this.labels = labels; this.def = def; this.customMin = customMin; this.customMax = customMax;
        }

        /**
         * 고를 값 하나의 보일 이름.
         *
         * @param n values 의 자리
         * @return 앱의 언어로 된 이름 (언어마다 같은 이름은 그대로)
         */
        public String label(int n) { return labels[n] instanceof Integer ? Texts.get((Integer) labels[n]) : (String) labels[n]; }

        /**
         * 커스텀 정수를 받는지.
         *
         * @return customMax 가 0 보다 크면 true
         */
        public boolean custom() { return customMax > 0; }

        /**
         * 저장할 값: 고를 값(값 이름·보일 이름, 대소문자 무시)이면 그 값 이름, 커스텀 범위의 정수(뒤에 "Hz" 를 붙여도 된다)면 그 정수 글,
         * 배경색({@link #PHONE_COLOR})이면 직접 고른 {@code #RRGGBB} 를 읽히게 맞춘 글 ({@link BackgroundColor#pick}).
         *
         * @param text 사람이나 명령이 준 글 (앞뒤 빈칸은 뗀다)
         * @return 저장할 값. 받을 수 없으면 null
         */
        public String pick(String text) {
            String t = text.trim();
            for (int n = 0; n < values.length; n++) if (values[n].equalsIgnoreCase(t) || label(n).equals(t)) return values[n];
            if (key.equals(PHONE_COLOR)) return BackgroundColor.pick(t);
            if (!custom()) return null;
            String num = t.regionMatches(true, Math.max(0, t.length() - 2), "Hz", 0, 2) ? t.substring(0, t.length() - 2).trim() : t;
            if (!num.matches("\\d{1,4}")) return null;
            int v = Integer.parseInt(num);
            return v >= customMin && v <= customMax ? String.valueOf(v) : null;
        }
    }

    public static final List<Item> ITEMS = Arrays.asList(
            new Slider(PHONE_TEXT_SIZE, R.string.setting_phone_text, 12, 96, 1, 30, true, "px"),
            new Slider(CURSOR_SCALE, R.string.setting_cursor_scale, 0.5f, 2.5f, 0.1f, 1.0f, false, "×"),
            new Slider(MOUSE_SPEED, R.string.setting_mouse_speed, 0.3f, 4.0f, 0.1f, 1.6f, false, "×"),
            new Choice(TERM_FONT, R.string.setting_term_font, new String[]{"openmono", "d2coding", "mono"},
                    new Object[]{"OpenMono Nerd", "D2Coding", R.string.setting_font_mono}, "openmono"),
            new Choice(HANGUL_TOGGLE, R.string.setting_hangul_toggle, new String[]{"auto", "ctrl-space", "shift-space", "lang-key", "off"},
                    new Object[]{R.string.setting_toggle_auto, "Ctrl+Space", "Shift+Space", R.string.setting_toggle_lang_key, R.string.setting_off}, "auto"),
            new Choice(KEEP_AWAKE, R.string.setting_keep_awake, new String[]{"on", "off"}, new Object[]{R.string.setting_on, R.string.setting_off}, "on"),
            new Choice(PACESETTER, R.string.setting_pacesetter, new String[]{"on", "off"}, new Object[]{R.string.setting_on, R.string.setting_off}, "on"),
            new Choice(MONITOR_HZ, R.string.setting_monitor_hz, new String[]{"60", "120", "144"},
                    new Object[]{R.string.setting_hz_60, "120Hz", "144Hz"}, "120", MONITOR_HZ_MIN, MONITOR_HZ_MAX),
            new Choice(PHONE_SCREEN_OFF, R.string.setting_phone_screen_off, new String[]{"off", "1", "5"},
                    new Object[]{R.string.setting_off, R.string.setting_minute_1, R.string.setting_minute_5}, "off"),
            new Choice(CAMERA_FACING, R.string.setting_camera, new String[]{"front", "back", "off"},
                    new Object[]{R.string.setting_camera_front, R.string.setting_camera_back, R.string.setting_camera_off}, "front"),
            new Choice(CAMERA_ORIENTATION, R.string.setting_camera_orientation, new String[]{"landscape", "portrait"},
                    new Object[]{R.string.setting_landscape, R.string.setting_portrait}, "landscape"),
            new Choice(MIC_DEVICE, R.string.setting_mic, new String[]{"builtin", "mute"},
                    new Object[]{R.string.setting_mic_phone, R.string.setting_mic_mute}, "builtin"),
            new Choice(PHONE_COLOR, R.string.settings_pocketop_color, new String[]{BackgroundColor.BLACK, BackgroundColor.NAVY},
                    new Object[]{R.string.settings_color_black, R.string.settings_color_navy}, BackgroundColor.NAVY),
            new Choice(LANGUAGE, R.string.settings_language, new String[]{"auto", "en", "ko"},
                    new Object[]{R.string.settings_language_auto, Locale.ENGLISH.getDisplayLanguage(Locale.ENGLISH), Locale.KOREAN.getDisplayLanguage(Locale.KOREAN)}, "auto"),
            new Choice(SHELL_INPUT, R.string.setting_shell_input, new String[]{"on", "off"}, new Object[]{R.string.setting_on, R.string.setting_off}, "off"),
            new Choice(PHONE_FILES, R.string.setting_phone_files, new String[]{"on", "off"}, new Object[]{R.string.setting_on, R.string.setting_off}, "off"),
            new Choice(WIRELESS_AUTO_OFF, R.string.setting_wireless_auto_off, new String[]{"on", "off"}, new Object[]{R.string.setting_on, R.string.setting_off}, "on"),
            new Choice(WIRELESS_USE, R.string.setting_wireless_use, new String[]{"on", "off"}, new Object[]{R.string.setting_on, R.string.setting_off}, "on"),
            new Choice(AUTO_START, R.string.setting_auto_start, new String[]{"on", "off"}, new Object[]{R.string.setting_on, R.string.setting_off}, "on"),
            new Choice(UPDATE_CHANNEL, R.string.settings_channel, new String[]{"stable", "dev"},
                    new Object[]{R.string.settings_channel_stable, R.string.settings_channel_dev}, "stable")
    );

    /**
     * 저장된 언어. 우분투 프로세스에서도 부르므로 저장소를 고치는 생성자를 거치지 않는다.
     *
     * @param c 아무 Context
     * @return "auto"·"en"·"ko" ({@link #LANGUAGE})
     */
    public static String language(Context c) { return c.getSharedPreferences("pocketop", Context.MODE_PRIVATE).getString(LANGUAGE, "auto"); }

    /**
     * {@link #UPDATE_CHANNEL} 을 읽는다. 아무 스레드에서.
     *
     * @param c 아무 Context
     * @return "stable"·"dev"
     */
    public static String updateChannel(Context c) { return c.getSharedPreferences("pocketop", Context.MODE_PRIVATE).getString(UPDATE_CHANNEL, "stable"); }

    /**
     * {@link #WIRELESS_USE} 를 읽는다. 아무 스레드에서.
     *
     * @param c 아무 Context
     * @return 켜져 있으면 true
     */
    public static boolean wirelessUse(Context c) { return switchedOn(c, WIRELESS_USE); }

    /**
     * {@link #WIRELESS_AUTO_OFF} 를 읽는다. 아무 스레드에서.
     *
     * @param c 아무 Context
     * @return 켜져 있으면 true
     */
    public static boolean wirelessAutoOff(Context c) { return switchedOn(c, WIRELESS_AUTO_OFF); }

    /**
     * {@link #SHELL_INPUT} 을 읽는다. 아무 스레드에서.
     *
     * @param c 아무 Context
     * @return 켜져 있으면 true
     */
    public static boolean shellInput(Context c) { return switchedOn(c, SHELL_INPUT); }

    /**
     * {@link #AUTO_START} 를 읽는다 (부팅·업데이트 방송이 세션을 띄울지 정할 때).
     *
     * @param c 아무 Context
     * @return 켜져 있으면 true
     */
    public static boolean autoStart(Context c) { return switchedOn(c, AUTO_START); }


    private static boolean switchedOn(Context c, String key) { return "on".equals(c.getSharedPreferences("pocketop", Context.MODE_PRIVATE).getString(key, ((Choice) item(key)).def)); }

    /**
     * {@link #CAMERA_FACING} 에 둘 수 있는 열쇠 꼴인지: front·back·off, 그 뒤 ":" 와 영문·숫자 (렌즈), usb·usb:숫자.
     *
     * @param v 넣으려는 값
     * @return 맞는 꼴이면 true (null 이면 false)
     */
    public static boolean cameraKey(String v) { return v != null && v.matches("(front|back|usb)(:[a-z0-9]{1,16})?|off"); }

    /**
     * {@link #MIC_DEVICE} 에 둘 수 있는 열쇠 꼴인지: builtin·mute, 또는 "&lt;종류 숫자&gt;:&lt;이름&gt;" (이름 128자까지).
     *
     * @param v 넣으려는 값
     * @return 맞는 꼴이면 true (null 이면 false)
     */
    public static boolean micKey(String v) { return v != null && (v.equals("builtin") || v.equals("mute") || v.matches("\\d{1,3}:[^\\n]{0,128}")); }

    /**
     * 설정 가져오기의 규칙 ({@link SettingsFile#check}): pocketop 은 ITEMS(범위·고를 값)와 ITEMS 밖 키의 꼴,
     * moonlight 는 모두 글이고 PC 기록·화질 값이 읽히는 것만. 화면 상태(옛 판의 pcCursorHidden 등)는 옮기지 않는다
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
                case TERM_THEME: case HOME_TILES: case DESKTOP_PAGE_TILES: case HOME_TILES_WIDE: case DESKTOP_PAGE_TILES_WIDE:
                case SIDE_COLUMN: case FAVOURITES: case TILE_ICONS:
                case io.github.gjaku1031.pocketop.gui.AudioOut.PREF_TARGET:
                    return String.class;
                default: return null;
            }
        }

        @Override public boolean valid(String store, String key, Object v) {
            if (store.equals("moonlight")) {
                String s = (String) v;
                if (key.equals("pc")) return io.github.gjaku1031.pocketop.moonlight.StreamPc.fromJson(s) != null;
                if (key.equals("pcs")) return !io.github.gjaku1031.pocketop.moonlight.StreamPc.decodeList(s).isEmpty() || s.equals("[]");
                return io.github.gjaku1031.pocketop.moonlight.StreamSettings.valid(key.substring(4), s);
            }
            for (HomeSlots.Area a : HomeSlots.Area.values()) if (key.equals(a.key)) return HomeSlots.valid((String) v);
            if (key.equals(FAVOURITES)) return io.github.gjaku1031.pocketop.favourite.Favourites.valid((String) v);
            if (key.equals(TILE_ICONS)) return TileIcons.valid((String) v);
            if (key.equals(SIDE_COLUMN)) return v.equals("on") || v.equals("off");
            if (key.equals(TERM_THEME)) return !retiredValue(key, v);
            if (key.equals(PHONE_COLOR) && hexColor((String) v)) return true;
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

    /** 게스트의 /run/pocketop 이 되는 폴더 (filesDir 안). 어느 판이든 상주 서비스가 처음 뜰 때 만든다 ({@code command.CommandSocket}) */
    static final String RUN_DIR = ".wayland-rt";

    private final SharedPreferences p;

    /**
     * 앱 설정 저장소("pocketop")를 연다. 처음이면 사람마다 다른 처음 값을 적고, 없앤 기능의 값을 지운다 (디스크를 읽는다).
     *
     * @param c 아무 Context
     */
    public PocketopSettings(Context c) {
        p = c.getSharedPreferences("pocketop", Context.MODE_PRIVATE);
        firstValues(p, c.getFilesDir());
        dropRetired(p);
        carryPhoneColor(p);
    }

    /**
     * 처음 값이 사람마다 다른 설정을 한 번 정해 적는다: 홈 타일의 자리. 쓰던 사람은 모니터 타일이 있던 때의 자리,
     * 처음 깐 사람은 빈 글 = {@link HomeSlots} 의 처음 배치.
     * 앞 판이 남긴 것이 있으면 쓰던 사람이다: 저장된 설정 하나(v0.1.0 부터는 위젯 배치가 적혀 있었다), 또는 {@link #RUN_DIR} (그 앞의 판은 폴더만 남긴다).
     * 설치 시각은 보지 않는다: 앱 데이터를 지운 사람은 처음 깐 사람인데 시각은 남는다.
     * 한 번 정해 적어야 한다: 나중에 보면 누구나 쓰던 사람이다. 그래서 {@code PocketopApp} 이 이 앱이 폴더를 만들기 전에 저장소를 열고,
     * 생성자가 다른 설정보다 먼저 정한다. 이 값이 없던 때의 백업을 복원해도 이리로 와서 그때의 모습이 된다
     */
    static void firstValues(SharedPreferences p, File files) {
        if (p.contains(HOME_TILES)) return;
        boolean used = !p.getAll().isEmpty() || new File(files, RUN_DIR).isDirectory();
        p.edit().putString(HOME_TILES, used ? HomeSlots.HOME_WITH_MONITOR : "").apply();
    }

    /**
     * 배경색을 지금 고를 수 있는 값으로 잇는다 (0.6.0, 사용자 12-20): 없앤 미리 둔 색(짙은 회색·숲·자주)은 같은 색의 {@code #rrggbb} 로,
     * 너무 밝은 {@code #rrggbb}(손으로 고친 저장소, 옛 테마)는 읽히게 맞춘 색으로. 올렸다고 보이는 색이 바뀌지 않게. 바꿀 것이 없으면 적지 않는다
     *
     * @param p 앱 설정 저장소
     */
    static void carryPhoneColor(SharedPreferences p) {
        Object v = p.getAll().get(PHONE_COLOR);
        String now = v instanceof String ? (String) v : null, next = carriedColor(now);
        if (next != null && !next.equals(now)) p.edit().putString(PHONE_COLOR, next).apply();
    }

    /**
     * 저장되었거나 들어온 배경색 값을 지금의 값으로 ({@link #carryPhoneColor}·{@link #portable}).
     *
     * @param v 값 (null 이어도 된다)
     * @return 이을 값. 미리 둔 색이나 모르는 값이면 v 그대로
     */
    static String carriedColor(String v) {
        if (v == null) return null;
        String old = BackgroundColor.CARRIED.get(v);
        String hex = BackgroundColor.pick(old != null ? old : v);
        return hex != null ? hex : v;
    }

    /** 없앤 기능의 열쇠({@link #RETIRED})와 값({@link #retiredValue})을 지운다. 없으면 아무것도 적지 않는다 */
    static void dropRetired(SharedPreferences p) {
        SharedPreferences.Editor e = null;
        java.util.Map<String, ?> all = new java.util.HashMap<>(p.getAll());
        for (String key : all.keySet()) {
            if (!RETIRED.contains(key) && !retiredValue(key, all.get(key))) continue;
            if (e == null) e = p.edit();
            e.remove(key);
        }
        if (e != null) e.apply();
    }

    /**
     * 다른 기기나 다른 앱으로 옮길 설정 값 (설정 내보내기·가져오기, 다른 앱의 백업 가져오기): 없앤 기능의 열쇠와 값을 뺀 것.
     * 가져오는 쪽도 이것을 지나 옛 파일의 없앤 열쇠(배경 사진 따위)는 버린 것으로 알리지 않고 조용히 빠지고, 옛 배경색 이름은 같은 색으로 이어진다 ({@link #carriedColor}).
     *
     * @param stored 저장소 {@code pocketop} 의 값 모두
     * @return 뺀 사본
     */
    public static java.util.Map<String, Object> portable(java.util.Map<String, ?> stored) {
        java.util.Map<String, Object> out = new java.util.TreeMap<>(stored);
        out.keySet().removeAll(RETIRED);
        out.entrySet().removeIf(kv -> retiredValue(kv.getKey(), kv.getValue()));
        if (out.get(PHONE_COLOR) instanceof String) out.put(PHONE_COLOR, carriedColor((String) out.get(PHONE_COLOR)));
        return out;
    }

    /**
     * 열쇠로 설정 항목을 찾는다.
     *
     * @param key {@link #ITEMS} 에 있는 열쇠
     * @return 그 항목
     * @throws IllegalArgumentException ITEMS 에 없는 열쇠
     */
    public static Item item(String key) {
        for (Item i : ITEMS) if (i.key.equals(key)) return i;
        throw new IllegalArgumentException(key);
    }

    /**
     * 슬라이더 설정의 값. 저장된 것이 없으면 기본값.
     *
     * @param key {@link Slider} 의 열쇠
     * @return 값 (정수 슬라이더도 float 로)
     */
    public float getFloat(String key) {
        Slider s = (Slider) item(key);
        return s.integer ? p.getInt(key, (int) s.def) : p.getFloat(key, s.def);
    }

    /**
     * 슬라이더 설정에 적는다. 범위를 넘으면 자르고, 정수 슬라이더는 반올림한다.
     *
     * @param key {@link Slider} 의 열쇠
     * @param v   값
     */
    public void setFloat(String key, float v) {
        Slider s = (Slider) item(key);
        v = Math.max(s.min, Math.min(s.max, v));
        if (s.integer) p.edit().putInt(key, Math.round(v)).apply(); else p.edit().putFloat(key, v).apply();
    }

    /**
     * 폰 터미널 글자 크기.
     *
     * @return px (12~96)
     */
    public int phoneTextSize() { return (int) getFloat(PHONE_TEXT_SIZE); }

    /**
     * 폰 터미널 글자 크기를 적는다. 범위는 슬라이더 그대로 (넘으면 자른다).
     *
     * @param px 글자 크기 (px)
     */
    public void setPhoneTextSize(int px) { setFloat(PHONE_TEXT_SIZE, px); }

    /**
     * 고른 터미널 색 테마.
     *
     * @return 그 테마. 없거나 사라졌으면 기본 테마
     */
    public io.github.gjaku1031.pocketop.terminal.TermTheme termTheme() {
        return io.github.gjaku1031.pocketop.terminal.TermTheme.find(p.getString(TERM_THEME, ""));
    }
    /**
     * 터미널 색 테마를 적는다.
     *
     * @param name 테마 이름 ({@code terminal.TermTheme#BUILT_IN} 가운데 하나)
     */
    public void setTermTheme(String name) { p.edit().putString(TERM_THEME, name).apply(); }

    /**
     * 저장된 타일 자리.
     *
     * @param a 어느 페이지인지
     * @return {@link HomeSlots#save} 꼴의 글. 없으면 빈 글 = 처음 배치
     */
    public String tiles(HomeSlots.Area a) { return p.getString(a.key, ""); }
    /**
     * 타일 자리를 적는다.
     *
     * @param a 어느 페이지인지
     * @param v {@link HomeSlots#save} 의 글
     */
    public void setTiles(HomeSlots.Area a, String v) { p.edit().putString(a.key, v).apply(); }

    /**
     * 즐겨찾기 타일의 목록 ({@link #FAVOURITES}).
     *
     * @return 읽은 목록 (없으면 빈 것)
     */
    public io.github.gjaku1031.pocketop.favourite.Favourites favourites() { return io.github.gjaku1031.pocketop.favourite.Favourites.of(p.getString(FAVOURITES, "")); }
    /**
     * 즐겨찾기 타일의 목록을 적는다.
     *
     * @param f 새 목록
     */
    public void setFavourites(io.github.gjaku1031.pocketop.favourite.Favourites f) { p.edit().putString(FAVOURITES, f.save()).apply(); }

    /**
     * 홈 타일의 아이콘 이미지 ({@link #TILE_ICONS}).
     *
     * @return 타일 id → 그림 파일 (없으면 빈 것)
     */
    public TileIcons tileIcons() { return TileIcons.of(p.getString(TILE_ICONS, "")); }
    /**
     * 홈 타일의 아이콘 이미지를 적는다.
     *
     * @param t 새 표
     */
    public void setTileIcons(TileIcons t) { p.edit().putString(TILE_ICONS, t.save()).apply(); }

    /**
     * 폰 화면의 오른쪽 칸을 보이는지 ({@link #SIDE_COLUMN}).
     *
     * @return "off" 가 아니면 true (처음 값 켬)
     */
    public boolean sideColumn() { return !"off".equals(p.getString(SIDE_COLUMN, "on")); }
    /**
     * 폰 화면의 오른쪽 칸 보이기를 적는다.
     *
     * @param on 보이면 true
     */
    public void setSideColumn(boolean on) { p.edit().putString(SIDE_COLUMN, on ? "on" : "off").apply(); }

    /**
     * 폰 화면 모습의 저장된 글. 색·글꼴로 푸는 것은 화면 쪽({@code ui.PocketopLook#of})이 한다. 배경색 값의 뜻은 {@link BackgroundColor} 에 있다.
     *
     * @param colors     테마가 적은 색 ({@link #PHONE_COLORS} 의 글, 없으면 빈 글)
     * @param background 바탕색 ({@link #PHONE_COLOR}: 이름이나 {@code #rrggbb})
     * @param font       폰 화면 글꼴 이름 ({@link #PHONE_FONT})
     */
    public record Look(String colors, String background, String font) { }

    /** @return 폰 화면 모습의 저장된 글 */
    public Look look() {
        return new Look(p.getString(PHONE_COLORS, ""), getString(PHONE_COLOR), p.getString(PHONE_FONT, "default"));
    }

    /**
     * 개발자 옵션이 켜져 있는지 ({@link #DEVELOPER}).
     *
     * @return 켜져 있으면 true (처음 값 끔)
     */
    public boolean developer() { return p.getBoolean(DEVELOPER, false); }

    /**
     * 저장된 적이 있는지 (기본값과 구별: 예전 판에서 올라온 값 옮기기).
     *
     * @param key 열쇠
     * @return 저장소에 있으면 true
     */
    public boolean has(String key) { return p.contains(key); }

    /**
     * 선택 설정의 값. 저장된 것이 없으면 기본값.
     *
     * @param key {@link Choice} 의 열쇠
     * @return 저장된 값이나 기본값
     */
    public String getString(String key) { return p.getString(key, ((Choice) item(key)).def); }

    /**
     * 폰 화면 저절로 끄기 ({@link #PHONE_SCREEN_OFF}).
     *
     * @return 폰을 만지지 않은 분. 0 이면 끄지 않는다
     */
    public int phoneScreenOffMinutes() {
        String v = getString(PHONE_SCREEN_OFF);
        return v.equals("off") ? 0 : Integer.parseInt(v);
    }

    /**
     * 모니터 주사율 설정 ({@link #MONITOR_HZ}).
     *
     * @return Hz. {@link #MONITOR_HZ_OFF} 면 연결 순간 경주를 끈다
     */
    public int monitorHz() { return monitorHzOf(getString(MONITOR_HZ)); }

    /**
     * {@link #MONITOR_HZ} 글을 Hz 로.
     *
     * @param stored 저장된 글 (null 이어도 된다)
     * @return Hz. 받을 수 없는 글(손으로 고친 저장소)이면 기본값 120
     */
    public static int monitorHzOf(String stored) {
        Choice c = (Choice) item(MONITOR_HZ);
        String v = stored == null ? null : c.pick(stored);
        return Integer.parseInt(v != null ? v : c.def);
    }
    /**
     * 선택 설정에 적는다. 값을 검사하지 않는다: 부르는 쪽이 {@link Choice#pick} 으로 고른 값을 준다.
     *
     * @param key 열쇠
     * @param v   저장할 값
     */
    public void setString(String key, String v) { p.edit().putString(key, v).apply(); }

    /**
     * 고른 마이크 열쇠 ({@link #MIC_DEVICE}).
     *
     * @return 열쇠. 꼴이 틀리면(손으로 고친 저장소) "builtin"
     */
    public String micDevice() { String v = getString(MIC_DEVICE); return micKey(v) ? v : "builtin"; }

    /**
     * 고른 카메라 열쇠 ({@link #CAMERA_FACING}).
     *
     * @return 열쇠. 꼴이 틀리면 "front"
     */
    public String camera() { String v = getString(CAMERA_FACING); return cameraKey(v) ? v : "front"; }
}
