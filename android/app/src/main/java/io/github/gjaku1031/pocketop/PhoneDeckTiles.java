package io.github.gjaku1031.pocketop;

import io.github.gjaku1031.pocketop.camera.CameraChoice;
import io.github.gjaku1031.pocketop.camera.CameraList;
import io.github.gjaku1031.pocketop.media.MediaInUse;
import io.github.gjaku1031.pocketop.media.MicChoice;
import io.github.gjaku1031.pocketop.settings.DeckSettings;
import io.github.gjaku1031.pocketop.settings.HomeSlots;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.ui.TileGrid;

import java.util.ArrayList;
import java.util.List;

/**
 * 폰 덱 타일 (#484, 용어집 '타일'): {@link PhoneDeckState 묶음} → 페이지별 타일, 타일 누름 → 할 일 ({@link Action}).
 * 지금 보이는 페이지를 쥐고, 뒤로 갈 페이지를 안다. 타일 id 문자열은 이 안쪽만 안다: 짓는 곳과 누르는 곳이 같은 파일이다.
 * 할 일을 실제로 하는 쪽(뷰·Activity)은 {@code PhoneDeck}, 그리는 쪽은 {@link PhoneDeckPages}.
 * 안드로이드 클래스를 쓰지 않는다 (단위 시험).
 */
final class PhoneDeckTiles {
    /** LICENSES 는 설정 안의 라이선스 목록, LICENSE 는 그 가운데 하나의 글 (#15), REPORT 는 문제 보고 (#29) */
    enum Page { HOME, DESKTOP, AUDIO, MOONLIGHT, MIC, CAMERA, MONITOR, NOTICES, SETTINGS, LICENSES, LICENSE, REPORT, WIDGETS, MARKET }

    static final String I_POWER = "\uf011", I_SOUND = "\uf028";
    /** 카메라·마이크와 빗금(골라서 끔): 머리줄과 같은 글리프 ({@link MediaInUse#glyph}, 사용자 12-06) */
    static final String I_CAMERA = MediaInUse.glyph(MediaInUse.Kind.CAMERA, false),
            I_CAMERA_OFF = MediaInUse.glyph(MediaInUse.Kind.CAMERA, true),
            I_MIC = MediaInUse.glyph(MediaInUse.Kind.MIC, false),
            I_MIC_OFF = MediaInUse.glyph(MediaInUse.Kind.MIC, true);
    static final String I_UBUNTU = "\uf31b", I_MOON = "\uf11b",
            I_HOME = "\uf015", I_MOUSE = "\uf245", I_KEYBOARD = "\uf11c";
    /** ⓘ 모니터 타일 (#464): nf-md-information_outline */
    static final String I_INFO = "\udb80\udefd";
    /** 알림 타일 (#16): nf-fa-bell */
    static final String I_BELL = "\uf0f3";
    /** 설정 타일 (#15): nf-fa-gear */
    static final String I_GEAR = "\uf013";
    /** 마켓 타일 (#38): nf-md-store */
    static final String I_MARKET = "\udb81\udcdc";
    /** 무선 디버깅 타일 (#499): 켜짐 md-access-point-network, 꺼짐 md-access-point-network-off (내장 Nerd 글꼴) */
    static final String I_WIRELESS = "\udb80\udc02", I_WIRELESS_OFF = "\udb82\udfe1";
    /** 한 줄의 타일 수 (#464, 사용자 12-08 '한 줄에 셋'): 줄이 늘면 타일을 줄여 다 들어가게. 홈만 {@link HomeSlots#COLUMNS} 다 */
    static final int COLUMNS = 3;

    /** 홈 문라이트 타일의 문라이트 로고 (#318). {@code PhoneDeck} 이 한 번 읽는다 — 단위 시험에서는 null 이라 글자 아이콘으로 그린다 */
    static android.graphics.Bitmap moonLogo;

    /** 고르기 타일 id 머리: 마이크 장치, 카메라 장치 (뒤에 열쇠) */
    private static final String MIC_USE = "mic:use:", CAMERA_USE = "camera:use:";

