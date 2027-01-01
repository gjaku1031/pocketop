package io.github.gjaku1031.pocketop.screen.phone;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.camera.CameraChoice;
import io.github.gjaku1031.pocketop.camera.CameraList;
import io.github.gjaku1031.pocketop.childlimit.ChildProcessLimit;
import io.github.gjaku1031.pocketop.favourite.Favourite;
import io.github.gjaku1031.pocketop.headline.PhoneHeadline;
import io.github.gjaku1031.pocketop.media.MediaInUse;
import io.github.gjaku1031.pocketop.media.MicChoice;
import io.github.gjaku1031.pocketop.monitorapp.MonitorApp;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.settings.HomeSlots;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.ui.TileGrid;

import java.util.ArrayList;
import java.util.List;

/**
 * 폰 화면 타일 (용어집 '타일'): {@link PhoneScreenState 묶음} → 페이지별 타일, 타일 누름 → 할 일 ({@link Action}).
 * 지금 보이는 페이지를 쥐고, 뒤로 갈 페이지를 안다. 타일 id 문자열은 이 안쪽만 안다: 짓는 곳과 누르는 곳이 같은 파일이다.
 * 할 일을 실제로 하는 쪽(뷰·Activity)은 {@code PhoneScreen}, 그리는 쪽은 {@link PhoneScreenPages}.
 * 안드로이드 클래스를 쓰지 않는다 (단위 시험).
 */
public final class PhoneScreenTiles {
    /** LICENSES 는 설정 안의 라이선스 목록, LICENSE 는 그 가운데 하나의 글, REPORT 는 문제 보고 */
    public enum Page { HOME, DESKTOP, AUDIO, MOONLIGHT, MIC, CAMERA, NOTICES, SETTINGS, LICENSES, LICENSE, REPORT }

    static final String I_POWER = "\uf011", I_SOUND = "\uf028";
    /** 카메라·마이크와 빗금(골라서 끔): 머리줄과 같은 글리프 ({@link MediaInUse#glyph}, 사용자 12-06) */
    static final String I_CAMERA = MediaInUse.glyph(MediaInUse.Kind.CAMERA, false),
            I_CAMERA_OFF = MediaInUse.glyph(MediaInUse.Kind.CAMERA, true),
            I_MIC = MediaInUse.glyph(MediaInUse.Kind.MIC, false),
            I_MIC_OFF = MediaInUse.glyph(MediaInUse.Kind.MIC, true);
    public static final String I_UBUNTU = "\uf31b", I_MOON = "\uf11b",
            I_HOME = "\uf015", I_MOUSE = "\uf245", I_KEYBOARD = "\uf11c";
    /** 폰 출력(둘째 화면) 타일의 id */
    static final String PHONE_OUTPUT = "phoneoutput";
    /** 폰 출력 타일 (겹친 화면 둘) */
    static final String I_PHONE_OUTPUT = "\uf24d";
    /** 알림 타일: nf-fa-bell */
    static final String I_BELL = "\uf0f3";
    /** 설정 타일: nf-fa-gear */
    static final String I_GEAR = "\uf013";
    /** 무선 디버깅 타일: 켜짐 md-access-point-network, 꺼짐 md-access-point-network-off (내장 Nerd 글꼴) */
    public static final String I_WIRELESS = "\udb80\udc02", I_WIRELESS_OFF = "\udb82\udfe1";

    /** 고르기 타일 id 머리: 마이크 장치, 카메라 장치 (뒤에 열쇠) */
    private static final String MIC_USE = "mic:use:", CAMERA_USE = "camera:use:";

    /** 지금 보이는 페이지. 묶음을 모으는 쪽은 읽기만 한다 */
    private Page page = Page.HOME;

    Page page() { return page; }

    /** 그 페이지를 보인다 (뷰는 {@code PhoneScreen.show} 가 바꾼다) */
    void go(Page p) { page = p; }

    /** 뒤로 갈 페이지: 소리·마이크·카메라는 데스크탑, 데스크탑·문라이트는 홈. 홈이면 null */
    Page back() {
        switch (page) {
            case DESKTOP: case MOONLIGHT: case NOTICES: case SETTINGS: return Page.HOME;
            case LICENSES: case REPORT: return Page.SETTINGS;
            case LICENSE: return Page.LICENSES;
            case AUDIO: case MIC: case CAMERA: return Page.DESKTOP;
            default: return null;
        }
    }

