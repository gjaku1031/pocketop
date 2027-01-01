package io.github.gjaku1031.pocketop.screen.phone;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.headline.PhoneHeadline;
import io.github.gjaku1031.pocketop.camera.CameraList;
import io.github.gjaku1031.pocketop.favourite.Favourite;
import io.github.gjaku1031.pocketop.favourite.FavouriteRuns;
import io.github.gjaku1031.pocketop.favourite.Favourites;
import io.github.gjaku1031.pocketop.media.MicChoice;
import io.github.gjaku1031.pocketop.monitorapp.MonitorApp;
import io.github.gjaku1031.pocketop.session.Session;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.settings.HomeSlots;
import io.github.gjaku1031.pocketop.ui.TileGrid;

import io.github.gjaku1031.pocketop.text.Texts;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** 폰 화면 타일 module (#484): 묶음 → 페이지별 타일, 타일 누름 → 할 일 */
class PhoneScreenTilesTest {
    private static List<String> ids(List<TileGrid.Tile> ts) {
        List<String> out = new ArrayList<>();
        for (TileGrid.Tile t : ts) out.add(t.id);
        return out;
    }

    private static PhoneScreenTiles.Tiles tiles(PhoneScreenState.Builder b) { return PhoneScreenTiles.tiles(b.build()); }

    private static TileGrid.Tile tile(List<TileGrid.Tile> ts, String id) {
        return ts.stream().filter(t -> t.id.equals(id)).findFirst().orElseThrow();
    }

    // ================= 홈 (#27, 결정 58) =================
    @Test void 홈에_없는_타일의_칸은_빈칸이다() {
        List<TileGrid.Tile> home = tiles(new PhoneScreenState.Builder().app(MonitorApp.DESKTOP, "PC")).home();
        assertEquals(List.of("phoneterm", "ubuntu", "notices", "settings", "pocketopquit", "", "", "", "moonlight"), ids(home));
        assertTrue(home.get(6).isBlank());
        assertTrue(home.get(1).on, "모니터 앱이 데스크탑이면 데스크탑 타일이 켜짐");
        assertFalse(tile(home, "moonlight").on);
        assertEquals("PC", tile(home, "moonlight").sub);
        for (TileGrid.Tile t : home) assertFalse(t.dim, t.id);
        assertTrue(tile(tiles(new PhoneScreenState.Builder().app(MonitorApp.MOONLIGHT, "PC")).home(), "moonlight").on);
    }

    /** 명령 {@code tile list}·{@code audio status}: 폰에 그린 글은 폰의 언어다 */
    @Test void 터미널에는_그린_타일과_소리_장치를_영어로_다시_짓는다() {
        PhoneScreenState s = new PhoneScreenState.Builder().app(MonitorApp.DESKTOP, "PC").build();
        PhoneScreenTiles.Tiles drawn = PhoneScreenTiles.tiles(s);
        List<TileGrid.Tile> all = new ArrayList<>(drawn.home());
        all.addAll(drawn.desktop());
        TileGrid.Tile gone = new TileGrid.Tile("fav:9", "", "내가 지은 이름");
        all.add(gone);
        List<TileGrid.Tile> said = Texts.inTerminal(() -> PhoneScreenTiles.reworded(all, PhoneScreenTiles.tiles(s)));
        assertEquals(ids(all), ids(said));
        assertTrue(said.contains(gone));
        for (TileGrid.Tile t : said) if (t != gone) assertFalse((t.label + t.sub).matches("(?s).*[가-힣].*"), t.label + " " + t.sub);
        for (PhoneScreenState.AudioRow r : Texts.inTerminal(s::audioRows)) assertFalse(r.label.matches("(?s).*[가-힣].*"), r.label);
    }

    @Test void 아이콘_이미지를_고른_홈_타일에_그림_이름이_달린다() {
        List<TileGrid.Tile> home = tiles(new PhoneScreenState.Builder().app(MonitorApp.DESKTOP, "PC")).home();
        PhoneScreenTiles.imaged(home, io.github.gjaku1031.pocketop.settings.TileIcons.of("ubuntu=gif,moonlight=jpg,gone=png"));
        assertEquals("ubuntu.gif", tile(home, "ubuntu").image);
        assertEquals("moonlight.jpg", tile(home, "moonlight").image);
        assertEquals(null, tile(home, "settings").image);
        assertEquals(null, home.get(6).image, "빈칸에는 달지 않는다");
        List<TileGrid.Tile> plain = tiles(new PhoneScreenState.Builder().app(MonitorApp.DESKTOP, "PC")).home();
        assertEquals(tile(plain, "ubuntu").label, tile(home, "ubuntu").label, "라벨(읽어 주는 이름)은 그대로");
        assertEquals(tile(plain, "ubuntu").icon, tile(home, "ubuntu").icon, "그림을 못 읽으면 그릴 글자 아이콘도 그대로");
    }

    @Test void 옮긴_자리를_저장해_다시_그리면_그대로다() {
        List<TileGrid.Tile> home = tiles(new PhoneScreenState.Builder().app(MonitorApp.DESKTOP, "PC")).home();
        String saved = PhoneScreenTiles.moved(HomeSlots.Area.HOME, "", home, "pocketopquit", 11);
        List<TileGrid.Tile> again = tiles(new PhoneScreenState.Builder().app(MonitorApp.DESKTOP, "PC").homeTiles(saved)).home();
        assertEquals(List.of("phoneterm", "ubuntu", "notices", "settings", "", "", "", "", "moonlight", "", "", "pocketopquit"), ids(again));
        assertEquals(PhoneScreenTiles.Action.Kind.QUIT_POCKETOP, press(again, "pocketopquit").kind());
    }

    /** 폰 화면이 하는 대로: 오른쪽 칸을 처음 끌 때 자리를 채우고, 옮긴 자리는 그때의 열쇠에 (#140) */
    @Test void 오른쪽_칸을_끄고_켜도_자리는_앞과_같고_껐을_때_옮긴_자리도_따로_남는다() {
        java.util.Map<String, String> stored = new java.util.HashMap<>();
        java.util.function.Function<Boolean, List<TileGrid.Tile>> home = side -> tiles(new PhoneScreenState.Builder().app(MonitorApp.DESKTOP, "PC").side(side)
                .homeTiles(stored.getOrDefault(HomeSlots.Area.HOME.when(side).key, ""))).home();
        stored.put(PocketopSettings.HOME_TILES, PhoneScreenTiles.moved(HomeSlots.Area.HOME, "", home.apply(true), "settings", 11));
        List<String> before = ids(home.apply(true));
        assertEquals(List.of("phoneterm", "ubuntu", "notices", "", "pocketopquit", "", "", "", "moonlight", "", "", "settings"), before);

        stored.put(PocketopSettings.HOME_TILES_WIDE, PhoneScreenTiles.filled(HomeSlots.Area.HOME_WIDE, home.apply(true)));
        assertEquals(List.of("phoneterm", "ubuntu", "notices", "pocketopquit", "moonlight", "settings"), ids(home.apply(false)), "처음 끄면 지금 차례대로 빈칸 없이");
        stored.put(PocketopSettings.HOME_TILES_WIDE, PhoneScreenTiles.moved(HomeSlots.Area.HOME_WIDE, stored.get(PocketopSettings.HOME_TILES_WIDE), home.apply(false), "pocketopquit", 20));

        assertEquals(before, ids(home.apply(true)));
        List<String> off = ids(home.apply(false));
        assertEquals("pocketopquit", off.get(20));
        assertEquals(List.of("phoneterm", "ubuntu", "notices", "", "moonlight", "settings"), off.subList(0, 6));
    }

    @Test void 데스크탑_페이지도_칸을_끄면_그때의_자리를_쓴다() {
        assertEquals(List.of("home", "mouse", "keyboard", "audio", "mic", "camera", "desktopquit"), ids(tiles(new PhoneScreenState.Builder().side(false)).desktop()));
        String saved = PhoneScreenTiles.moved(HomeSlots.Area.DESKTOP_WIDE, "", tiles(new PhoneScreenState.Builder().side(false)).desktop(), "desktopquit", 13);
        assertEquals("desktopquit", ids(tiles(new PhoneScreenState.Builder().side(false).desktopTiles(saved)).desktop()).get(13));
    }

    @Test void Windows_프로그램_준비는_데스크탑_타일이_알린다() {
        TileGrid.Tile t = tile(tiles(new PhoneScreenState.Builder().wine(PhoneScreenGather.Wine.PREPARING)).home(), "ubuntu");
        assertEquals("Windows 프로그램 준비 중", t.sub);
        assertFalse(t.alert);
        assertFalse(t.dim, "눌러도 된다: 데스크탑은 끝날 때까지 기다린다");
        t = tile(tiles(new PhoneScreenState.Builder().wine(PhoneScreenGather.Wine.FAILED)).home(), "ubuntu");
        assertEquals("Windows 프로그램 준비 못 함 — 알림에서 다시 시도", t.sub);
        assertTrue(t.alert);
        assertFalse(t.dim, "안 됐어도 데스크탑은 열린다");
    }

    @Test void 멈춘_데스크탑은_타일이_알리고_누르면_다시_띄운다() {
        TileGrid.Tile t = tile(tiles(new PhoneScreenState.Builder().desktopFailed(true)).home(), "ubuntu");
        assertEquals("멈춤 — 눌러서 다시 띄우기", t.sub);
        assertTrue(t.alert);
        assertFalse(t.dim);
        assertFalse(tile(tiles(new PhoneScreenState.Builder()).home(), "ubuntu").alert);
    }

    @Test void 종료_타일은_빨간_전원() {
        // #496 사용자 12-09: 데스크탑 페이지의 '데스크탑 끄기'(같은 전원 아이콘)와 색으로 가른다
        PhoneScreenTiles.Tiles ts = tiles(new PhoneScreenState.Builder());
        TileGrid.Tile quit = tile(ts.home(), "pocketopquit");
        assertEquals("종료", quit.label);
        assertEquals(PhoneScreenTiles.I_POWER, quit.icon);
        assertEquals(io.github.gjaku1031.pocketop.ui.Theme.RED, quit.color);
        TileGrid.Tile desktopQuit = tile(ts.desktop(), "desktopquit");
        assertEquals(PhoneScreenTiles.I_POWER, desktopQuit.icon);
        assertEquals(0, desktopQuit.color, "데스크톱 끄기는 기본 색");
        // 우분투가 없어도 끌 수 있다 (Pocketop 프로세스·알림은 있다)
        assertFalse(tile(tiles(noGuest(PhoneHeadline.Guest.MISSING)).home(), "pocketopquit").dim);
    }

    private static final PhoneScreenGather.DesktopLimit LIMIT_UNKNOWN = new PhoneScreenGather.DesktopLimit(io.github.gjaku1031.pocketop.childlimit.ChildProcessLimit.Gate.UNCONFIRMED, false);

    @Test void 한도가_풀리지_않았으면_데스크탑_타일이_알리고_그대로_열린다() {
        TileGrid.Tile t = tiles(new PhoneScreenState.Builder().desktopLimit(LIMIT_UNKNOWN)).home().get(1);
        assertEquals("프로그램 수 한도 확인 안 됨 — 무선 디버깅 필요", t.sub);
        assertFalse(t.dim);
        assertEquals("프로그램 수 한도 켜짐 — 개발자 옵션 또는 무선 디버깅 필요", tiles(new PhoneScreenState.Builder().desktopLimit(new PhoneScreenGather.DesktopLimit(
                io.github.gjaku1031.pocketop.childlimit.ChildProcessLimit.Gate.LIMITED, true))).home().get(1).sub, "14 이상은 개발자 옵션 길도");
        assertEquals("KDE Plasma", tiles(new PhoneScreenState.Builder()).home().get(1).sub);
        // 더 급한 까닭이 먼저
        PhoneHeadline.State missing = new PhoneHeadline.State(false, PhoneHeadline.Guest.MISSING, io.github.gjaku1031.pocketop.pacesetter.PacesetterStatus.APPLIED, false);
        assertEquals("우분투 없음 — 누르면 설치로", tiles(new PhoneScreenState.Builder().headline(missing).desktopLimit(LIMIT_UNKNOWN)).home().get(1).sub);
    }

    // ================= 우분투 없음 (#303) =================
    /** 머리줄의 우분투 값이 g 이고 데스크탑이 안 깔린 묶음 */
    private static PhoneScreenState.Builder noGuest(PhoneHeadline.Guest g) {
        return new PhoneScreenState.Builder().desktopInstalled(false)
                .headline(new PhoneHeadline.State(false, g, io.github.gjaku1031.pocketop.pacesetter.PacesetterStatus.APPLIED, false));
    }

    @Test void 우분투가_없으면_데스크탑_타일은_부제로_알리고_흐림() {
        for (PhoneHeadline.Guest g : new PhoneHeadline.Guest[]{PhoneHeadline.Guest.MISSING, PhoneHeadline.Guest.INTERRUPTED}) {
            List<TileGrid.Tile> hs = tiles(noGuest(g)).home();
            assertEquals("우분투 없음 — 누르면 설치로", hs.get(1).sub);
            assertTrue(hs.get(1).dim, "아직 쓸 수 없다");
            assertEquals(PhoneScreenTiles.Action.Kind.UBUNTU_SETTINGS, press(hs, "ubuntu").kind(), "설치하는 곳으로 (#110)");
            assertFalse(hs.get(0).dim, "폰 터미널은 우분투 없이도 (로컬 셸)");
        }
    }

    @Test void 설치가_멈췄으면_타일이_까닭과_할_일을_말하고_누르면_잇는다() {
        PhoneHeadline.State h = PhoneHeadline.State.fake("cut");
        List<TileGrid.Tile> hs = tiles(new PhoneScreenState.Builder().desktopInstalled(false).headline(h)).home();
        assertEquals("설치 중단됨 6/7 — 공간을 비운 뒤 이어서 설치", hs.get(1).sub);
        assertTrue(hs.get(1).dim);
        assertEquals(PhoneScreenTiles.Action.Kind.UBUNTU_CONTINUE, press(hs, "ubuntu").kind());
        assertEquals(PhoneScreenTiles.Action.Kind.UBUNTU_CONTINUE, PhoneScreenTiles.pressHeadline(h, true).kind(), "안내 글도 같다");
        assertEquals(PhoneScreenTiles.Action.Kind.UBUNTU_SETTINGS, PhoneScreenTiles.pressHeadline(h, false).kind(), "다른 글을 누른 것일 수 있다");
    }

    @Test void 가상_머신을_끄지_못했으면_멈췄다고도_이어서_하라고도_하지_않는다() {
        PhoneHeadline.State h = PhoneHeadline.State.fake("cut").cut(cut(io.github.gjaku1031.pocketop.guest.InstallCut.Why.STILL_ON));
        List<TileGrid.Tile> hs = tiles(new PhoneScreenState.Builder().desktopInstalled(false).headline(h)).home();
        assertEquals("가상 머신을 끌 수 없음 — 폰 다시 시작", hs.get(1).sub);
        assertEquals(PhoneScreenTiles.Action.Kind.UBUNTU_SETTINGS, press(hs, "ubuntu").kind());
        assertEquals(PhoneScreenTiles.Action.Kind.UBUNTU_SETTINGS, PhoneScreenTiles.pressHeadline(h, true).kind());
    }

    private static io.github.gjaku1031.pocketop.guest.InstallCut cut(io.github.gjaku1031.pocketop.guest.InstallCut.Why why) {
        return new io.github.gjaku1031.pocketop.guest.InstallCut(6, 7, io.github.gjaku1031.pocketop.text.ShownText.of(io.github.gjaku1031.pocketop.R.string.job_name_base), why);
    }

    @Test void 멈춘_설치의_부제는_어떤_까닭이든_한_줄에_든다() {
        for (io.github.gjaku1031.pocketop.guest.InstallCut.Why why : io.github.gjaku1031.pocketop.guest.InstallCut.Why.values()) {
            String ko = cut(why).tile(), en = io.github.gjaku1031.pocketop.text.Texts.inTerminal(() -> cut(why).tile());
            assertTrue(ko.length() <= 30, ko);
            assertTrue(en.length() <= 66, en);
        }
    }

    @Test void 까는_동안에는_타일이_걸음을_말하고_누르면_진행으로_간다() {
        PhoneScreenState.Builder b = noGuest(PhoneHeadline.Guest.INSTALLING);
        assertEquals("설치 중 — 누르면 진행", tiles(b).home().get(1).sub, "걸음을 아직 모른다");
        List<TileGrid.Tile> hs = tiles(b.walk(new io.github.gjaku1031.pocketop.guest.UbuntuSetup.Walk(6, 7))).home();
        assertEquals("설치 중 6/7 — 누르면 진행", hs.get(1).sub);
        assertEquals(PhoneScreenTiles.Action.Kind.UBUNTU_SETTINGS, press(hs, "ubuntu").kind());
        assertEquals("Installing 6/7 — tap for progress", io.github.gjaku1031.pocketop.text.Texts.inTerminal(() -> tiles(b).home().get(1).sub));
    }

    @Test void 머리줄은_우분투가_없다고_말할_때만_눌린다() {
        assertEquals(PhoneScreenTiles.Action.Kind.UBUNTU_SETTINGS, PhoneScreenTiles.pressHeadline(PhoneHeadline.State.fake("ubuntu"), true).kind());
        for (String what : List.of("claude", "refresh", "pacer")) assertEquals(PhoneScreenTiles.Action.NONE, PhoneScreenTiles.pressHeadline(PhoneHeadline.State.fake(what), true), what);
        PhoneHeadline.State installing = new PhoneHeadline.State(false, PhoneHeadline.Guest.INSTALLING, io.github.gjaku1031.pocketop.pacesetter.PacesetterStatus.APPLIED, false);
        assertEquals(PhoneScreenTiles.Action.NONE, PhoneScreenTiles.pressHeadline(installing, true));
    }

    @Test void 우분투를_켤_수_없는_폰에서는_데스크탑_타일이_깔라고_하지_않는다() {
        TileGrid.Tile t = tiles(noGuest(PhoneHeadline.Guest.IMPOSSIBLE)).home().get(1);
        assertEquals("이 폰에서는 사용할 수 없음", t.sub);
        assertTrue(t.dim);
    }

    @Test void 우분투는_있고_데스크탑이_없으면_데스크탑_타일만_흐림() {
        List<TileGrid.Tile> hs = tiles(noGuest(PhoneHeadline.Guest.REFRESH)).home();
        assertEquals(null, hs.get(0).sub);
        assertFalse(hs.get(0).dim);
        assertEquals("데스크톱 없음 — 눌러서 설치", hs.get(1).sub);
        assertTrue(hs.get(1).dim);
        assertEquals(PhoneScreenTiles.Action.Kind.UBUNTU_SETTINGS, press(hs, "ubuntu").kind());
        List<TileGrid.Tile> ok = tiles(new PhoneScreenState.Builder()).home();
        assertEquals("KDE Plasma", ok.get(1).sub);
        assertFalse(ok.get(1).dim);
    }

    // ================= 데스크탑 페이지 (#293, #420) =================
    @Test void 데스크탑_페이지에는_한영_타일이_없다() {
        List<TileGrid.Tile> bs = tiles(new PhoneScreenState.Builder().capture(true, false)).desktop();
        assertEquals(List.of("home", "mouse", "keyboard", "audio", "mic", "camera", "desktopquit"), ids(bs));
        assertEquals("폰 마이크", bs.get(4).sub);
        assertEquals("전면 · 가로", bs.get(5).sub);
        for (TileGrid.Tile t : bs) assertFalse(t.label.equals("한글") || t.label.equals("영문"), t.label);
        assertTrue(bs.get(1).on);
        assertEquals("잡음", bs.get(1).sub);
        assertEquals("놓음", bs.get(2).sub);
        assertEquals("시스템 기본", bs.get(3).sub, "지금 나가는 출력을 모르면 시스템 기본");
        assertEquals(PhoneScreenTiles.I_MIC, bs.get(4).icon);
        assertEquals(PhoneScreenTiles.I_CAMERA, bs.get(5).icon);
        List<TileGrid.Tile> off = tiles(new PhoneScreenState.Builder().mic(MicChoice.MUTE, null).camera(CameraList.OFF, "landscape", null)).desktop();
        assertEquals(PhoneScreenTiles.I_MIC_OFF, off.get(4).icon, "무음을 고르면 빗금 마이크");
        assertEquals("무음", off.get(4).sub);
        assertEquals(PhoneScreenTiles.I_CAMERA_OFF, off.get(5).icon, "끄기를 고르면 빗금 카메라");
        assertEquals("끔", off.get(5).sub, "끄기는 방향 없이");
    }

    @Test void 데스크탑_페이지의_타일을_옮기면_다시_그려도_그_자리이고_다른_페이지는_그대로() {
        List<TileGrid.Tile> before = tiles(new PhoneScreenState.Builder()).desktop();
        String saved = PhoneScreenTiles.moved(HomeSlots.Area.DESKTOP, "", before, "desktopquit", 11);
        saved = PhoneScreenTiles.moved(HomeSlots.Area.DESKTOP, saved, before, "mouse", 0);
        PhoneScreenTiles.Tiles ts = tiles(new PhoneScreenState.Builder().desktopTiles(saved));
        assertEquals(List.of("mouse", "home", "keyboard", "audio", "mic", "camera", "", "", "", "", "", "desktopquit"), ids(ts.desktop()));
        assertEquals(PhoneScreenTiles.Action.of(PhoneScreenTiles.Action.Kind.QUIT_DESKTOP), press(ts.desktop(), "desktopquit"));
        assertEquals(ids(tiles(new PhoneScreenState.Builder()).home()), ids(ts.home()));
    }

    @Test void 데스크탑_페이지_타일을_누르면() {
        List<TileGrid.Tile> bs = tiles(new PhoneScreenState.Builder()).desktop();
        assertEquals(PhoneScreenTiles.Action.page(PhoneScreenTiles.Page.HOME), press(bs, "home"), "폰 페이지만: 모니터 앱은 그대로 (#102)");
        assertEquals(PhoneScreenTiles.Action.of(PhoneScreenTiles.Action.Kind.MOUSE), press(bs, "mouse"));
        assertEquals(PhoneScreenTiles.Action.of(PhoneScreenTiles.Action.Kind.KEYBOARD), press(bs, "keyboard"));
        assertEquals(PhoneScreenTiles.Action.page(PhoneScreenTiles.Page.AUDIO), press(bs, "audio"));
        assertEquals(PhoneScreenTiles.Action.page(PhoneScreenTiles.Page.MIC), press(bs, "mic"), "마이크 타일은 고르는 페이지로 (고르기가 아니다)");
        assertEquals(PhoneScreenTiles.Action.page(PhoneScreenTiles.Page.CAMERA), press(bs, "camera"));
        assertEquals(PhoneScreenTiles.Action.of(PhoneScreenTiles.Action.Kind.QUIT_DESKTOP), press(bs, "desktopquit"));
    }

    @Test void 카메라_부제는_열쇠에서_풀고_빠지면_전면으로_쓴다고() {
        // 데스크탑 페이지에서는 카메라 목록을 읽지 않는다: 키에서 이름을 푼다
        assertEquals("후면 · 세로", tiles(new PhoneScreenState.Builder().camera("back", "portrait", null)).desktop().get(5).sub);
        io.github.gjaku1031.pocketop.media.MediaInUse.Snapshot missing = new io.github.gjaku1031.pocketop.media.MediaInUse.Snapshot(false, false, false, false,
                null, null, null, null, CameraList.FALLBACK_NOTE, MicChoice.FALLBACK_NOTE);
        PhoneScreenState.Builder fallback = new PhoneScreenState.Builder().camera("usb", "landscape", null).mic("7:Buds", null)
                .headline(new PhoneHeadline.State(false, PhoneHeadline.Guest.OK, io.github.gjaku1031.pocketop.pacesetter.PacesetterStatus.APPLIED, false).media(missing));
        List<TileGrid.Tile> bs = tiles(fallback).desktop();
        assertEquals("USB 카메라 없음 — 전면 · 가로", bs.get(5).sub);
        assertEquals("블루투스 · Buds 없음 — 폰 마이크", bs.get(4).sub);
    }

    // ================= 마이크·카메라 페이지 (#420, 사용자 12-06 고르기) =================
    private static List<MicChoice.Entry> mics(MicChoice.Dev... ds) { return MicChoice.list(List.of(ds)); }

    @Test void 마이크_페이지는_붙은_장치와_무음() {
        List<MicChoice.Entry> l = mics(new MicChoice.Dev(1, MicChoice.BUILTIN_MIC, "SM-S928N"), new MicChoice.Dev(9, MicChoice.BLUETOOTH_SCO, "Buds"));
        List<TileGrid.Tile> ts = tiles(new PhoneScreenState.Builder().mic("7:Buds", l)).mic();
        assertEquals(List.of("mic:use:builtin", "mic:use:7:Buds", "mic:use:mute"), ids(ts));
        assertEquals("블루투스 · Buds", ts.get(1).label);
        assertTrue(ts.get(1).on);
        assertFalse(ts.get(0).on);
    }

    @Test void 고른_마이크가_빠지면_흐리게_남는다() {
        List<MicChoice.Entry> l = mics(new MicChoice.Dev(1, MicChoice.BUILTIN_MIC, ""));
        List<TileGrid.Tile> ts = tiles(new PhoneScreenState.Builder().mic("7:Buds", l)).mic();
        assertEquals(List.of("mic:use:builtin", "mic:use:7:Buds", "mic:use:mute"), ids(ts));
        assertTrue(ts.get(1).dim && ts.get(1).on);
        assertEquals("없음 — 폰 마이크로", ts.get(1).sub);
        assertEquals(2, tiles(new PhoneScreenState.Builder().mic("mute", l)).mic().size(), "무음을 고르면 흐린 타일 없음");
    }

    @Test void 카메라_페이지는_카메라_끄기_가로_세로() {
        List<CameraList.Entry> l = CameraList.list(List.of(new CameraList.Cam("0", 1, 24), new CameraList.Cam("1", 0, 26), new CameraList.Cam("2", 1, 13)));
        List<TileGrid.Tile> ts = tiles(new PhoneScreenState.Builder().camera("front", "landscape", l)).camera();
        assertEquals(List.of("camera:use:front", "camera:use:back", "camera:use:back:ultrawide", "camera:use:off", "camera:landscape", "camera:portrait"), ids(ts));
        assertTrue(ts.get(0).on); assertFalse(ts.get(1).on);
        assertTrue(ts.get(4).on); assertFalse(ts.get(5).on);
        assertEquals("후면 초광각", ts.get(2).label);
        ts = tiles(new PhoneScreenState.Builder().camera("off", "portrait", l)).camera();
        assertTrue(ts.get(3).on);
        assertTrue(ts.get(5).on);
        assertEquals("720×1280", ts.get(5).sub);
        ts = tiles(new PhoneScreenState.Builder().camera("usb", "landscape", l)).camera();
        assertEquals("camera:use:usb", ts.get(3).id, "빠진 USB 카메라는 끄기 앞에 흐리게");
        assertTrue(ts.get(3).dim);
    }

    @Test void 모든_페이지의_타일에_아이콘이_있다() {
        // 12-09 리뷰: 편집 도구가 사용자 영역 글리프를 날려 우분투·문라이트·홈·마우스·키보드 아이콘이 빈 문자열로 커밋됐다
        List<MicChoice.Entry> m = mics(new MicChoice.Dev(1, MicChoice.BUILTIN_MIC, "SM-S928N"));
        List<CameraList.Entry> c = CameraList.list(List.of(new CameraList.Cam("0", 1, 24), new CameraList.Cam("1", 0, 26)));
        PhoneScreenTiles.Tiles ts = tiles(new PhoneScreenState.Builder().app(MonitorApp.DESKTOP, "PC").mic("usb", m).camera("usb", "landscape", c));
        List<TileGrid.Tile> all = new ArrayList<>();
        all.addAll(ts.home()); all.addAll(ts.desktop()); all.addAll(ts.mic()); all.addAll(ts.camera());
        for (TileGrid.Tile t : all) if (!t.isBlank()) assertFalse(t.icon == null || t.icon.isEmpty(), t.id + " 아이콘이 비었다");
    }

    @Test void 아이콘_글리프_코드포인트() {
        // Font Awesome (Nerd 글꼴): 옛 PhoneScreen 의 값 그대로
        assertEquals(0xF31B, PhoneScreenTiles.I_UBUNTU.codePointAt(0));
        assertEquals(0xF11B, PhoneScreenTiles.I_MOON.codePointAt(0));
        assertEquals(0xF015, PhoneScreenTiles.I_HOME.codePointAt(0));
        assertEquals(0xF245, PhoneScreenTiles.I_MOUSE.codePointAt(0));
        assertEquals(0xF11C, PhoneScreenTiles.I_KEYBOARD.codePointAt(0));
        assertEquals(0xF011, PhoneScreenTiles.I_POWER.codePointAt(0));
        assertEquals(0xF0002, PhoneScreenTiles.I_WIRELESS.codePointAt(0));
    }

    @Test void 마이크_카메라_목록은_그_페이지가_보일_때만() {
        PhoneScreenTiles.Tiles ts = tiles(new PhoneScreenState.Builder());
        assertEquals(null, ts.mic());
        assertEquals(null, ts.camera());
    }

    @Test void 고르기_타일을_누르면_설정_키와_받는_값을_저장() {
        List<CameraList.Entry> l = CameraList.list(List.of(new CameraList.Cam("0", 1, 24), new CameraList.Cam("1", 0, 26),
                new CameraList.Cam("2", 1, 13), new CameraList.Cam("3", 1, 72), new CameraList.Cam("100", 2, 0)));
        for (TileGrid.Tile t : tiles(new PhoneScreenState.Builder().camera("front", "landscape", l)).camera()) {
            PhoneScreenTiles.Action a = new PhoneScreenTiles().press(t);
            assertEquals(PhoneScreenTiles.Action.Kind.PICK, a.kind(), t.id);
            if (a.key().equals(PocketopSettings.CAMERA_FACING)) assertTrue(PocketopSettings.cameraKey(a.value()), a.value());
            else assertEquals(a.value(), ((PocketopSettings.Choice) PocketopSettings.item(a.key())).pick(a.value()));
        }
        List<MicChoice.Entry> m = mics(new MicChoice.Dev(1, MicChoice.BUILTIN_MIC, ""), new MicChoice.Dev(4, MicChoice.USB_HEADSET, "USB Audio"));
        for (TileGrid.Tile t : tiles(new PhoneScreenState.Builder().mic("builtin", m)).mic()) {
            PhoneScreenTiles.Action a = new PhoneScreenTiles().press(t);
            assertEquals(PocketopSettings.MIC_DEVICE, a.key());
            assertTrue(PocketopSettings.micKey(a.value()), a.value());
        }
        List<TileGrid.Tile> cams = tiles(new PhoneScreenState.Builder().camera("front", "landscape", l)).camera();
        assertEquals(PhoneScreenTiles.Action.pick(PocketopSettings.CAMERA_ORIENTATION, "portrait"), press(cams, "camera:portrait"));
        assertEquals(PhoneScreenTiles.Action.pick(PocketopSettings.CAMERA_FACING, "back"), press(cams, "camera:use:back"));
    }

    // ================= 지금 페이지 (#102) =================
    @Test void 시작_페이지는_모니터_앱의_페이지() {
        // ADR-0031 결정 1: 처음 모니터 앱은 데스크탑
        assertEquals(PhoneScreenTiles.Page.DESKTOP, PhoneScreenTiles.startPage(new Session(null).monitorApp()));
        assertEquals(PhoneScreenTiles.Page.DESKTOP, PhoneScreenTiles.startPage(MonitorApp.DESKTOP));
        assertEquals(PhoneScreenTiles.Page.HOME, PhoneScreenTiles.startPage(MonitorApp.MOONLIGHT));
    }

    @Test void 뒤로는_데스크탑_아래_페이지면_데스크탑_나머지는_홈() {
        PhoneScreenTiles pocketop = new PhoneScreenTiles();
        assertEquals(PhoneScreenTiles.Page.HOME, pocketop.page(), "처음은 홈");
        assertEquals(null, pocketop.back(), "홈에서는 뒤로 갈 곳이 없다");
        for (PhoneScreenTiles.Page p : new PhoneScreenTiles.Page[]{PhoneScreenTiles.Page.AUDIO, PhoneScreenTiles.Page.MIC, PhoneScreenTiles.Page.CAMERA}) {
            pocketop.go(p);
            assertEquals(p, pocketop.page());
            assertEquals(PhoneScreenTiles.Page.DESKTOP, pocketop.back(), p.name());
        }
        for (PhoneScreenTiles.Page p : new PhoneScreenTiles.Page[]{PhoneScreenTiles.Page.DESKTOP, PhoneScreenTiles.Page.MOONLIGHT}) {
            pocketop.go(p);
            assertEquals(PhoneScreenTiles.Page.HOME, pocketop.back(), p.name());
        }
        assertEquals("우분투 데스크톱", PhoneScreenTiles.title(PhoneScreenTiles.Page.DESKTOP));
        assertEquals("Pocketop", PhoneScreenTiles.title(PhoneScreenTiles.Page.HOME));
    }

    // ================= 누름 → 할 일 =================
    /** 이 묶음의 페이지 타일 중 그 id 를 눌렀을 때 할 일 */
    private static PhoneScreenTiles.Action press(List<TileGrid.Tile> page, String id) {
        for (TileGrid.Tile t : page) if (t.id.equals(id)) return new PhoneScreenTiles().press(t);
        throw new AssertionError("타일 없음: " + id + " in " + ids(page));
    }

    @Test void 홈_타일을_누르면_앱을_띄우고_그_페이지로() {
        List<TileGrid.Tile> home = tiles(new PhoneScreenState.Builder().app(MonitorApp.DESKTOP, "PC")).home();
        assertEquals(PhoneScreenTiles.Action.open(MonitorApp.DESKTOP, PhoneScreenTiles.Page.DESKTOP), press(home, "ubuntu"));
        assertEquals(PhoneScreenTiles.Action.open(MonitorApp.MOONLIGHT, PhoneScreenTiles.Page.MOONLIGHT), press(home, "moonlight"));
        assertEquals(PhoneScreenTiles.Action.page(PhoneScreenTiles.Page.SETTINGS), press(home, "settings"));
        assertEquals(PhoneScreenTiles.Action.of(PhoneScreenTiles.Action.Kind.PHONE_TERMINAL), press(home, "phoneterm"));
        assertEquals(PhoneScreenTiles.Action.of(PhoneScreenTiles.Action.Kind.QUIT_POCKETOP), press(home, "pocketopquit"));
    }

    @Test void 우분투가_없어_흐린_데스크탑_타일은_설치하는_곳으로() {
        List<TileGrid.Tile> home = tiles(new PhoneScreenState.Builder().headline(new PhoneHeadline.State(false, PhoneHeadline.Guest.MISSING,
                io.github.gjaku1031.pocketop.pacesetter.PacesetterStatus.APPLIED, false)).desktopLimit(LIMIT_UNKNOWN)).home();
        assertEquals(PhoneScreenTiles.Action.of(PhoneScreenTiles.Action.Kind.UBUNTU_SETTINGS), press(home, "ubuntu"));
    }

    // ================= 즐겨찾기 타일 (#157) =================
    private static final Favourite KEYS = new Favourite(1, Favourite.Kind.KEYS, "정리", "Ctrl+Shift+I", "", "");
    private static final Favourite APP = new Favourite(2, Favourite.Kind.APP, "파일", "org.kde.dolphin", "", "/a.png");
    private static final Favourite COMMAND = new Favourite(3, Favourite.Kind.COMMAND, "백업", "backup --all", "\uf005", "");
    private static final Favourite PC = new Favourite(4, Favourite.Kind.PC, "집PC", "uuid", "", "");

    private static PhoneScreenGather.Mine mine(FavouriteRuns.State runs, java.util.Set<String> pcs) {
        return new PhoneScreenGather.Mine(Favourites.of("").with(KEYS).with(APP).with(COMMAND).with(PC), runs, pcs);
    }

    @Test void 즐겨찾기_타일은_홈에_서고_누르면_그_타일의_할_일이다() {
        List<TileGrid.Tile> home = tiles(new PhoneScreenState.Builder().mine(mine(FavouriteRuns.State.NONE, java.util.Set.of("uuid")))).home();
        assertEquals("Ctrl+Shift+I", tile(home, "fav:1").sub);
        assertEquals("/a.png", tile(home, "fav:2").picture);
        assertEquals("\uf005", tile(home, "fav:3").icon);
        assertEquals(null, tile(home, "fav:3").sub, "명령의 글은 타일에 보이지 않는다");
        for (int i = 1; i <= 4; i++) {
            assertFalse(tile(home, "fav:" + i).dim);
            PhoneScreenTiles.Action a = press(home, "fav:" + i);
            assertEquals(PhoneScreenTiles.Action.Kind.FAVOURITE, a.kind());
            assertEquals("fav:" + i, a.key());
        }
    }

    @Test void 즐겨찾기_타일은_도는_중과_안_된_까닭과_할_수_없는_까닭을_보인다() {
        FavouriteRuns.State runs = new FavouriteRuns.State(java.util.Set.of("fav:3"), java.util.Map.of("fav:2", "앱이 없음"));
        List<TileGrid.Tile> home = tiles(new PhoneScreenState.Builder().mine(mine(runs, java.util.Set.of()))).home();
        assertTrue(tile(home, "fav:3").on);
        assertEquals("앱이 없음", tile(home, "fav:2").sub);
        assertTrue(tile(home, "fav:2").alert);
        assertTrue(tile(home, "fav:4").dim, "PC 를 지웠다");
        home = tiles(new PhoneScreenState.Builder().desktopInstalled(false).mine(mine(FavouriteRuns.State.NONE, java.util.Set.of()))).home();
        assertTrue(tile(home, "fav:2").dim);
        assertFalse(tile(home, "fav:3").dim, "명령은 데스크탑 없이도 돈다");
    }

    @Test void 새_타일은_누른_빈칸에_서고_지우면_그_칸만_빈다() {
        java.util.Map<HomeSlots.Area, String> stored = new java.util.EnumMap<>(HomeSlots.Area.class);
        java.util.function.Function<HomeSlots.Area, String> saved = a -> stored.getOrDefault(a, "");
        List<TileGrid.Tile> shown = tiles(new PhoneScreenState.Builder()).home();
        java.util.Map<HomeSlots.Area, String> first = PhoneScreenTiles.added(saved, true, shown, "fav:1", 7);
        assertEquals(java.util.Set.of(HomeSlots.Area.HOME), first.keySet(), "오른쪽 칸을 끈 적이 없다");
        stored.putAll(first);
        assertEquals("phoneterm,ubuntu,notices,settings,pocketopquit,,,fav:1,", stored.get(HomeSlots.Area.HOME));

        stored.put(HomeSlots.Area.HOME_WIDE, "phoneterm,ubuntu,notices,settings,pocketopquit,,fav:1");
        shown = tiles(new PhoneScreenState.Builder().side(false).homeTiles(stored.get(HomeSlots.Area.HOME_WIDE))
                .mine(new PhoneScreenGather.Mine(Favourites.of("").with(KEYS), FavouriteRuns.State.NONE, java.util.Set.of()))).home();
        stored.putAll(PhoneScreenTiles.added(saved, false, shown, "fav:2", 10));
        assertEquals("phoneterm,ubuntu,notices,settings,pocketopquit,,fav:1,,,,fav:2", stored.get(HomeSlots.Area.HOME_WIDE));
        assertEquals("phoneterm,ubuntu,notices,settings,pocketopquit,,,fav:1,fav:2", stored.get(HomeSlots.Area.HOME), "보이지 않는 쪽에도 자리를 정해 둔다");

        stored.putAll(PhoneScreenTiles.removed(saved, "fav:1"));
        assertEquals("phoneterm,ubuntu,notices,settings,pocketopquit,,,,fav:2", stored.get(HomeSlots.Area.HOME));
        assertEquals("phoneterm,ubuntu,notices,settings,pocketopquit,,,,,,fav:2", stored.get(HomeSlots.Area.HOME_WIDE));
    }

    @Test void 둘째_화면_타일은_사람이_넣었을_때만_선다() {
        java.util.function.Predicate<List<TileGrid.Tile>> has = ts -> ts.stream().anyMatch(t -> t.id.equals(PhoneScreenTiles.PHONE_OUTPUT));
        List<TileGrid.Tile> shown = tiles(new PhoneScreenState.Builder()).home();
        assertFalse(has.test(shown), "처음 배치에 없다");
        assertFalse(has.test(tiles(new PhoneScreenState.Builder().homeTiles("phoneterm,ubuntu,notices,settings,pocketopquit")).home()), "쓰던 홈에 끼어들지 않는다");

        String saved = PhoneScreenTiles.added(a -> "", true, shown, PhoneScreenTiles.PHONE_OUTPUT, 6).get(HomeSlots.Area.HOME);
        assertTrue(PhoneScreenTiles.placedPhoneOutput(saved));
        TileGrid.Tile t = tiles(new PhoneScreenState.Builder().homeTiles(saved)).home().get(6);
        assertEquals(PhoneScreenTiles.PHONE_OUTPUT, t.id);
        assertEquals(PhoneScreenTiles.Action.Kind.PHONE_OUTPUT, new PhoneScreenTiles().press(t).kind());

        String gone = PhoneScreenTiles.removed(a -> a == HomeSlots.Area.HOME ? saved : "", PhoneScreenTiles.PHONE_OUTPUT).get(HomeSlots.Area.HOME);
        assertFalse(PhoneScreenTiles.placedPhoneOutput(gone));
    }
}