    /** 지금 보이는 페이지. 묶음을 모으는 쪽은 읽기만 한다 */
    private Page page = Page.HOME;

    Page page() { return page; }

    /** 그 페이지를 보인다 (뷰는 {@code PhoneDeck.show} 가 바꾼다) */
    void go(Page p) { page = p; }

    /** 뒤로 갈 페이지: 소리·마이크·카메라는 데스크탑, 데스크탑·문라이트·모니터 정보는 홈. 홈이면 null */
    Page back() {
        switch (page) {
            case DESKTOP: case MOONLIGHT: case MONITOR: case NOTICES: case SETTINGS: case MARKET: return Page.HOME;
            case LICENSES: case REPORT: case WIDGETS: return Page.SETTINGS;
            case LICENSE: return Page.LICENSES;
            case AUDIO: case MIC: case CAMERA: return Page.DESKTOP;
            default: return null;
        }
    }

    /** 앱을 켜거나 다시 앞으로 올 때 폰이 보일 페이지: 모니터에 떠 있는 앱의 페이지 (#102) */
    static Page startPage(MonitorApp app) {
        return app == MonitorApp.DESKTOP ? Page.DESKTOP : Page.HOME;
    }

    /** 머리줄 제목 */
    static String title(Page p) {
        switch (p) {
            case DESKTOP: return Texts.get(R.string.home_desktop);
            case AUDIO: return Texts.get(R.string.deck_audio);
            case MIC: return Texts.get(R.string.deck_mic);
            case CAMERA: return Texts.get(R.string.deck_camera);
            case MOONLIGHT: return Texts.get(R.string.home_moonlight);
            case MONITOR: return MonitorSummary.title();
            case NOTICES: return Texts.get(R.string.home_notices);
            case SETTINGS: return Texts.get(R.string.home_settings);
            case LICENSES: case LICENSE: return Texts.get(R.string.settings_licenses);
            case REPORT: return Texts.get(R.string.settings_report);
            case WIDGETS: return Texts.get(R.string.widgets_title);
            case MARKET: return Texts.get(R.string.home_market);
            default: return "Pocketop";
        }
    }

    /**
     * 페이지별 타일. 마이크·카메라 페이지는 묶음이 그 목록을 담았을 때(그 페이지가 보일 때)만, 아니면 null
     * @param moonCapture 문라이트 페이지 위 띠의 잡기 타일
     */
    record Tiles(List<TileGrid.Tile> home, List<TileGrid.Tile> moonCapture, List<TileGrid.Tile> desktop,
                 List<TileGrid.Tile> mic, List<TileGrid.Tile> camera) { }

    /** 묶음 하나로 모든 페이지의 타일을 짓는다 */
    static Tiles tiles(PhoneDeckState s) {
        return new Tiles(homeTiles(s), captureTiles(s.mouse, s.keyboard), desktopTiles(s),
                s.mics == null ? null : micTiles(s.mics, s.micKey),
                s.cams == null ? null : cameraTiles(s.cams, s.cameraKey, s.orientation));
    }

    /**
     * 홈: 지금 있는 타일을 저장된 자리에 놓고 나머지 칸은 빈칸으로 (#27, 결정 58). 처음 배치와 자리 규칙은 {@link HomeSlots}
     */
    private static List<TileGrid.Tile> homeTiles(PhoneDeckState s) {
        java.util.Map<String, TileGrid.Tile> now = new java.util.LinkedHashMap<>();
        for (TileGrid.Tile t : availableHomeTiles(s)) now.put(t.id, t);
        List<TileGrid.Tile> out = new ArrayList<>();
        for (String id : HomeSlots.of(s.homeTiles).with(now.keySet()).cells(now.keySet())) out.add(id.isEmpty() ? TileGrid.Tile.blank() : now.get(id));
        return out;
    }