    /** 앱을 켜거나 다시 앞으로 올 때 폰이 보일 페이지: 모니터에 떠 있는 앱의 페이지 */
    static Page startPage(MonitorApp app) {
        return app == MonitorApp.DESKTOP ? Page.DESKTOP : Page.HOME;
    }

    /** 머리줄 제목 */
    static String title(Page p) {
        switch (p) {
            case DESKTOP: return Texts.get(R.string.home_desktop);
            case AUDIO: return Texts.get(R.string.pocketop_audio);
            case MIC: return Texts.get(R.string.pocketop_mic);
            case CAMERA: return Texts.get(R.string.pocketop_camera);
            case MOONLIGHT: return Texts.get(R.string.home_moonlight);
            case NOTICES: return Texts.get(R.string.home_notices);
            case SETTINGS: return Texts.get(R.string.home_settings);
            case LICENSES: case LICENSE: return Texts.get(R.string.settings_licenses);
            case REPORT: return Texts.get(R.string.settings_report);
            default: return "Pocketop";
        }
    }

    /**
     * 페이지별 타일. 마이크·카메라 페이지는 묶음이 그 목록을 담았을 때(그 페이지가 보일 때)만, 아니면 null
     */
    public record Tiles(List<TileGrid.Tile> home, List<TileGrid.Tile> desktop,
                 List<TileGrid.Tile> mic, List<TileGrid.Tile> camera) { }

    /**
     * 묶음 하나로 모든 페이지의 타일을 짓는다
     *
     * @param s 폰 화면 상태 묶음
     * @return 페이지마다의 타일
     */
    public static Tiles tiles(PhoneScreenState s) {
        return new Tiles(placed(HomeSlots.Area.HOME.when(s.side), s.homeTiles, availableHomeTiles(s)),
                placed(HomeSlots.Area.DESKTOP.when(s.side), s.desktopTiles, desktopTiles(s)),
                s.mics == null ? null : micTiles(s.mics, s.micKey),
                s.cams == null ? null : cameraTiles(s.cams, s.cameraKey, s.orientation));
    }

    /**
     * 지금 있는 타일을 저장된 자리에 놓고 그 사이의 칸은 빈칸으로 (결정 58). 처음 배치와 자리 규칙은 {@link HomeSlots}
     */
    private static List<TileGrid.Tile> placed(HomeSlots.Area area, String saved, List<TileGrid.Tile> available) {
        java.util.Map<String, TileGrid.Tile> now = new java.util.LinkedHashMap<>();
        for (TileGrid.Tile t : available) now.put(t.id, t);
        List<TileGrid.Tile> out = new ArrayList<>();
        for (String id : HomeSlots.of(area, saved).with(now.keySet()).cells(now.keySet())) out.add(id.isEmpty() ? TileGrid.Tile.blank() : now.get(id));
        return out;
    }

    /**
     * 둘째 화면 타일을 홈에 넣었는지.
     *
     * @param saved 저장된 홈의 자리 ({@link HomeSlots#save})
     * @return 자리가 있으면 true
     */
    static boolean placedPhoneOutput(String saved) { return java.util.Arrays.asList(saved.split(",")).contains(PHONE_OUTPUT); }

    /**
     * 그린 타일과 같은 타일을 지금 스레드의 언어로 지은 것. 폰 화면에 그려 둔 글은 폰의 언어라 터미널에 그대로 낼 수 없다
     *
     * @param drawn 그린 타일들
     * @param now   지금 지은 타일
     * @return drawn 의 차례로. 그새 없어진 타일은 그린 것 그대로
     */
    static List<TileGrid.Tile> reworded(List<TileGrid.Tile> drawn, Tiles now) {
        java.util.Map<String, TileGrid.Tile> byId = new java.util.HashMap<>();
        for (TileGrid.Tile t : now.home()) byId.put(t.id, t);
        for (TileGrid.Tile t : now.desktop()) byId.put(t.id, t);
        List<TileGrid.Tile> out = new ArrayList<>();
        for (TileGrid.Tile t : drawn) out.add(byId.getOrDefault(t.id, t));
        return out;
    }

    /** 사람이 아이콘 이미지를 고른 홈 타일에 그 그림의 이름을 단다 (사용자 12-15). 빈칸은 그대로 */
    static List<TileGrid.Tile> imaged(List<TileGrid.Tile> tiles, io.github.gjaku1031.pocketop.settings.TileIcons icons) {
        if (icons.isEmpty()) return tiles;
        for (TileGrid.Tile t : tiles) if (!t.isBlank()) t.image = icons.file(t.id);
        return tiles;
    }

    /** 그린 타일 하나를 to 칸으로 옮긴 뒤 저장할 글 */
    static String moved(HomeSlots.Area area, String saved, List<TileGrid.Tile> shown, String id, int to) {
        return HomeSlots.of(area, saved).with(ids(shown)).move(id, to).save();
    }

    /** 그린 타일을 그 차례대로 빈칸 없이 채운 자리 (오른쪽 칸을 처음 끌 때) */
    static String filled(HomeSlots.Area area, List<TileGrid.Tile> shown) { return HomeSlots.filled(area, ids(shown)).save(); }

    private static List<String> ids(List<TileGrid.Tile> shown) {
        List<String> ids = new ArrayList<>();
        for (TileGrid.Tile t : shown) if (!t.isBlank()) ids.add(t.id);
        return ids;
    }

    /**
     * 데스크탑 타일의 한도 부제: "안 풀림" 과 "풀렸는지 모름" 을 가르고, 푸는 길을 붙인다 (무선 디버깅, 14 이상은 개발자 옵션도).
     * 무선 디버깅이 켜져 있으면 부르지 않는다 (모니터를 꽂을 때 풀린다)
     */
    private static String limitSub(PhoneScreenGather.DesktopLimit l) {
        String way = Texts.get(l.developer() ? R.string.home_desktop_way_both : R.string.home_desktop_way_wireless);
        return Texts.get(l.gate() == ChildProcessLimit.Gate.LIMITED ? R.string.home_desktop_limit_on : R.string.home_desktop_limit_unknown, way);
    }