    /** 홈에 그린 타일 하나를 to 칸으로 옮긴 뒤 저장할 글 */
    static String moved(String saved, List<TileGrid.Tile> home, String id, int to) {
        List<String> ids = new ArrayList<>();
        for (TileGrid.Tile t : home) if (!t.isBlank()) ids.add(t.id);
        return HomeSlots.of(saved).with(ids).move(id, to).save();
    }

    /**
     * 홈에 놓을 수 있는 타일. 차례는 자리와 상관없다 (자리는 {@link HomeSlots}).
     * 우분투가 없으면 데스크탑 타일은 부제로 알리고 흐리게 (#303)
     */
    private static List<TileGrid.Tile> availableHomeTiles(PhoneDeckState s) {
        List<TileGrid.Tile> hs = new ArrayList<>();
        // 모니터 없이 폰 화면에서 쓰는 로컬 셸 (#101, 데스크탑이 깨졌을 때 고치는 곳)
        TileGrid.Tile t = new TileGrid.Tile("phoneterm", io.github.gjaku1031.pocketop.ui.Theme.I_PHONE, Texts.get(R.string.home_phone_terminal)); hs.add(t);
        t = new TileGrid.Tile("ubuntu", I_UBUNTU, Texts.get(R.string.home_desktop)); t.sub = "KDE Plasma"; t.on = s.app == MonitorApp.DESKTOP;
        if (s.headline.guest.unusable()) { t.sub = Texts.get(R.string.home_desktop_no_guest); t.dim = true; }   // 누르면 설정 › 우분투
        else if (!s.desktopUsable()) { t.sub = Texts.get(R.string.home_desktop_not_installed); t.dim = true; }
        else if (s.desktopFailed) { t.sub = Texts.get(R.string.home_desktop_failed); t.alert = true; }   // 모니터의 '멈췄어요' 안내와 같은 할 일 (#114)
        else if (!s.wireless) t.sub = Texts.get(R.string.home_desktop_wireless);   // 알리기만 한다: 이미 깐 데스크탑은 그대로 열린다 (결정 69)
        hs.add(t);
        if (s.moonLabel != null) { t = new TileGrid.Tile(DeckSettings.STREAMING_TILE, I_MOON, Texts.get(R.string.home_moonlight)); t.sub = s.moonLabel; t.on = s.app == MonitorApp.MOONLIGHT; t.image = moonLogo; hs.add(t); }   // 누르면 모니터에 띄우고 폰은 문라이트 페이지 (#229)
        // ⓘ 모니터 (#464 사용자 12-09). 정보 보기용이라 '손으로 누를 것만' 원칙의 예외 (ADR-0026). 누르면 모니터 정보 페이지
        t = new TileGrid.Tile("monitor", I_INFO, MonitorSummary.title()); t.sub = s.monitor.tileSub(); hs.add(t);
        // 종료 타일 (#496 사용자 12-09). 데스크탑 페이지의 '데스크탑 끄기'(같은 아이콘)와
        // 빨간색으로 가른다. 누르면 확인 없이 Deck 을 통째로 끈다 (DeckQuit). 우분투가 없어도 끌 수 있다
        t = new TileGrid.Tile("deckquit", I_POWER, Texts.get(R.string.home_quit)); t.color = io.github.gjaku1031.pocketop.ui.Theme.RED; hs.add(t);
        // 알림 타일 (#16, 결정 41): 안 읽은 수 배지, 답을 기다리는 요청이 있으면 강조색
        t = new TileGrid.Tile("notices", I_BELL, Texts.get(R.string.home_notices)); t.sub = s.notices.tileSub(); t.badge = s.notices.badge(); t.alert = s.notices.waiting() > 0; hs.add(t);
        t = new TileGrid.Tile("market", I_MARKET, Texts.get(R.string.home_market)); t.sub = MarketWords.tileSub(s.market); t.alert = MarketWords.alert(s.market); hs.add(t);   // #38, 결정 9
        hs.add(new TileGrid.Tile("settings", I_GEAR, Texts.get(R.string.home_settings)));   // #15, ADR-0035
        return hs;
    }