    /**
     * 홈에 놓을 수 있는 타일. 차례는 자리와 상관없다 (자리는 {@link HomeSlots}).
     * 우분투가 없으면 데스크탑 타일은 부제로 알리고 흐리게
     */
    private static List<TileGrid.Tile> availableHomeTiles(PhoneScreenState s) {
        List<TileGrid.Tile> hs = new ArrayList<>();
        // 모니터 없이 폰 화면에서 쓰는 로컬 셸 (데스크탑이 깨졌을 때 고치는 곳)
        TileGrid.Tile t = new TileGrid.Tile("phoneterm", io.github.gjaku1031.pocketop.ui.Theme.I_PHONE, Texts.get(R.string.home_phone_terminal)); hs.add(t);
        t = new TileGrid.Tile("ubuntu", I_UBUNTU, Texts.get(R.string.home_desktop)); t.sub = "KDE Plasma"; t.on = s.app == MonitorApp.DESKTOP;
        if (s.headline.guest == PhoneHeadline.Guest.IMPOSSIBLE) { t.sub = Texts.get(R.string.home_desktop_impossible); t.dim = true; }
        else if (cut(s.headline)) { t.sub = s.headline.cut.tile(); t.dim = true; if (s.headline.cut.stopped()) t.source = s.headline.cut; }   // 누르면 이어서 설치. 끄지 못한 것이면 설정 › 우분투
        else if (s.headline.guest == PhoneHeadline.Guest.INSTALLING) { t.sub = installing(s.walk); t.dim = true; }   // 누르면 진행이 보이는 설정 › 우분투
        else if (s.headline.guest.unusable()) { t.sub = Texts.get(R.string.home_desktop_no_guest); t.dim = true; }   // 누르면 설정 › 우분투
        else if (!s.desktopUsable()) { t.sub = Texts.get(R.string.home_desktop_not_installed); t.dim = true; }
        // Windows 프로그램 준비 (앞 판에서 켠 Wine 마저 깔기): 도는 동안 데스크탑은 끝날 때까지 기다린다. 진행은 상시 알림에
        else if (s.wine == PhoneScreenGather.Wine.PREPARING) t.sub = Texts.get(R.string.notice_wine_preparing);
        else if (s.wine == PhoneScreenGather.Wine.FAILED) { t.sub = Texts.get(R.string.home_desktop_wine_failed); t.alert = true; }
        else if (s.desktopFailed) { t.sub = Texts.get(R.string.home_desktop_failed); t.alert = true; }   // 모니터의 '멈췄어요' 안내와 같은 할 일
        else if (s.desktopLimit.gate() != ChildProcessLimit.Gate.OPEN) t.sub = limitSub(s.desktopLimit);   // 알리기만 한다: 이미 깐 데스크탑은 그대로 열린다 (결정 69)
        hs.add(t);
        // 둘째 화면 타일은 사람이 홈의 빈칸을 눌러 넣은 것만 선다 (FavouriteDesk.add): 쓰던 사람의 홈에 저절로 끼어들지 않는다
        if (placedPhoneOutput(s.homeTiles)) {
            t = new TileGrid.Tile(PHONE_OUTPUT, I_PHONE_OUTPUT, Texts.get(R.string.home_phone_output));
            t.dim = !s.desktopUsable();
            t.sub = Texts.get(t.dim ? R.string.favourite_desktop_missing : R.string.home_phone_output_sub);
            hs.add(t);
        }
        if (s.moonLabel != null) { t = new TileGrid.Tile(PocketopSettings.STREAMING_TILE, I_MOON, Texts.get(R.string.home_moonlight)); t.sub = s.moonLabel; t.on = s.app == MonitorApp.MOONLIGHT; hs.add(t); }   // 누르면 모니터에 띄우고 폰은 문라이트 페이지
        // 종료 타일 (사용자 12-09). 데스크탑 페이지의 '데스크탑 끄기'(같은 아이콘)와
        // 빨간색으로 가른다. 누르면 확인 없이 Pocketop 을 통째로 끈다 (PocketopQuit). 우분투가 없어도 끌 수 있다
        t = new TileGrid.Tile("pocketopquit", I_POWER, Texts.get(R.string.home_quit)); t.color = TileGrid.BAD; hs.add(t);
        // 알림 타일 (결정 41): 안 읽은 수 배지, 답을 기다리는 요청이 있으면 강조색
        t = new TileGrid.Tile("notices", I_BELL, Texts.get(R.string.home_notices)); t.sub = s.notices.tileSub(); t.badge = s.notices.badge(); t.alert = s.notices.waiting() > 0; hs.add(t);
        hs.add(new TileGrid.Tile("settings", I_GEAR, Texts.get(R.string.home_settings)));   // ADR-0035
        for (Favourite f : s.mine.list().all()) hs.add(favouriteTile(f, s));
        return hs;
    }

    /**
     * 쓰는 사람이 만든 타일 (결정 64). 지금 할 수 없으면 부제에 까닭을 적고 흐리게. 흐려도 눌린다: 누르면 같은 까닭을 머리줄로 알린다.
     * 앱의 타일과 같은 테두리다: 점선은 남이 만든 것의 표시다
     */
    private static TileGrid.Tile favouriteTile(Favourite f, PhoneScreenState s) {
        TileGrid.Tile t = new TileGrid.Tile(f.id(), f.glyph(), f.name());
        t.source = f;
        if (f.icon().isEmpty() && !f.picture().isEmpty()) t.picture = f.picture();
        String resting = resting(f, s);
        if (s.mine.runs().running().contains(f.id())) {
            t.on = true;
            t.sub = Texts.get(f.kind() == Favourite.Kind.APP ? R.string.favourite_opening : R.string.favourite_running);
        } else if (resting != null) {
            t.sub = resting;
            t.dim = true;
        } else if (s.mine.runs().failed().containsKey(f.id())) {
            t.sub = s.mine.runs().failed().get(f.id());
            t.alert = true;
        } else if (f.kind() == Favourite.Kind.KEYS && !f.name().equals(f.value())) {
            t.sub = f.value();
        } else if (f.kind() == Favourite.Kind.PC) {
            t.sub = Texts.get(R.string.home_moonlight);
        } else if (f.kind() == Favourite.Kind.PHONE_SCREEN && s.mine.phoneDark() != null) {
            t.sub = s.mine.phoneDark();
            t.on = true;
        }
        return t;
    }

    private static String installing(io.github.gjaku1031.pocketop.guest.UbuntuSetup.Walk w) {
        return w == null ? Texts.get(R.string.home_desktop_installing) : Texts.get(R.string.home_desktop_installing_step, w.step(), w.of());
    }

    private static String noUbuntu(PhoneScreenState s) {
        if (cut(s.headline)) return s.headline.cut.title();
        return Texts.get(s.headline.guest == PhoneHeadline.Guest.INSTALLING ? R.string.notice_installing : R.string.favourite_no_ubuntu);
    }

    /** 이어서 할 수 있는 설치가 멈춰 있다 */
    private static boolean cut(PhoneHeadline.State h) { return h.guest == PhoneHeadline.Guest.INTERRUPTED && h.cut != null; }

    /**
     * 머리줄을 누르면 할 일. 우분투가 없다거나 설치가 멈췄다고 말할 때만 있고, 데스크탑 타일을 누른 것과 같다.
     * 다른 글이 함께 있으면 설정 › 우분투만 연다: 그 글을 누른 것일 수 있어 설치를 시작하지 않는다.
     *
     * @param h     머리줄이 읽는 값
     * @param alone 머리줄에 그 글만 있으면 true
     * @return 할 일. 없으면 {@link Action#NONE}
     */
    static Action pressHeadline(PhoneHeadline.State h, boolean alone) {
        if (alone && cut(h) && h.cut.stopped()) return Action.of(Action.Kind.UBUNTU_CONTINUE);
        return h.guest == PhoneHeadline.Guest.MISSING || h.guest == PhoneHeadline.Guest.INTERRUPTED ? Action.of(Action.Kind.UBUNTU_SETTINGS) : Action.NONE;
    }

    /** 이 타일이 지금 할 수 없는 까닭. 할 수 있으면 null. 모니터에 달린 것(단축키가 갈 곳)은 누를 때 본다 */
    static String resting(Favourite f, PhoneScreenState s) {
        switch (f.kind()) {
            case APP:
                if (s.headline.guest.unusable()) return noUbuntu(s);
                return s.desktopUsable() ? null : Texts.get(R.string.favourite_desktop_missing);
            case COMMAND: return s.headline.guest.unusable() ? noUbuntu(s) : null;
            case PC:
                return s.mine.pcs().contains(f.value()) ? null : Texts.get(R.string.favourite_pc_gone);
            default: return null;
        }
    }

    /**
     * 새 타일이 cell 칸에 선 홈의 자리들 (저장할 것만). 오른쪽 칸을 켰을 때와 껐을 때의 자리는 따로다: 다른 쪽에도 자리를 정해 둔다.
     * 그러지 않으면 먼저 만든 타일을 지울 때 뒤의 것이 당겨진다. 껐을 때의 자리는 끈 적이 있을 때만 있다
     * @param shown 지금 그린 홈의 타일
     * @param cell  설 칸. 0 보다 작으면 옮기지 않고 빈 자리에 (명령 {@code favourite add})
     */
    static java.util.Map<HomeSlots.Area, String> added(java.util.function.Function<HomeSlots.Area, String> saved, boolean side, List<TileGrid.Tile> shown, String id, int cell) {
        List<String> all = ids(shown);
        all.add(id);
        java.util.Map<HomeSlots.Area, String> out = new java.util.EnumMap<>(HomeSlots.Area.class);
        for (HomeSlots.Area a : new HomeSlots.Area[]{HomeSlots.Area.HOME, HomeSlots.Area.HOME_WIDE}) {
            if (a == HomeSlots.Area.HOME_WIDE && saved.apply(a).isEmpty()) continue;
            HomeSlots s = HomeSlots.of(a, saved.apply(a)).with(all);
            out.put(a, (cell >= 0 && a == HomeSlots.Area.HOME.when(side) ? s.move(id, cell) : s).save());
        }
        return out;
    }