    /**
     * 마우스 · 키보드 잡기 타일: 데스크탑 페이지와 문라이트 페이지 위 띠가 같이 쓴다 (#391, ADR-0026 결정 2). 잡기가 꺼지면 문라이트에서
     * 되돌릴 길이 Ctrl+Alt+Shift+K 뿐이라, 다른 페이지의 키보드 타일을 찾아가야 했다
     */
    private static List<TileGrid.Tile> captureTiles(boolean mouseCapture, boolean keyboardCapture) {
        List<TileGrid.Tile> ts = new ArrayList<>();
        TileGrid.Tile t = new TileGrid.Tile("mouse", I_MOUSE, Texts.get(R.string.deck_mouse)); t.on = mouseCapture; t.sub = mouseCapture ? Texts.get(R.string.deck_captured) : Texts.get(R.string.deck_released); ts.add(t);
        t = new TileGrid.Tile("keyboard", I_KEYBOARD, Texts.get(R.string.deck_keyboard)); t.on = keyboardCapture; t.sub = keyboardCapture ? Texts.get(R.string.deck_captured) : Texts.get(R.string.deck_released); ts.add(t);
        return ts;
    }

    /**
     * 데스크탑 페이지 타일: 홈 · 마우스 · 키보드 · 소리 · 마이크 · 카메라 · 데스크탑 끄기. 데스크탑 로그는 설정의 로그 내보내기와 MCP log_read 로.
     * 한/영 타일은 없다: 한/영은 단축키로 바꾼다 (#293).
     * 데스크탑 끄기는 남긴다 (메인 12-07, ADR-0031 결정 2): 끄면 모니터는 '데스크탑 꺼짐' 안내, 우분투 데스크탑 타일로 다시 띄운다.
     * 마이크·카메라(#420)는 게스트 Chrome 화상회의의 마이크·웹캠이라 데스크탑 페이지에 따로 둔다 (사용자 12-06): 누르면 고르는 페이지,
     * 부제는 지금 고른 것. '무음'·'끄기' 를 골랐으면 빗금 아이콘
     */
    private static List<TileGrid.Tile> desktopTiles(PhoneDeckState s) {
        boolean micOff = MicChoice.MUTE.equals(s.micKey), cameraOff = CameraList.OFF.equals(s.cameraKey);
        List<TileGrid.Tile> bs = new ArrayList<>();
        bs.add(new TileGrid.Tile("home", I_HOME, Texts.get(R.string.deck_home)));
        bs.addAll(captureTiles(s.mouse, s.keyboard));
        TileGrid.Tile t = new TileGrid.Tile("audio", I_SOUND, Texts.get(R.string.deck_audio)); t.sub = s.audioNow == null ? Texts.get(R.string.deck_audio_default) : s.audioNow; bs.add(t);
        t = new TileGrid.Tile("mic", micOff ? I_MIC_OFF : I_MIC, Texts.get(R.string.deck_mic)); t.sub = micSub(s.micKey, s.headline.media.micNote != null); bs.add(t);
        t = new TileGrid.Tile("camera", cameraOff ? I_CAMERA_OFF : I_CAMERA, Texts.get(R.string.deck_camera));
        t.sub = cameraSub(s.cameraKey, s.orientation, s.headline.media.cameraNote != null); bs.add(t);
        bs.add(new TileGrid.Tile("desktopquit", I_POWER, Texts.get(R.string.deck_desktop_quit)));
        return bs;
    }

    /** 데스크탑 페이지 마이크 타일의 부제: 고른 것 ('폰 마이크', '무음', '블루투스 · Buds'). 빠져서 대신 쓰는 중이면 '… 없음 — 폰 마이크' */
    private static String micSub(String key, boolean fallback) {
        return fallback ? Texts.get(R.string.deck_mic_fallback, MicChoice.label(key)) : MicChoice.label(key);
    }