    /** 지운 타일의 자리를 비운 홈의 자리들 (저장할 것만) */
    static java.util.Map<HomeSlots.Area, String> removed(java.util.function.Function<HomeSlots.Area, String> saved, String id) {
        java.util.Map<HomeSlots.Area, String> out = new java.util.EnumMap<>(HomeSlots.Area.class);
        for (HomeSlots.Area a : new HomeSlots.Area[]{HomeSlots.Area.HOME, HomeSlots.Area.HOME_WIDE})
            if (!saved.apply(a).isEmpty()) out.put(a, HomeSlots.of(a, saved.apply(a)).without(id).save());
        return out;
    }

    /**
     * 데스크탑 페이지 타일 (차례는 자리와 상관없다, {@link HomeSlots.Area#DESKTOP}): 홈 · 마우스 · 키보드 · 소리 · 마이크 · 카메라 · 데스크탑 끄기. 데스크탑 로그는 설정의 로그 내보내기와 pocketop log read 로.
     * 한/영 타일은 없다: 한/영은 단축키로 바꾼다.
     * 데스크탑 끄기는 남긴다 (메인 12-07, ADR-0031 결정 2): 끄면 모니터는 '데스크탑 꺼짐' 안내, 우분투 데스크탑 타일로 다시 띄운다.
     * 마이크·카메라는 게스트 Chrome 화상회의의 마이크·웹캠이라 데스크탑 페이지에 따로 둔다 (사용자 12-06): 누르면 고르는 페이지,
     * 부제는 지금 고른 것. '무음'·'끄기' 를 골랐으면 빗금 아이콘
     */
    private static List<TileGrid.Tile> desktopTiles(PhoneScreenState s) {
        boolean micOff = MicChoice.MUTE.equals(s.micKey), cameraOff = CameraList.OFF.equals(s.cameraKey);
        List<TileGrid.Tile> bs = new ArrayList<>();
        bs.add(new TileGrid.Tile("home", I_HOME, Texts.get(R.string.pocketop_home)));
        TileGrid.Tile t = new TileGrid.Tile("mouse", I_MOUSE, Texts.get(R.string.pocketop_mouse)); t.on = s.mouse; t.sub = captured(s.mouse); bs.add(t);
        t = new TileGrid.Tile("keyboard", I_KEYBOARD, Texts.get(R.string.pocketop_keyboard)); t.on = s.keyboard; t.sub = captured(s.keyboard); bs.add(t);
        t = new TileGrid.Tile("audio", I_SOUND, Texts.get(R.string.pocketop_audio)); t.sub = s.audioNow == null ? Texts.get(R.string.pocketop_audio_default) : s.audioNow; bs.add(t);
        t = new TileGrid.Tile("mic", micOff ? I_MIC_OFF : I_MIC, Texts.get(R.string.pocketop_mic)); t.sub = micSub(s.micKey, s.headline.media.micNote != null); bs.add(t);
        t = new TileGrid.Tile("camera", cameraOff ? I_CAMERA_OFF : I_CAMERA, Texts.get(R.string.pocketop_camera));
        t.sub = cameraSub(s.cameraKey, s.orientation, s.headline.media.cameraNote != null); bs.add(t);
        bs.add(new TileGrid.Tile("desktopquit", I_POWER, Texts.get(R.string.pocketop_desktop_quit)));
        return bs;
    }

    /**
     * 마우스·키보드를 잡고 있는지. 문라이트 페이지의 단추도 이 말로 읽힌다
     *
     * @param on 잡고 있으면 참
     * @return 글 (앱 언어)
     */
    public static String captured(boolean on) { return Texts.get(on ? R.string.pocketop_captured : R.string.pocketop_released); }

    /** 데스크탑 페이지 마이크 타일의 부제: 고른 것 ('폰 마이크', '무음', '블루투스 · Buds'). 빠져서 대신 쓰는 중이면 '… 없음 — 폰 마이크' */
    private static String micSub(String key, boolean fallback) {
        return fallback ? Texts.get(R.string.pocketop_mic_fallback, MicChoice.label(key)) : MicChoice.label(key);
    }