    /**
     * 데스크탑 페이지 카메라 타일의 부제: '전면 · 가로', '후면 초광각 · 세로'. 끄기는 방향 없이 '끔'. 빠져서 전면으로 쓰는 중이면 '… 없음 — 전면 · 가로'.
     * 이름은 카메라 열쇠에서 푼다 ({@link CameraList#label}): 이 페이지는 카메라 목록(Camera2)을 읽지 않는다
     */
    private static String cameraSub(String key, String orientation, boolean fallback) {
        if (CameraList.OFF.equals(key)) return Texts.get(R.string.deck_camera_off);
        String name = CameraList.label(key, java.util.Collections.emptyList());
        return (fallback ? Texts.get(R.string.deck_camera_fallback, name) : name) + " · " + ("portrait".equals(orientation) ? Texts.get(R.string.deck_portrait) : Texts.get(R.string.deck_landscape));
    }

    /**
     * 마이크 페이지 (#420, 사용자 12-06): 붙은 입력 장치 전부와 맨 끝 '무음'. 고른 것이 켜진(on) 타일. 고른 장치가 빠져 있으면 그 타일을
     * 흐리게 남겨 무엇을 골랐는지 보인다 (다시 붙으면 그것으로 돌아간다). 쓰는 중에 바꾸면 바로 바뀐다
     */
    private static List<TileGrid.Tile> micTiles(List<MicChoice.Entry> list, String choice) {
        List<TileGrid.Tile> ts = new ArrayList<>();
        boolean found = false;
        for (MicChoice.Entry e : list) {
            boolean mute = e.key.equals(MicChoice.MUTE);
            if (mute && !found && !choice.equals(MicChoice.MUTE)) ts.add(missing(MIC_USE + choice, I_MIC, MicChoice.label(choice), Texts.get(R.string.deck_mic_missing)));
            TileGrid.Tile t = new TileGrid.Tile(MIC_USE + e.key, mute ? I_MIC_OFF : I_MIC, e.label);
            t.on = e.key.equals(choice);
            found |= t.on;
            if (mute) t.sub = Texts.get(R.string.deck_mic_mute_note);
            ts.add(t);
        }
        return ts;
    }

    /**
     * 카메라 페이지 (#420, 사용자 12-06): 열 수 있는 카메라 전부(전면 · 후면 · 후면 초광각 · USB 카메라 …)와 '끄기', 그 뒤 가로 · 세로.
     * 고른 것이 켜진(on) 타일. 고른 카메라가 빠져 있으면 흐리게 남긴다. 카메라도 가로·세로도 쓰는 중에 바로 (가로·세로는 장치 크기를 그대로 두고 가운데에 넣는다, 다음에 열 때부터 그 크기).
     * 값은 {@link DeckSettings#CAMERA_FACING}·{@link DeckSettings#CAMERA_ORIENTATION}
     */
    private static List<TileGrid.Tile> cameraTiles(List<CameraList.Entry> list, String key, String orientation) {
        List<TileGrid.Tile> ts = new ArrayList<>();
        boolean found = false;
        for (CameraList.Entry e : list) {
            boolean off = e.key.equals(CameraList.OFF);
            if (off && !found && !key.equals(CameraList.OFF)) ts.add(missing(CAMERA_USE + key, I_CAMERA, CameraList.label(key, list), Texts.get(R.string.deck_camera_missing)));
            TileGrid.Tile t = new TileGrid.Tile(CAMERA_USE + e.key, off ? I_CAMERA_OFF : I_CAMERA, e.label);
            t.on = e.key.equals(key);
            found |= t.on;
            if (off) t.sub = Texts.get(R.string.deck_camera_off_note);
            ts.add(t);
        }
        boolean portrait = "portrait".equals(orientation);
        TileGrid.Tile t = new TileGrid.Tile("camera:landscape", I_CAMERA, Texts.get(R.string.deck_landscape)); t.on = !portrait; t.sub = CameraChoice.size(false); ts.add(t);
        t = new TileGrid.Tile("camera:portrait", I_CAMERA, Texts.get(R.string.deck_portrait)); t.on = portrait; t.sub = CameraChoice.size(true); ts.add(t);
        return ts;
    }

    // ================= 누름 → 할 일 =================
    /**
     * 타일을 누르면 할 일. 하는 쪽은 {@code PhoneDeck}: 페이지 옮기기는 그 페이지를 보이고, 앱 열기는 모니터 앱을 바꾼 뒤 그 페이지,
     * 고르기({@link Kind#PICK})는 설정 {@code key} 에 {@code value} 를 저장하고 설정 반영 표를 부른다
     */
    record Action(Kind kind, Page page, MonitorApp app, String key, String value) {
        enum Kind { NONE, PAGE, OPEN_APP, PHONE_TERMINAL, MOUSE, KEYBOARD, PICK, NOTICES, UBUNTU_SETTINGS, QUIT_DESKTOP, QUIT_DECK }

        /** 아무 일 없음 (모르는 타일) */
        static final Action NONE = of(Kind.NONE);

        static Action of(Kind k) { return new Action(k, null, null, null, null); }
        static Action page(Page p) { return new Action(Kind.PAGE, p, null, null, null); }
        static Action open(MonitorApp app, Page p) { return new Action(Kind.OPEN_APP, p, app, null, null); }
        static Action pick(String key, String value) { return new Action(Kind.PICK, null, null, key, value); }
    }

    /** 그 타일을 누르면 할 일 */
    Action press(TileGrid.Tile t) {
        switch (t.id) {
            case "phoneterm": return Action.of(Action.Kind.PHONE_TERMINAL);
            // 우분투·데스크탑 없음: 설치하는 곳으로 (#110)
            case "ubuntu": return t.dim ? Action.of(Action.Kind.UBUNTU_SETTINGS) : Action.open(MonitorApp.DESKTOP, Page.DESKTOP);
            case DeckSettings.STREAMING_TILE: return Action.open(MonitorApp.MOONLIGHT, Page.MOONLIGHT);   // 모니터에 띄우고 폰은 문라이트 페이지 (#229)
            case "desktopquit": return Action.of(Action.Kind.QUIT_DESKTOP);
            case "deckquit": return Action.of(Action.Kind.QUIT_DECK);   // 확인 없이 바로 (#496)
            case "notices": return Action.of(Action.Kind.NOTICES);   // 기다리는 요청이 있는지는 하는 쪽이 본다: 그새 왔거나 끝났을 수 있다
            case "audio": return Action.page(Page.AUDIO);
            case "mic": return Action.page(Page.MIC);
            case "camera": return Action.page(Page.CAMERA);
            case "monitor": return Action.page(Page.MONITOR);
            case "settings": return Action.page(Page.SETTINGS);
            case "market": return Action.page(Page.MARKET);
            case "home": return Action.page(Page.HOME);   // 폰 페이지만: 모니터 앱은 그대로 (대기 화면 없음, #102)
            case "mouse": return Action.of(Action.Kind.MOUSE);
            case "keyboard": return Action.of(Action.Kind.KEYBOARD);
            case "camera:landscape": return Action.pick(DeckSettings.CAMERA_ORIENTATION, "landscape");
            case "camera:portrait": return Action.pick(DeckSettings.CAMERA_ORIENTATION, "portrait");
            default:
                // 고른 장치가 빠진 흐린 타일을 다시 눌러도 그대로 (이미 고른 것을 다시 저장)
                if (t.id.startsWith(MIC_USE)) return Action.pick(DeckSettings.MIC_DEVICE, t.id.substring(MIC_USE.length()));
                if (t.id.startsWith(CAMERA_USE)) return Action.pick(DeckSettings.CAMERA_FACING, t.id.substring(CAMERA_USE.length()));
                return Action.NONE;
        }
    }

    /** 고른 장치가 빠졌을 때 남기는 흐린 켜진 타일 */
    private static TileGrid.Tile missing(String id, String icon, String label, String sub) {
        TileGrid.Tile t = new TileGrid.Tile(id, icon, label);
        t.on = true;
        t.dim = true;
        t.sub = sub;
        return t;
    }
}