    /**
     * 데스크탑 페이지 카메라 타일의 부제: '전면 · 가로', '후면 초광각 · 세로'. 끄기는 방향 없이 '끔'. 빠져서 전면으로 쓰는 중이면 '… 없음 — 전면 · 가로'.
     * 이름은 카메라 열쇠에서 푼다 ({@link CameraList#label}): 이 페이지는 카메라 목록(Camera2)을 읽지 않는다
     */
    private static String cameraSub(String key, String orientation, boolean fallback) {
        if (CameraList.OFF.equals(key)) return Texts.get(R.string.pocketop_camera_off);
        String name = CameraList.label(key, java.util.Collections.emptyList());
        return (fallback ? Texts.get(R.string.pocketop_camera_fallback, name) : name) + " · " + ("portrait".equals(orientation) ? Texts.get(R.string.pocketop_portrait) : Texts.get(R.string.pocketop_landscape));
    }

    /**
     * 마이크 페이지 (사용자 12-06): 붙은 입력 장치 전부와 맨 끝 '무음'. 고른 것이 켜진(on) 타일. 고른 장치가 빠져 있으면 그 타일을
     * 흐리게 남겨 무엇을 골랐는지 보인다 (다시 붙으면 그것으로 돌아간다). 쓰는 중에 바꾸면 바로 바뀐다
     */
    private static List<TileGrid.Tile> micTiles(List<MicChoice.Entry> list, String choice) {
        List<TileGrid.Tile> ts = new ArrayList<>();
        boolean found = false;
        for (MicChoice.Entry e : list) {
            boolean mute = e.key.equals(MicChoice.MUTE);
            if (mute && !found && !choice.equals(MicChoice.MUTE)) ts.add(missing(MIC_USE + choice, I_MIC, MicChoice.label(choice), Texts.get(R.string.pocketop_mic_missing)));
            TileGrid.Tile t = new TileGrid.Tile(MIC_USE + e.key, mute ? I_MIC_OFF : I_MIC, e.label);
            t.on = e.key.equals(choice);
            found |= t.on;
            if (mute) t.sub = Texts.get(R.string.pocketop_mic_mute_note);
            ts.add(t);
        }
        return ts;
    }

    /**
     * 카메라 페이지 (사용자 12-06): 열 수 있는 카메라 전부(전면 · 후면 · 후면 초광각 · USB 카메라 …)와 '끄기', 그 뒤 가로 · 세로.
     * 고른 것이 켜진(on) 타일. 고른 카메라가 빠져 있으면 흐리게 남긴다. 카메라도 가로·세로도 쓰는 중에 바로 (가로·세로는 장치 크기를 그대로 두고 가운데에 넣는다, 다음에 열 때부터 그 크기).
     * 값은 {@link PocketopSettings#CAMERA_FACING}·{@link PocketopSettings#CAMERA_ORIENTATION}
     */
    private static List<TileGrid.Tile> cameraTiles(List<CameraList.Entry> list, String key, String orientation) {
        List<TileGrid.Tile> ts = new ArrayList<>();
        boolean found = false;
        for (CameraList.Entry e : list) {
            boolean off = e.key.equals(CameraList.OFF);
            if (off && !found && !key.equals(CameraList.OFF)) ts.add(missing(CAMERA_USE + key, I_CAMERA, CameraList.label(key, list), Texts.get(R.string.pocketop_camera_missing)));
            TileGrid.Tile t = new TileGrid.Tile(CAMERA_USE + e.key, off ? I_CAMERA_OFF : I_CAMERA, e.label);
            t.on = e.key.equals(key);
            found |= t.on;
            if (off) t.sub = Texts.get(R.string.pocketop_camera_off_note);
            ts.add(t);
        }
        boolean portrait = "portrait".equals(orientation);
        TileGrid.Tile t = new TileGrid.Tile("camera:landscape", I_CAMERA, Texts.get(R.string.pocketop_landscape)); t.on = !portrait; t.sub = CameraChoice.size(false); ts.add(t);
        t = new TileGrid.Tile("camera:portrait", I_CAMERA, Texts.get(R.string.pocketop_portrait)); t.on = portrait; t.sub = CameraChoice.size(true); ts.add(t);
        return ts;
    }

    // ================= 누름 → 할 일 =================
    /**
     * 타일을 누르면 할 일. 하는 쪽은 {@code PhoneScreen}: 페이지 옮기기는 그 페이지를 보이고, 앱 열기는 모니터 앱을 바꾼 뒤 그 페이지,
     * 고르기({@link Kind#PICK})는 설정 {@code key} 에 {@code value} 를 저장하고 설정 반영 표를 부른다. 즐겨찾기는 {@code key} 가 타일의 id 다
     */
    record Action(Kind kind, Page page, MonitorApp app, String key, String value) {
        enum Kind { NONE, PAGE, OPEN_APP, PHONE_TERMINAL, MOUSE, KEYBOARD, /** 폰 출력 켜고 끄기 */ PHONE_OUTPUT, PICK, NOTICES, UBUNTU_SETTINGS, /** 멈춘 설치를 이어서 */ UBUNTU_CONTINUE, QUIT_DESKTOP, QUIT_POCKETOP, /** 쓰는 사람이 만든 타일 ({@link FavouriteDesk}) */ FAVOURITE }

        /** 아무 일 없음 (모르는 타일) */
        static final Action NONE = of(Kind.NONE);

        static Action of(Kind k) { return new Action(k, null, null, null, null); }
        static Action page(Page p) { return new Action(Kind.PAGE, p, null, null, null); }
        static Action open(MonitorApp app, Page p) { return new Action(Kind.OPEN_APP, p, app, null, null); }
        static Action pick(String key, String value) { return new Action(Kind.PICK, null, null, key, value); }
    }

    /** 그 타일을 누르면 할 일 */
    Action press(TileGrid.Tile t) {
        if (t.source instanceof Favourite) return new Action(Action.Kind.FAVOURITE, null, null, t.id, null);
        switch (t.id) {
            case "phoneterm": return Action.of(Action.Kind.PHONE_TERMINAL);
            // 우분투·데스크탑 없음: 설치하는 곳으로
            case "ubuntu": return t.source instanceof io.github.gjaku1031.pocketop.guest.InstallCut ? Action.of(Action.Kind.UBUNTU_CONTINUE) : t.dim ? Action.of(Action.Kind.UBUNTU_SETTINGS) : Action.open(MonitorApp.DESKTOP, Page.DESKTOP);
            case PocketopSettings.STREAMING_TILE: return Action.open(MonitorApp.MOONLIGHT, Page.MOONLIGHT);   // 모니터에 띄우고 폰은 문라이트 페이지
            case "desktopquit": return Action.of(Action.Kind.QUIT_DESKTOP);
            case "pocketopquit": return Action.of(Action.Kind.QUIT_POCKETOP);   // 확인 없이 바로
            case "notices": return Action.of(Action.Kind.NOTICES);   // 기다리는 요청이 있는지는 하는 쪽이 본다: 그새 왔거나 끝났을 수 있다
            case "audio": return Action.page(Page.AUDIO);
            case "mic": return Action.page(Page.MIC);
            case "camera": return Action.page(Page.CAMERA);
            case "settings": return Action.page(Page.SETTINGS);
            case "home": return Action.page(Page.HOME);   // 폰 페이지만: 모니터 앱은 그대로 (대기 화면 없음)
            case PHONE_OUTPUT: return Action.of(Action.Kind.PHONE_OUTPUT);
            case "mouse": return Action.of(Action.Kind.MOUSE);
            case "keyboard": return Action.of(Action.Kind.KEYBOARD);
            case "camera:landscape": return Action.pick(PocketopSettings.CAMERA_ORIENTATION, "landscape");
            case "camera:portrait": return Action.pick(PocketopSettings.CAMERA_ORIENTATION, "portrait");
            default:
                // 고른 장치가 빠진 흐린 타일을 다시 눌러도 그대로 (이미 고른 것을 다시 저장)
                if (t.id.startsWith(MIC_USE)) return Action.pick(PocketopSettings.MIC_DEVICE, t.id.substring(MIC_USE.length()));
                if (t.id.startsWith(CAMERA_USE)) return Action.pick(PocketopSettings.CAMERA_FACING, t.id.substring(CAMERA_USE.length()));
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
