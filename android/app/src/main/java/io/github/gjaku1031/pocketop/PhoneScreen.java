package io.github.gjaku1031.pocketop;

import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import io.github.gjaku1031.pocketop.PhoneScreenTiles.Page;
import io.github.gjaku1031.pocketop.catalog.Repository;
import io.github.gjaku1031.pocketop.favourite.Favourite;
import io.github.gjaku1031.pocketop.moonlight.StreamMenu;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.extension.ExtensionPress;
import io.github.gjaku1031.pocketop.extension.ExtensionRun;
import io.github.gjaku1031.pocketop.extension.ExtensionSetting;
import io.github.gjaku1031.pocketop.extension.ExtensionSettings;
import io.github.gjaku1031.pocketop.extension.ExtensionTile;
import io.github.gjaku1031.pocketop.settings.HomeSlots;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.ui.PocketopColors;
import io.github.gjaku1031.pocketop.ui.PocketopLook;
import io.github.gjaku1031.pocketop.ui.TileGrid;
import io.github.gjaku1031.pocketop.ui.TileLayout;
import io.github.gjaku1031.pocketop.ui.Wallpaper;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

/**
 * 폰 = 스트림덱, 손으로 바로 누를 것만 (#303, ADR-0026). 화면: 홈(기능 타일 셋, ADR-0031 결정 8, 둘째 줄 종료) → 앱 화면(그 앱의 타일).
 * 앱 타일을 누르면 그 앱이 모니터에 뜨고, 폰은 그 앱 전용 타일로 바뀐다. 페이지별 타일과 누름 → 할 일은 {@link PhoneScreenTiles}, 이 클래스는 뷰와 할 일 하기. 설정·관리는 설정 페이지와 MCP 가 같은 명령으로 하고(ADR-0035),
 * 사람이 알아야 하는 상태는 머리줄 오른쪽 글({@link PhoneHeadline})로 알리고, 알릴 것이 없으면 머리줄은 비어 있다 (#464).
 * 모니터 정보는 설정의 모니터 묶음(#134), 모니터 상태 글('외부 모니터 없음' 등)은 모니터 상태 창 (#464).
 * 모든 페이지에서 왼쪽 2/3 만 바뀌고, 오른쪽 1/3 은 위젯 칸({@link PhoneWidgets}, #42)으로 고정
 * (#32, #72, #283, ADR-0002. #464 에서 절반으로 넓혔다가 빈 곳이 많아 #477 에서 1/3 로 되돌림). 칸을 끄면 왼쪽이 화면 전체를 쓴다 (#140). 마켓은 칸을 켰어도 전체를 쓴다 (#170).
 */
class PhoneScreen implements TileGrid.Listener {
    final PocketopActivity act;
    private final Session session;
    /** 폰 화면 전체: [왼쪽 2/3 | 오른쪽 1/3] 이나 왼쪽만, 그 위에 모니터 상태 창이 덮인다 */
    final FrameLayout root;
    final TextView title, status;
    /** 타일·머리줄 아이콘 글꼴 (#462: 터미널 글꼴과 무관하게 늘 내장 OpenMono Nerd, {@link PocketopActivity#iconTypeface}) */
    private final Typeface iconFace;
    private final TextView back;
    private final FrameLayout pages;
    private final TileGrid home, desktop;
    /** 게스트 마이크 고르기 (#420): 붙은 입력 장치 전부 + 무음 */
    private final TileGrid mic;
    /** 웹캠 고르기 (#420): 열 수 있는 카메라 전부 + 끄기, 가로·세로 */
    private final TileGrid camera;
    private final LinearLayout audioPage;
    /** 지난 알림 페이지 (#16): 알림 타일로 연다 */
    private final LinearLayout noticePage;
    private final ScrollView noticeScroll;
    /** 지난 알림 페이지의 머리줄 끝 '모두 비우기' (#132): 지울 것이 있을 때만 */
    private final TextView noticeClear;
    /** 설정 페이지 (#15) 와 그 안의 라이선스 목록·글 */
    private final SettingsView settingsView;
    private final ScrollView licensesScroll, licenseScroll;
    private Legal.Doc license;
    private final ReportPage reportPage;
    private final CrashPage crashPage;
    private final WidgetPage widgetPage;
    private final SearchPage searchPage;
    /** 마켓 페이지 (#38) */
    private final MarketPage marketPage;
    private final ThemePage themePage;
    /** 테마나 확장이 바뀌었다. 확장 목록을 읽은 스레드에서도 온다 */
    private final Runnable themesChanged;
    /** 고르기 창: 설정의 고를 것, 주사율 목록 (#474). 바깥을 누르면 닫힌다 */
    private final FrameLayout pickPopup;
    private final LinearLayout pickRows;
    private final TextView pickTitle;
    private int picks;
    /** 고르기 창이 주사율 창일 때 무엇을 보이는지 (#133) */
    private final RateWindow rates = new RateWindow();
    /** 모니터 상태 창 (#464 결정 9): 바깥을 누르면 닫힌다. 창 글 */
    private final FrameLayout popup;
    private final TextView popupText, popupTitle;
    private MonitorStatusPopup popupRule = new MonitorStatusPopup();
    /** 케이블 안내 (#143): 페이지 맨 위의 줄, 누르면 뜨는 창, 그 창 맨 위의 '꽂은 것은 보이는데' */
    private final TextView cableBar, cablePlugged;
    private final FrameLayout cablePopup;
    /** cableNote 는 차례 끝의 작은 글, cableLink 는 모니터 상태 창에서 안내로 가는 단추 */
    private final TextView cableTitle, cableNote, cableLink;
    private final LinearLayout cableSteps;
    /** 문라이트 페이지 (#229) */
    final MoonlightPage moonPage;
    /** 오른쪽 칸과 머리줄 끝의 위젯 (#42) */
    final PhoneWidgets widgets;
    /** 지금 페이지·페이지별 타일·누름 → 할 일 (#484) */
    private final PhoneScreenTiles tiles = new PhoneScreenTiles();
    /** 확장의 타일과 위젯을 누른 뒤 (#40) */
    final ExtensionPresses presses;
    /** 쓰는 사람이 만든 타일 (#157) */
    private final FavouriteDesk favourites;
    /** 홈 타일의 아이콘 이미지 (사용자 12-15) */
    private final TileIconImages tileImages;
    private final KeyPairDesk keyPairs;
    private final Handler h = new Handler(Looper.getMainLooper());
    /** 마지막으로 그린 머리줄 토막: 같으면 다시 쓰지 않는다 */
    private List<PhoneHeadline.Part> shownHeadline;
    /**
     * 폰 화면 상태 모으기 (#485): 묶음과 '바뀌었다' 알림. 원천마다 읽기·구독은 그 안({@link AndroidPhoneScreenSources}). 보이는 동안만 구독한다.
     * Activity 는 제가 쥔 값(모니터 상태 글·소리 출력 고름·화면 돌아옴)만 여기에 알린다
     */
    final PhoneScreenGather gather;
    /** 폰 화면 다시 그리기 하나 (#458): 묶음을 받아 머리줄과 모든 페이지를 그린다 */
    private final PhoneScreenPages drawn = new PhoneScreenPages(new PhoneScreenPages.Screen() {
        @Override public void headline(PhoneHeadline.State s) { refreshHeadline(s); }
        @Override public void home(List<TileGrid.Tile> tiles) { home.set(PhoneScreenTiles.imaged(tiles, act.settings.tileIcons())); }
        @Override public void desktop(List<TileGrid.Tile> tiles) { desktop.set(tiles); }
        @Override public void mic(List<TileGrid.Tile> tiles) { mic.set(tiles); }
        @Override public void camera(List<TileGrid.Tile> tiles) { camera.set(tiles); }
        @Override public void audio(List<PhoneScreenState.AudioRow> rows) { buildAudio(rows); }
        @Override public void notices(List<NoticeBoard.Row> rows) { buildNotices(rows); }
        @Override public void market(io.github.gjaku1031.pocketop.extension.MarketDesk.State s, List<ExtensionSettings.Shown> settings) { marketPage.show(s, settings); }
        @Override public void settings(SettingsPage.Values v) { settingsView.show(v); }
    });
    PhoneScreen(PocketopActivity act, Session session, Typeface iconFace) {
        this.iconFace = iconFace;
        this.act = act;
        this.session = session;
        // root = [왼쪽 2/3: 머리줄 + 페이지] [오른쪽 1/3: 위젯 칸] (#477 사용자 12-09: #464 의 절반은 빈 곳이 많아 되돌림, 모든 페이지).
        // 페이지가 바뀌어도 그 칸은 그대로 (#72). 그 위에 모니터 상태 창
        root = new FrameLayout(act);
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        root.addView(row, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        paint();
        LinearLayout main = new LinearLayout(act);
        main.setOrientation(LinearLayout.VERTICAL);
        row.addView(main, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 2f));

        // 머리줄: ‹ 뒤로 · 제목 ········ 상태
        LinearLayout head = new LinearLayout(act);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(28, 18, 28, 6);
        head.setBackgroundColor(TileGrid.BAR);
        head.setBaselineAligned(false);
        back = label("‹", 26, TileGrid.TEXT, true);
        back.setPadding(4, 0, 24, 0);
        back.setOnClickListener(v -> back());
        head.addView(back);
        title = label("Pocketop", 20, TileGrid.TEXT, true);
        // 머리줄의 높이는 어느 페이지에서나 제목 한 줄이다: 높아지면 타일이 작아져 홈과 달라진다 (#129)
        title.setFallbackLineSpacing(false);   // 한글 제목도 영문 제목과 같은 높이
        head.addView(title);
        back.measure(0, 0);
        title.measure(0, 0);
        LinearLayout.LayoutParams backAt = (LinearLayout.LayoutParams) back.getLayoutParams();
        backAt.topMargin = backAt.bottomMargin = TileLayout.tuck(back.getMeasuredHeight(), title.getMeasuredHeight());
        status = label("", 13, TileGrid.SUB, false);
        status.setGravity(Gravity.END);
        // 넘치면 타일 글처럼 옆으로 흐른다 (#464 결정 11, 예전엔 뒤가 잘렸다). 흐르기는 TextView 가 선택됐을 때만 돈다
        status.setEllipsize(TextUtils.TruncateAt.MARQUEE);
        status.setMarqueeRepeatLimit(-1);
        status.setHorizontallyScrolling(true);
        status.setSelected(true);
        status.setPadding(24, 0, 0, 0);
        head.addView(status, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        noticeClear = label(Texts.get(R.string.notice_clear), 16, TileGrid.TEXT, true);
        noticeClear.setGravity(Gravity.CENTER);
        SettingsView.press(act, noticeClear, TileGrid.TILE, () -> {
            io.github.gjaku1031.pocketop.notice.AndroidNotices.of(act).notices.clearPast();   // 바뀜으로 다시 그린다
            act.toast(PhoneHeadline.Toast.INFO, Texts.get(R.string.notice_cleared));
            act.recapture();
        });
        LinearLayout.LayoutParams clearAt = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        clearAt.setMargins(24, 0, 0, 0);
        head.addView(noticeClear, clearAt);
        widgets = new PhoneWidgets(act, session, iconFace, this::press);
        head.addView(widgets.top);
        main.addView(head);

        cableBar = SettingsView.text(act, "", 16, TileGrid.TEXT, true);
        cableBar.setGravity(Gravity.CENTER_VERTICAL);
        SettingsView.press(act, cableBar, TileGrid.TILE, () -> { showCableHelp(); act.recapture(); });
        LinearLayout.LayoutParams cableAt = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        cableAt.setMargins(28, 6, 28, 6);
        main.addView(cableBar, cableAt);

        pages = new FrameLayout(act);
        main.addView(pages, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        row.addView(widgets.side, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f));

        home = grid(iconFace);
        home.setMover(new TileGrid.Mover() {
            @Override public void onMove(TileGrid.Tile t, int to) { move(HomeSlots.Area.HOME, home, t, to); }
            // 어느 확장의 것인지 (규격 3.5)
            @Override public void onLift(TileGrid.Tile t) {
                if (t.guest && t.source instanceof ExtensionTile e) act.toast(PhoneHeadline.Toast.INFO, Texts.get(R.string.home_extension_from, e.from()));
            }
            @Override public void onStay(TileGrid.Tile t) {
                if (t.source instanceof Favourite f) favourites.edit(f);
                else tileMenu(t);
                act.recapture();
            }
        });
        favourites = new FavouriteDesk(this, session, iconFace);
        keyPairs = new KeyPairDesk(this);
        home.setAdder(cell -> { favourites.add(cell); act.recapture(); });
        home.setPictures(new ExtensionPictures(h, home::invalidate));
        tileImages = new TileIconImages(TileIconFiles.dir(act), h, home::invalidate);
        home.setImages(tileImages);
        // 지운 즐겨찾기의 그림과 옛 백업을 복원해 짝이 없어진 그림 (복원하면 앱이 다시 뜬다)
        android.content.Context app = act.getApplicationContext();
        TileIconFiles.tidy(app, id -> Favourite.mine(id) && new PocketopSettings(app).favourites().find(id) == null);
        desktop = grid(iconFace);
        desktop.setMover((t, to) -> move(HomeSlots.Area.DESKTOP, desktop, t, to));
        mic = grid(iconFace);
        camera = grid(iconFace);
        widgets.beforeOff(() -> { fill(HomeSlots.Area.HOME_WIDE, home); fill(HomeSlots.Area.DESKTOP_WIDE, desktop); });
        audioPage = new LinearLayout(act);
        audioPage.setOrientation(LinearLayout.HORIZONTAL);
        audioPage.setPadding(28, 8, 28, 20);
        pages.addView(audioPage, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        noticePage = new LinearLayout(act);
        noticePage.setOrientation(LinearLayout.VERTICAL);
        noticePage.setPadding(28, 8, 28, 20);
        noticeScroll = new ScrollView(act);
        noticeScroll.setFocusable(false);
        noticeScroll.addView(noticePage);
        pages.addView(noticeScroll, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        SettingsView.Listener pressed = new SettingsView.Listener() {
            @Override public void press(SettingsPage.Row r) { pressSetting(r); }
            @Override public void step(SettingsPage.Row r, int dir) {
                if (SettingsExtensions.mine(r)) extensionSetting(r, s -> settingPresses.step(s, dir));
                else command(SettingsPage.SET, () -> SettingsPage.step(r.id(), dir, AndroidPhoneScreenSources.settingsPage(act)));
            }
        };
        settingsView = new SettingsView(act, iconFace, pressed);
        pages.addView(settingsView.view, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        licensesScroll = emptyScroll();
        licenseScroll = emptyScroll();
        reportPage = new ReportPage(act);
        ScrollView crashes = emptyScroll();
        crashPage = new CrashPage(act, crashes);
        pages.addView(reportPage.view, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        widgetPage = new WidgetPage(act, widgets);
        pages.addView(widgetPage.view, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        searchPage = new SearchPage(act, this);
        pages.addView(searchPage.view, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        marketPage = new MarketPage(act, iconFace, ((PocketopApp) act.getApplication()).market(), pressed, () -> new PocketopSettings(act).developer(), this::askExtensionFile);
        pages.addView(marketPage.view, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        themePage = new ThemePage(act, this::pickTheme);
        themesChanged = () -> h.post(() -> { if (themePage.view.getVisibility() == View.VISIBLE) themePage.draw(); });
        pages.addView(themePage.view, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        moonPage = new MoonlightPage(act, session, c -> command(c.command(), c::args, null, StreamMenu.quiet(c.command())));
        pages.addView(moonPage.view, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // 고르기 창: 설정의 고를 것, 주사율 목록 (#474). 줄은 띄울 때마다 채운다. 모니터 상태 창보다 먼저 달아 상태 창이 위에 뜨게
        LinearLayout pickCard = overlayCard("");
        pickTitle = (TextView) pickCard.getChildAt(0);
        pickRows = SettingsView.column(act);
        ScrollView pickScroll = new ScrollView(act);
        pickScroll.setFocusable(false);
        pickScroll.addView(pickRows);
        pickCard.addView(pickScroll, new LinearLayout.LayoutParams(Math.round(260 * act.getResources().getDisplayMetrics().density), LinearLayout.LayoutParams.WRAP_CONTENT));
        pickPopup = overlay(pickCard, this::closePick);
        // 케이블 안내 창 (#143): 글이 길어 화면만큼 넓히고, 넘치면 굴린다
        LinearLayout cableCard = overlayCard("");
        cableTitle = (TextView) cableCard.getChildAt(0);
        LinearLayout cableBody = SettingsView.column(act);
        cablePlugged = SettingsView.text(act, "", 17, TileGrid.WARN, true);
        cableBody.addView(cablePlugged, SettingsView.gap(act));
        cableSteps = SettingsView.column(act);
        cableBody.addView(cableSteps);
        cableNote = SettingsView.text(act, "", 14, TileGrid.SUB, false);
        cableNote.setPadding(0, 24, 0, 0);
        cableBody.addView(cableNote);
        ScrollView cableScroll = new ScrollView(act);
        cableScroll.setFocusable(false);
        cableScroll.addView(cableBody);
        android.util.DisplayMetrics dm = act.getResources().getDisplayMetrics();
        cableCard.addView(cableScroll, new LinearLayout.LayoutParams(Math.round(Math.min(520 * dm.density, dm.widthPixels * 0.8f)), LinearLayout.LayoutParams.WRAP_CONTENT));
        cablePopup = overlay(cableCard, this::closeCableHelp);
        // 모니터 상태 창 (#464 결정 9): 폰 화면 전체를 흐리게 덮고 가운데 카드. 바깥(흐린 곳)을 누르면 닫힌다 (#474: 안내 글 없이)
        LinearLayout card = overlayCard(MonitorSummary.title());
        popupTitle = (TextView) card.getChildAt(0);
        popupText = label("", 20, TileGrid.WARN, true);
        popupText.setSingleLine(false);
        popupText.setPadding(0, 12, 0, 12);
        card.addView(popupText);
        cableLink = SettingsView.text(act, "", 16, TileGrid.TEXT, true);
        cableLink.setGravity(Gravity.CENTER_VERTICAL);
        SettingsView.press(act, cableLink, TileGrid.PRESSED, () -> { closePopup(); showCableHelp(); });
        card.addView(cableLink, SettingsView.gap(act));
        popup = overlay(card, this::closePopup);
        presses = new ExtensionPresses(extensionPort());
        // 메인 스레드면 바로 (예전처럼 계기 그 자리에서 그린다), 아니면 메인 Handler 로
        gather = new PhoneScreenGather(AndroidPhoneScreenSources.of(act, session, h, presses), tiles::page,
                r -> { if (Looper.myLooper() == Looper.getMainLooper()) r.run(); else h.post(r); });
        show(Page.HOME);
    }

    /** 오른쪽 칸을 처음 끈다: 지금 보이는 차례대로 채운 자리를 저장한다. 그 뒤로는 켰을 때의 자리와 따로다 (#140) */
    private void fill(HomeSlots.Area area, TileGrid g) {
        if (act.settings.tiles(area).isEmpty()) act.settings.setTiles(area, PhoneScreenTiles.filled(area, g.tiles));
    }

    /** 끌어 놓은 타일의 새 자리를 저장한다 */
    private void move(HomeSlots.Area page, TileGrid g, TileGrid.Tile t, int to) {
        HomeSlots.Area area = page.when(act.settings.sideColumn());
        act.settings.setTiles(area, PhoneScreenTiles.moved(area, act.settings.tiles(area), g.tiles, t.id, to));
        io.github.gjaku1031.pocketop.settings.SettingEffects.of(act).changed(area.key);   // 바뀜으로 다시 그린다
    }

    private ExtensionPresses.Port extensionPort() {
        io.github.gjaku1031.pocketop.extension.Actions actions = ((PocketopApp) act.getApplication()).actions();
        return new ExtensionPresses.Port() {
            @Override public void background(ExtensionRun run, Runnable failed) { actions.press(run, () -> h.post(failed)); }
            @Override public void terminal(ExtensionRun run, Runnable failed) {
                // 명령을 짓는 데 게스트의 파일을 읽는다: 메인 스레드에서 하지 않는다
                actions.terminal(run, t -> h.post(() -> {
                    if (act.isDestroyed()) return;
                    if (t == null && !session.commands.running().contains(run)) { failed.run(); return; }
                    act.phoneTerminal.open(run, () -> act.newCommandTerminal(t.command()));
                    if (t != null && t.held().getAsBoolean()) { session.commands.stop(run); failed.run(); }   // 여는 사이에 확장을 올리거나 지우기 시작했다
                }));
            }
            @Override public void monitor(ExtensionRun run, String label) {
                // 모니터가 없으면 띄울 곳이 없다: 프로그램을 기다리게 두지 않고 까닭을 보인다
                String problem = gather.state().monitor.problem();
                if (act.presentation == null && problem != null) showMonitorNotice(problem);
                else session.apps().openProgram(run, label);
            }
            @Override public boolean desktopShown() { return act.presentation != null && session.apps().front() == MonitorApps.Front.DESKTOP; }
            @Override public void tell(String text) {
                act.toast(PhoneHeadline.Toast.WARN, text);
                // 폰 터미널이 머리줄을 덮고 있으면 거기 쓴 글이 보이지 않는다
                if (act.phoneTerminal.isOpen()) android.widget.Toast.makeText(act, text, android.widget.Toast.LENGTH_LONG).show();
            }
            @Override public void later(long ms, Runnable r) { h.postDelayed(r, ms); }
            @Override public void changed() { gather.tilesChanged(); }
        };
    }

    private TileGrid grid(Typeface iconFace) {
        TileGrid g = new TileGrid(act, iconFace);
        g.setListener(this);
        pages.addView(g, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        return g;
    }

    /** 창 카드 (모니터 상태 창·고르기 창): 둥근 타일색, 맨 위에 작은 제목. 카드 안을 눌러도 창이 닫히지 않는다 */
    private LinearLayout overlayCard(String title) {
        LinearLayout card = new LinearLayout(act);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(48, 36, 48, 36);
        card.setBackground(round(TileGrid.TILE));
        card.setClickable(true);
        card.addView(label(title, 15, TileGrid.SUB, true));
        return card;
    }

    /**
     * 폰 화면 전체를 흐리게 덮고 가운데에 카드를 둔 창. 바깥(흐린 곳)을 누르면 onOutside. 처음엔 숨김.
     * 대화 상자(Dialog)가 아니라 같은 창 안의 뷰다: 포커스를 가져가지 않아 마우스·키보드 잡기가 풀리지 않는다
     */
    private FrameLayout overlay(LinearLayout card, Runnable onOutside) {
        FrameLayout o = new FrameLayout(act);
        o.setBackgroundColor(0x99000000);
        o.setVisibility(View.GONE);
        o.setOnClickListener(v -> onOutside.run());
        o.addView(card, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        root.addView(o, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        return o;
    }

    private TextView label(String s, float sp, int color, boolean bold) { return label(act, s, sp, color, bold); }

    /** 폰 화면의 한 줄 글 (넘치면 끝을 … 로). 문라이트 페이지도 쓴다 */
    static TextView label(android.content.Context c, String s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        io.github.gjaku1031.pocketop.ui.Fonts.pocketop(t, bold);
        return t;
    }

    // ================= 화면 전환 =================
    /** 시작 페이지 ({@link PhoneScreenTiles#startPage}: 모니터에 떠 있는 앱의 페이지, #102) 로 간다 */
    void showStartPage() {
        Page p = PhoneScreenTiles.startPage(session.monitorApp());
        android.util.Log.i(PocketopActivity.TAG, "폰 시작 페이지 " + p + " (모니터 앱 " + session.monitorApp() + ")");
        show(p);
    }

    void show(Page p) { show(p, true); }

    /** @param anew 새로 연다. 아니면 보던 것을 잇는다 ({@link #succeed}) */
    private void show(Page p, boolean anew) {
        tiles.go(p);
        widgets.wholeWidth(p == Page.MARKET);   // 목록과 상세가 나란히 선다 (#170)
        home.setVisibility(p == Page.HOME ? View.VISIBLE : View.GONE);
        desktop.setVisibility(p == Page.DESKTOP ? View.VISIBLE : View.GONE);
        mic.setVisibility(p == Page.MIC ? View.VISIBLE : View.GONE);
        camera.setVisibility(p == Page.CAMERA ? View.VISIBLE : View.GONE);
        audioPage.setVisibility(p == Page.AUDIO ? View.VISIBLE : View.GONE);
        if (p == Page.AUDIO) drawn.renewAudio();   // 새로 열면 음량 글도 지금 값으로
        noticeScroll.setVisibility(p == Page.NOTICES ? View.VISIBLE : View.GONE);
        moonPage.view.setVisibility(p == Page.MOONLIGHT ? View.VISIBLE : View.GONE);
        if (p == Page.MOONLIGHT) moonPage.shown();
        settingsView.view.setVisibility(p == Page.SETTINGS ? View.VISIBLE : View.GONE);
        if (p != Page.SETTINGS) hidePick();   // 즐겨찾기의 창도 다른 페이지로 가면 닫힌다
        if (!CableHelp.on(p)) cablePopup.setVisibility(View.GONE);
        licensesScroll.setVisibility(p == Page.LICENSES ? View.VISIBLE : View.GONE);
        if (p == Page.LICENSES) buildLicenses();
        licenseScroll.setVisibility(p == Page.LICENSE ? View.VISIBLE : View.GONE);
        reportPage.view.setVisibility(p == Page.REPORT ? View.VISIBLE : View.GONE);
        if (p == Page.REPORT) reportPage.shown();
        crashPage.view.setVisibility(p == Page.CRASHES ? View.VISIBLE : View.GONE);
        if (p == Page.CRASHES) crashPage.shown();
        widgetPage.view.setVisibility(p == Page.WIDGETS ? View.VISIBLE : View.GONE);
        if (p == Page.WIDGETS) widgetPage.draw();
        searchPage.view.setVisibility(p == Page.SEARCH ? View.VISIBLE : View.GONE);
        if (p == Page.SEARCH) searchPage.draw();
        marketPage.view.setVisibility(p == Page.MARKET ? View.VISIBLE : View.GONE);
        if (p == Page.MARKET && anew) marketPage.opened();
        themePage.view.setVisibility(p == Page.THEMES ? View.VISIBLE : View.GONE);
        if (p == Page.THEMES) themePage.draw();
        back.setVisibility(p == Page.HOME ? View.GONE : View.VISIBLE);
        title.setText(PhoneScreenTiles.title(p));
        if (p == Page.LICENSE) buildLicense();
        redraw();
        act.recapture();
    }

    void back() {
        Page to = tiles.back();
        if (to != null) show(to);
    }

    /** 뒤로 키: 모니터 상태 창·케이블 안내 창·고르기 창이 떠 있으면 창부터 닫는다 */
    boolean onBackKey() {
        if (popup.getVisibility() == View.VISIBLE) { closePopup(); return true; }
        if (cablePopup.getVisibility() == View.VISIBLE) { closeCableHelp(); return true; }
        if (pickPopup.getVisibility() == View.VISIBLE) { closePick(); return true; }
        if (tiles.back() == null) return false;
        back();
        return true;
    }

    /** 모니터 상태 창을 사람이 닫음 (바깥 누름·뒤로 키) */
    private void closePopup() {
        popupRule.dismissed();
        popup.setVisibility(View.GONE);
        act.recapture();
    }

    // ================= 케이블 안내 (#143) =================
    /** 확인할 차례를 보이는 창을 띄운다. 모니터가 잡히면 {@link #drawCableHelp} 가 닫는다. 답은 디버그 {@code gui "monitor help"} 의 것 */
    @NotShown("디버그 인텐트의 답")
    private String showCableHelp() {
        MonitorSummary m = gather.monitor();
        if (m.connected()) return "모니터가 있어 케이블 안내를 띄우지 않음";
        cableTitle.setText(Texts.get(R.string.cable_help));
        cablePlugged.setText(Texts.get(R.string.cable_help_plugged));
        cableNote.setText(Texts.get(R.string.cable_help_phone));
        cableSteps.removeAllViews();
        int n = 0;
        for (CableHelp.Step s : CableHelp.steps()) {
            TextView t = SettingsView.text(act, ++n + ". " + s.title(), 17, TileGrid.TEXT, true);
            t.setPadding(0, 18, 0, 4);
            cableSteps.addView(t);
            cableSteps.addView(SettingsView.text(act, s.text(), 16, TileGrid.TEXT, false));
        }
        cablePopup.setVisibility(View.VISIBLE);
        drawCableHelp(m);
        return "케이블 안내: 꽂힌 것이 보임=" + m.plugged();
    }

    private void drawCableHelp(MonitorSummary m) {
        String bar = CableHelp.bar(tiles.page(), m);
        cableBar.setVisibility(bar == null ? View.GONE : View.VISIBLE);
        if (bar != null) cableBar.setText(bar);
        String link = CableHelp.link(m);
        cableLink.setVisibility(link == null ? View.GONE : View.VISIBLE);
        if (link != null) cableLink.setText(link);
        cablePlugged.setVisibility(m.plugged() ? View.VISIBLE : View.GONE);
        if (m.connected()) cablePopup.setVisibility(View.GONE);
    }

    private void closeCableHelp() {
        cablePopup.setVisibility(View.GONE);
        act.recapture();
    }

    // ================= 머리줄 상태 글 (#303) =================
    /**
     * 머리줄을 그린다: 머리줄 module 의 한 목록 그대로 ({@link PhoneHeadline#parts}, #461). 잠깐 알림 → 카메라·마이크 아이콘 → 알릴 것,
     * 없으면 빈 줄 (#464). 글은 회색·주황, 카메라·마이크는 아이콘 (사용자 12-06): 켜짐 초록, 골라서 끔(빗금) 흰색, 막힘 노랑.
     * 글리프는 아이콘 글꼴(내장 Nerd, #462)에 있다. 넘치면 옆으로 흐른다 (#464). 누르면 아무 일 없다
     */
    private void refreshHeadline(PhoneHeadline.State s) {
        List<PhoneHeadline.Part> parts = session.headline().parts(s);
        if (parts.equals(shownHeadline)) return;
        shownHeadline = parts;
        android.text.SpannableStringBuilder b = new android.text.SpannableStringBuilder();
        for (PhoneHeadline.Part p : parts) {
            int at = b.length();
            b.append(p.text);
            int color;
            if (p.tone != null) {
                color = p.tone == io.github.gjaku1031.pocketop.media.MediaInUse.Tone.LIVE ? TileGrid.ON
                        : p.tone == io.github.gjaku1031.pocketop.media.MediaInUse.Tone.BLOCKED ? TileGrid.CAUTION : TileGrid.TEXT;
                b.setSpan(new android.text.style.TypefaceSpan(iconFace), at, b.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else {
                color = p.shade == PhoneHeadline.Shade.ORANGE ? TileGrid.WARN : TileGrid.SUB;
            }
            b.setSpan(new android.text.style.ForegroundColorSpan(color), at, b.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        status.setText(b);
    }

    /**
     * 디버그 {@code gui page} 의 답: 머리줄 제목과 보이는 페이지에 그린 것. 타일 페이지는 타일마다 'id|아이콘 U+XXXX|이름|부제|켜짐·흐림'
     * ({@link TileGrid#describe}), 소리 페이지는 줄. 실기에서 페이지마다 떠 바꾸기 전후를 견준다 (#482 T25)
     */
    String pageText() {
        String body;
        switch (tiles.page()) {
            case HOME: body = home.describe(); break;
            case DESKTOP: body = desktop.describe(); break;
            case MIC: body = mic.describe(); break;
            case CAMERA: body = camera.describe(); break;
            case MOONLIGHT: body = moonPage.describe(); break;
            case AUDIO: body = gather.state().audioRows().toString(); break;
            case NOTICES: body = gather.state().notices.rows().toString(); break;
            case SETTINGS: body = settingsView.describe(); break;
            case LICENSES: body = legal().toString(); break;
            case LICENSE: body = String.valueOf(license); break;
            case REPORT: body = reportPage.describe(); break;
            case CRASHES: body = crashPage.describe(); break;
            case WIDGETS: body = widgetPage.describe(); break;
            case SEARCH: body = searchPage.describe(); break;
            case MARKET: body = marketPage.describe(); break;
            case THEMES: body = themePage.describe(); break;
            default: body = "";
        }
        return title.getText() + " — " + body;
    }

    /** 디버그 답: 머리줄 전체 글과 관문이 읽는 카메라·마이크 부분 (같은 목록, #461) */
    @NotShown("디버그 인텐트의 답")
    String headlineText() {
        PhoneHeadline.State s = gather.headline();
        String t = session.headline().text(s);
        return (t == null ? "(빈 줄)" : t) + ", 머리줄 [" + session.headline().media(s) + "]";
    }

    // ================= 디버그 명령 (#483) =================
    /** 폰 화면이 디버그 등록표에 붙이는 낱말: 떨어져 있으면 등록표가 '폰 화면 없음' 으로 답한다 */
    private static final String[] DEBUG_WORDS = {"usage", "headline", "toast", "page", "monitor", "notice", "widget", "extension"};
    /** 디버그 진행 글의 열쇠 ({@code gui "toast progress …"}·{@code gui "toast end"}, #461) */
    private static final String DEBUG_PROGRESS = "debug";

    /**
     * 폰 사용량(#283)·위젯(#42)·머리줄 경우(#303)·머리줄 잠깐 알림(#461)·페이지(#303 스크린샷)·모니터 상태 창(#464)과
     * 주사율 목록 창(#474) 디버그 명령을 붙인다. gui monitor 의 모니터 화면 한 줄(#337)도 여기: 답에 폰 화면 창을 함께 쓰는 낱말이다
     */
    @NotShown("디버그 인텐트의 답")
    void attachDebug(DebugCommands d) {
        d.attach("usage", widgets.sources::debug);
        d.attach("widget", widgets::debug);
        d.attach("headline", DebugWords.headline(this::fakeHeadline));
        d.attach("toast", DebugWords.toast((kind, text) -> {
            act.toast(kind, text);
            return "잠깐 알림 " + kind + " — 머리줄: " + headlineText();
        }, text -> {
            if (text == null) session.headline().progressEnd(DEBUG_PROGRESS);
            else session.headline().progress(DEBUG_PROGRESS, text);
            return (text == null ? "진행 글 끝" : "진행 글") + " — 머리줄: " + headlineText();
        }));
        d.attach("page", DebugWords.page(p -> { show(p); return pageText(); }));   // 그린 타일·줄 (실기 비교, #482)
        d.attach("extension", DebugWords.extension(new DebugWords.ExtensionPocketop() {
            @Override public List<TileGrid.Tile> tiles() { return home.tiles.stream().filter(t -> t.source instanceof ExtensionTile).collect(java.util.stream.Collectors.toList()); }
            @Override public void press(TileGrid.Tile t) { onTile(t); }
            @Override public List<ExtensionSettings.Shown> settings() { return ((PocketopApp) act.getApplication()).extensionSettings().all(); }
            @Override public void press(ExtensionSettings.Shown s) { settingPresses.press(s); act.recapture(); }
            @Override public void change(ExtensionSettings.Shown s, Object to) { changeSetting(s.item(), now -> to); }
        }));
        d.attach("notice", sub -> {
            io.github.gjaku1031.pocketop.notice.AndroidNotices n = io.github.gjaku1031.pocketop.notice.AndroidNotices.of(act);
            if (sub.equals("skip on") || sub.equals("skip off")) n.skip.set(sub.endsWith("on"));
            else if (sub.equals("open")) openNotices();
            else if (sub.startsWith("ask ")) {
                io.github.gjaku1031.pocketop.notice.PocketopRequest r = debugRequest(sub.substring(4).trim());
                if (r == null) return "쓰는 법: notice | notice open | notice skip on|off | notice ask act|offer|approve|secret|show";
                // 답은 로그에만 남긴다. 받은 비밀값은 바로 지운다
                n.notices.post(r, a -> {
                    if (a.secret() != null) java.util.Arrays.fill(a.secret(), '\0');
                    android.util.Log.i(PocketopActivity.TAG, "디버그 요청의 끝: " + a.outcome());
                });
            }
            // 폰 관문이 읽는 한 줄이라 화면 글이 아니다
            return "skip=" + n.skip.on() + " waiting=" + n.notices.waiting().size() + " unread=" + n.notices.unread()
                    + " modal=" + act.modal.state() + " monitor=" + (act.presentation == null ? "없음" : act.presentation.modal.state())
                    + " past=" + gather.state().notices.rows();
        });
        d.attach("monitor", DebugWords.monitor(() -> act.presentation == null ? "모니터 화면 없음" : act.presentation.state(),
                this::showMonitorNotice, this::showRates, this::showCableHelp));
    }

    /** 붙인 낱말을 뗀다 (Activity 가 떠날 때) */
    void detachDebug(DebugCommands d) {
        for (String w : DEBUG_WORDS) d.detach(w);
    }

    /** 디버그 {@code gui "headline claude|keyboard|wifi|camera|mic|media|blocked|pacer|ubuntu|refresh|all|off"}: 머리줄·타일을 그 경우로. 답 */
    @NotShown("디버그 인텐트의 답")
    String fakeHeadline(String what) {
        boolean off = what.equals("off");
        PhoneHeadline.State f = off ? null : PhoneHeadline.State.fake(what);
        if (!off && f == null) return "쓰는 법: headline claude|keyboard|wifi|camera|mic|media|blocked|pacer|ubuntu|refresh|all|off";
        gather.fakeHeadline(f);   // 바뀜으로 다시 그린다
        return "머리줄: " + (off ? "진짜 값" : what) + " — " + headlineText();
    }

    // ================= 다시 그리기 (#458) =================
    /**
     * 폰 화면을 다시 그린다: 묶음을 새로 모아({@link PhoneScreenGather#state}) 머리줄과 모든 페이지를 ({@link PhoneScreenPages#draw}),
     * 모니터 상태 글이 바뀌었으면 모니터 상태 창도. 부르는 곳은 둘: 모으기의 '바뀌었다' 알림, 이 폰 화면이 페이지를 바꿀 때
     */
    private void redraw() {
        PhoneScreenState s = gather.state();
        if (tiles.page() == Page.MOONLIGHT) {
            if (s.moonLabel == null) { show(Page.HOME); return; }   // 보는 사이에 게임 스트리밍을 껐다 (#41)
            moonPage.refresh();
        }
        for (TileGrid g : new TileGrid[]{home, desktop, mic, camera}) g.setWide(!s.side);
        drawn.draw(s);
        noticeClear.setVisibility(tiles.page() == Page.NOTICES && !s.notices.past().isEmpty() ? View.VISIBLE : View.GONE);
        drawCableHelp(s.monitor);
        RateWindow.View v = rates.changed(s.monitor);
        if (v != null) buildRates(v);
        apply(popupRule.changed(s.monitor.problem()));   // 규칙이 같은 글은 거른다 (디버그로 띄운 창은 문제가 없으면 다음 그리기에 닫힌다, 예전처럼)
    }

    /** 타일 누름: 할 일은 {@link PhoneScreenTiles#press} 가 정하고, 여기서는 한다 */
    @Override public void onTile(TileGrid.Tile t) { act(tiles.press(t), t.source instanceof ExtensionTile e ? e.press() : null); }

    /** 확장의 위젯 누름 (#40) */
    void press(ExtensionPress p) { act(PhoneScreenTiles.press(p), p); }

    /** 즐겨찾기 타일을 누른 것과 같다 (모니터의 검색창) */
    void favourite(String id) { favourites.press(id); }

    /** @param p 확장의 것을 눌렀으면 그 할 일, 아니면 null */
    private void act(PhoneScreenTiles.Action a, ExtensionPress p) {
        switch (a.kind()) {
            case EXTENSION: presses.press(p); break;
            case FAVOURITE: favourites.press(a.key()); break;
            case PHONE_TERMINAL: act.phoneTerminal.open(); break;
            case OPEN_APP: act.openApp(a.app()); show(a.page()); break;
            case PAGE: show(a.page()); break;
            case NOTICES: openNotices(); break;
            case UBUNTU_SETTINGS: settingsView.open(SettingsPage.Group.UBUNTU); show(Page.SETTINGS); break;
            case QUIT_DESKTOP: act.quitDesktop(); break;
            case QUIT_POCKETOP:
                if (QuitLater.of(act).run(act)) break;   // '나중에' 로 미룬 우분투 일부터 (#17)
                act.quitPocketop(true);
                return;   // 확인 없이 바로 (#496). 화면이 곧 닫힌다: 다시 그리지 않는다
            case MOUSE: act.capture.toggleMouse(InputCapture.Cause.TILE); break;
            case KEYBOARD: act.capture.toggleKeyboard(InputCapture.Cause.TILE); break;
            case PICK:
                act.settings.setString(a.key(), a.value());
                android.util.Log.i(a.key().equals(PocketopSettings.MIC_DEVICE) ? "PocketopMic" : "PocketopCamera", "고름: " + a.key() + " = " + io.github.gjaku1031.pocketop.report.Masked.of(a.value()));
                io.github.gjaku1031.pocketop.settings.SettingEffects.of(act).changed(a.key());   // 설정 반영 표: 쓰는 중이면 바로 바꾸고 타일을 다시 (#459)
                break;
            default: break;
        }
        // 다시 그리기는 바뀜이 한다 (설정 반영 표·잡기·모니터 앱·무선 디버깅 관찰자, 페이지는 show): 예전엔 여기서 한 번 더 그렸다
        act.recapture();
    }

    private static android.graphics.drawable.Drawable round(int color) { return TileGrid.card(color, 18); }

    // ================= 소리 (왼쪽: 출력 장치, 오른쪽: 음량) =================
    android.media.AudioManager audioManager() { return (android.media.AudioManager) act.getSystemService(android.content.Context.AUDIO_SERVICE); }

    /** 오디오 출력 페이지를 그 줄들로 새로 만든다 ({@link PhoneScreenPages} 가 줄이 바뀔 때만 부른다) */
    private void buildAudio(List<PhoneScreenState.AudioRow> rows) {
        audioPage.removeAllViews();
        android.media.AudioManager am = audioManager();

        // 왼쪽 절반: 출력 장치 목록
        LinearLayout list = new LinearLayout(act);
        list.setOrientation(LinearLayout.VERTICAL);
        list.addView(label(Texts.get(R.string.pocketop_audio_outputs), 15, TileGrid.SUB, true));
        for (PhoneScreenState.AudioRow r : rows) {
            boolean on = r.on;
            LinearLayout row = new LinearLayout(act);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(28, 16, 28, 16);
            row.setBackground(round(on ? TileGrid.PRESSED : TileGrid.TILE));
            row.addView(label((on ? "● " : "○ ") + r.label, 17, on ? TileGrid.ON : TileGrid.TEXT, true));
            if (r.sub != null) row.addView(label(r.sub, 13, TileGrid.SUB, false));
            row.setFocusable(false);
            row.setOnClickListener(v -> { drawn.renewAudio(); act.setAudioTarget(r.key); act.recapture(); });   // Activity 가 모으기에 알려 다시 그린다
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, 10, 0, 0);
            list.addView(row, lp);
        }
        ScrollView ls = new ScrollView(act);
        ls.setFocusable(false);
        ls.addView(list);
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
        half.setMargins(0, 0, 24, 0);
        audioPage.addView(ls, half);

        // 오른쪽 절반: 음량 (Android 미디어 음량 — 지금 출력 장치에 적용)
        LinearLayout vol = new LinearLayout(act);
        vol.setOrientation(LinearLayout.VERTICAL);
        vol.setPadding(36, 24, 36, 24);
        vol.setBackground(round(TileGrid.TILE));
        vol.setGravity(Gravity.CENTER_HORIZONTAL);
        int max = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC);
        TextView title = label(Texts.get(R.string.pocketop_volume), 15, TileGrid.SUB, true);
        TextView pct = label("", 44, TileGrid.TEXT, true);
        pct.setGravity(Gravity.CENTER);
        android.widget.SeekBar bar = new android.widget.SeekBar(act);
        bar.setMax(max);
        bar.setProgress(am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC));
        bar.setScaleY(2.2f);
        bar.setFocusable(false);
        Runnable show = () -> {
            int v = am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC);
            pct.setText(Math.round(v * 100f / max) + "%");
            if (bar.getProgress() != v) bar.setProgress(v);
        };
        bar.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar s, int v, boolean user) {
                if (user) am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, v, 0);
                show.run();
            }
            @Override public void onStartTrackingTouch(android.widget.SeekBar s) { }
            @Override public void onStopTrackingTouch(android.widget.SeekBar s) { act.recapture(); }
        });
        LinearLayout btns = new LinearLayout(act);
        btns.setGravity(Gravity.CENTER);
        for (int dir : new int[]{-1, 1}) {
            TextView b = label(dir < 0 ? "－" : "＋", 34, TileGrid.TEXT, true);
            b.setGravity(Gravity.CENTER);
            b.setBackground(round(TileGrid.PRESSED));
            b.setOnClickListener(v -> {
                am.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC,
                        dir < 0 ? android.media.AudioManager.ADJUST_LOWER : android.media.AudioManager.ADJUST_RAISE, 0);
                show.run();
                act.recapture();
            });
            b.setFocusable(false);
            LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(0, 130, 1f);
            bl.setMargins(12, 0, 12, 0);
            btns.addView(b, bl);
        }
        vol.addView(title, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        vol.addView(pct, pl);
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        sl.setMargins(0, 0, 0, 40);
        vol.addView(bar, sl);
        vol.addView(btns, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        audioPage.addView(vol, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f));
        show.run();
    }

    // ================= 알림 (#16) =================
    /** 알림 타일·시스템 알림 누름: 기다리는 요청이 있으면 폰 모달이 차례로, 없으면 지난 알림 목록 (결정 41) */
    void openNotices() {
        if (act.modal.open()) return;
        show(Page.NOTICES);
        io.github.gjaku1031.pocketop.notice.AndroidNotices.of(act).notices.markRead();
    }

    private void openFrom(io.github.gjaku1031.pocketop.notice.Notices.Opens to) {
        switch (to) {
            case CRASH_REPORTS:
                settingsView.open(SettingsPage.Group.ABOUT, SettingsPage.CRASH_NOTE);
                show(Page.SETTINGS);
                break;
        }
    }

    /** 지난 알림 페이지를 그 줄들로 새로 만든다 ({@link PhoneScreenPages} 가 줄이 바뀔 때만 부른다): 제목, 아래에 결과와 때, 오른쪽에 지우기. 여는 자리가 있는 줄은 누를 수 있다 */
    private void buildNotices(List<NoticeBoard.Row> rows) {
        noticePage.removeAllViews();
        if (rows.isEmpty()) noticePage.addView(label(io.github.gjaku1031.pocketop.text.Texts.get(R.string.notice_none), 18, TileGrid.SUB, false));
        for (NoticeBoard.Row r : rows) {
            LinearLayout line = new LinearLayout(act);
            line.setGravity(Gravity.CENTER_VERTICAL);
            line.setBackground(round(TileGrid.TILE));
            LinearLayout words = new LinearLayout(act);
            words.setOrientation(LinearLayout.VERTICAL);
            words.setPadding(28, 14, 0, 14);
            for (TextView t : new TextView[]{label(r.title(), 18, TileGrid.TEXT, true), label(r.sub(), 13, TileGrid.SUB, false)}) {
                t.setSingleLine(false);
                t.setEllipsize(null);
                words.addView(t);
            }
            line.addView(words, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            if (r.past().opens() != null) {
                SettingsView.press(act, line, TileGrid.TILE, () -> openFrom(r.past().opens()));
                line.setPadding(0, 0, 0, 0);   // 여백은 글과 지우기가 저마다 갖고 있다
                line.addView(label("›", 24, TileGrid.SUB, true));
            }
            TextView remove = label("×", 24, TileGrid.SUB, true);
            remove.setGravity(Gravity.CENTER);
            remove.setContentDescription(Texts.get(R.string.notice_remove, r.title()));
            SettingsView.press(act, remove, TileGrid.TILE, () -> {
                io.github.gjaku1031.pocketop.notice.AndroidNotices.of(act).notices.removePast(r.past());
                act.recapture();
            });
            line.addView(remove);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, 10, 0, 0);
            noticePage.addView(line, lp);
        }
    }

    // ================= 설정 (#15, ADR-0035) =================
    private ScrollView emptyScroll() {
        ScrollView s = new ScrollView(act);
        s.setFocusable(false);
        s.setPadding(28, 8, 28, 20);
        pages.addView(s, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        return s;
    }

    /** 바탕을 칠한다: 배경 그림이 있으면 그림, 없으면 고른 배경색. 타일 페이지는 바탕을 칠하지 않아 이것이 비친다 */
    void paint() {
        PocketopLook look = act.look();
        Wallpaper picture = Wallpaper.open(PocketopSettings.wallpapers(act), look.wallpaper(), look.colors());
        root.getChildAt(0).setBackground(picture != null ? picture : new ColorDrawable(look.colors().get(PocketopColors.Shade.BACKGROUND)));
    }

    /** 언어가 바뀌었다: 한 번 적고 두는 글을 고친다. 나머지는 바로 뒤의 다시 그리기가 고친다 */
    void relabel() {
        title.setText(PhoneScreenTiles.title(tiles.page()));
        popupTitle.setText(MonitorSummary.title());
        noticeClear.setText(Texts.get(R.string.notice_clear));
        widgets.relabel();
        drawn.renewAudio();
        drawn.renewMarket();   // 목록의 이름은 MarketDesk 가 새 언어로 다시 견준 뒤에 또 그린다
        if (tiles.page() == Page.LICENSE || tiles.page() == Page.LICENSES || tiles.page() == Page.REPORT || tiles.page() == Page.CRASHES || tiles.page() == Page.WIDGETS || tiles.page() == Page.SEARCH || tiles.page() == Page.THEMES) show(tiles.page());
    }

    private void pressSetting(SettingsPage.Row r) {
        SettingsPage.Press p = SettingsPage.press(r);
        switch (p.what()) {
            case COMMAND: command(p.command(), p::args); break;
            case OPTIONS: showPick(r); break;
            case LICENSES: show(Page.LICENSES); break;
            case REPORT: show(Page.REPORT); break;
            case CRASH_REPORTS:
                PocketopSettings.setCrashReports(act, !r.on());
                io.github.gjaku1031.pocketop.settings.SettingEffects.of(act).changed(PocketopSettings.CRASH_REPORTS);   // 바뀜으로 다시 그린다
                break;
            case CRASHES: show(Page.CRASHES); break;
            case WIDGETS: show(Page.WIDGETS); break;
            case THEMES: show(Page.THEMES); break;
            case WIRELESS: act.toggleWireless(); break;
            case PERMISSIONS: act.startActivity(io.github.gjaku1031.pocketop.setup.SetupActivity.intent(act)); break;
            case UNBLOCK:
                PocketopSettings.putExtension(act, r.id(), null);
                io.github.gjaku1031.pocketop.settings.SettingEffects.of(act).changed(r.id());   // 바뀜으로 다시 그린다
                break;
            case UNMUTE:
                io.github.gjaku1031.pocketop.extension.MutedTargets.Target t = SettingsPage.mutedTarget(r);
                ((PocketopApp) act.getApplication()).muteTarget(t.ext(), t.target(), false);
                break;
            case GUIDE: act.showGuide(); break;
            case RATES: showRates(); break;
            case CABLE_HELP: showCableHelp(); break;
            case REFRESH: nowOrLater(r, SettingsUbuntu.REFRESH, null); break;
            case FILE: act.pickFile(p.command()); break;
            case BACKUP: if (free()) act.pickBackup(false); break;
            case RESTORE:
                if (QuitLater.of(act).command() != null) nowOrLater(r, null, null); else if (free()) act.pickBackup(true);
                break;
            case EXTENSION_ADD: askRepository(); break;
            case EXTENSION: extensionSetting(r, settingPresses::press); break;
            case SKIP: io.github.gjaku1031.pocketop.notice.AndroidNotices.of(act).skip.set(!r.on()); break;
            default: break;
        }
        act.recapture();
    }

    private final ExtensionSettingPresses settingPresses = new ExtensionSettingPresses(new ExtensionSettingPresses.Port() {
        @Override public void change(ExtensionSetting s, UnaryOperator<Object> to) { changeSetting(s, to); }
        @Override public void choose(ExtensionSetting s, String image) { changePicture(s.ext() + "/" + s.id(), all -> all.choose(s.ext(), s.id(), image)); }
        @Override public void photo(ExtensionSetting s) { act.pickPhoto(s.ext(), s.id()); }
        @Override public void pick(String title, List<ExtensionSettingPresses.Choice> choices) {
            clearPick(title);
            for (ExtensionSettingPresses.Choice o : choices) {
                TextView t = SettingsView.text(act, (o.on() ? "● " : "○ ") + o.label(), 17, o.on() ? TileGrid.ON : TileGrid.TEXT, true);
                t.setGravity(Gravity.CENTER_VERTICAL);
                SettingsView.press(act, t, TileGrid.TILE, () -> { closePick(); o.then().run(); });
                pickRows.addView(t, SettingsView.gap(act));
            }
            pickPopup.setVisibility(View.VISIBLE);
        }
        @Override public void type(ExtensionSetting s, String now, Consumer<String> done) {
            moonPage.type(s.label(), s.sub(), "", Texts.get(R.string.page_ok), text -> s.accepts(text) ? text : null, done, e -> {
                e.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
                e.setFilters(new android.text.InputFilter[] {new android.text.InputFilter.LengthFilter(s.maxLength())});
                e.setText(now);
                e.setSelection(e.length());
            });
        }
        @Override public void pairs(ExtensionSetting s, String now) { keyPairs.open(s, now); }
        @Override public void run(ExtensionRun run, Runnable failed) { ((PocketopApp) act.getApplication()).actions().press(run, () -> h.post(failed)); }
        @Override public void open(String builtin) {
            PhoneScreenTiles.Page p = PhoneScreenTiles.page(builtin);
            if (p != null) show(p);
        }
        @Override public void tell(String text) { act.toast(PhoneHeadline.Toast.WARN, text); }
    });

    /** 값은 누른 차례대로 쓴다 */
    private static final java.util.concurrent.ExecutorService SETTING_WRITES = java.util.concurrent.Executors.newSingleThreadExecutor(r -> new Thread(r, "pocketop-extension-setting"));

    void changeSetting(ExtensionSetting s, UnaryOperator<Object> to) {
        SETTING_WRITES.execute(() -> {
            try {
                ((PocketopApp) act.getApplication()).extensionSettings().change(s.ext(), s.id(), to);   // 바뀜으로 다시 그린다
            } catch (java.io.IOException e) {
                android.util.Log.w("PocketopExtension", "확장의 설정값을 적지 못함: " + s.ext() + "/" + s.id(), e);
                String why = io.github.gjaku1031.pocketop.failure.FailureText.text(e);
                h.post(() -> act.toast(PhoneHeadline.Toast.WARN, why));
            }
        });
    }

    private interface PictureChange { boolean in(ExtensionSettings all) throws java.io.IOException; }

    private void changePicture(String name, PictureChange change) {
        SETTING_WRITES.execute(() -> {
            String why;
            try {
                if (change.in(((PocketopApp) act.getApplication()).extensionSettings())) return;
                why = Texts.get(R.string.setting_picture_again);
            } catch (java.io.IOException e) {
                why = io.github.gjaku1031.pocketop.failure.FailureText.of("PocketopExtension", Texts.get(R.string.setting_picture_failed), e);
            }
            String text = why;
            android.util.Log.w("PocketopExtension", "그림을 바꾸지 못함: " + name);
            h.post(() -> act.toast(PhoneHeadline.Toast.WARN, text));
        });
    }

    /** 앱이나 확장의 설정에 쓸 그림을 갤러리에서 골랐다 */
    void pickedPhoto(String ext, String id, android.net.Uri photo) { changePicture(ext + "/" + id, all -> all.photo(ext, id, photo.toString())); }

    private void extensionSetting(SettingsPage.Row r, Consumer<ExtensionSettings.Shown> then) {
        ExtensionSettings.Shown s = SettingsExtensions.find(r, ((PocketopApp) act.getApplication()).extensionSettings().all());
        if (s != null) then.accept(s);
        act.recapture();
    }

    /** 저장소 주소로 확장 추가 (결정 92): 마켓의 커뮤니티 칸에 더하고 거기를 보인다. 까는 것은 거기서 고른 뒤다 */
    private void askRepository() {
        moonPage.type(Texts.get(R.string.settings_extension_add), Texts.get(R.string.settings_extension_add_sub), "https://github.com/example/extension", Texts.get(R.string.settings_extension_add_yes),
                text -> Repository.typed(text) == null ? null : text, text -> {
                    show(Page.MARKET);
                    if (!marketPage.add(Repository.typed(text))) act.toast(PhoneHeadline.Toast.WARN, Texts.get(R.string.market_busy));
                });
    }

    /** 마켓의 '파일에서 깔기' (이 저장소 #171). 화면이 그려진 뒤에 개발자 옵션이 꺼졌을 수 있어 누를 때와 고른 뒤에 다시 본다 */
    private void askExtensionFile() {
        if (!new PocketopSettings(act).developer()) marketPage.opened();   // 단추를 거둔다
        else if (((PocketopApp) act.getApplication()).market().state().busy()) act.toast(PhoneHeadline.Toast.WARN, Texts.get(R.string.market_busy));
        else act.pickExtension();
    }

    /** 파일 창에서 확장 꾸러미를 골랐다 */
    void pickedExtension(android.net.Uri file) {
        if (!new PocketopSettings(act).developer()) return;
        android.content.ContentResolver from = act.getApplicationContext().getContentResolver();
        show(Page.MARKET);
        if (!marketPage.install(() -> {
            try {
                java.io.InputStream in = from.openInputStream(file);
                if (in == null) throw new java.io.FileNotFoundException("파일을 내주지 않음");
                return in;
            } catch (RuntimeException e) {   // 파일을 내주는 앱이 던진 것이 그대로 넘어온다
                throw new java.io.IOException(e);
            }
        })) act.toast(PhoneHeadline.Toast.WARN, Texts.get(R.string.market_busy));
    }

    /** 설정 화면의 누름을 명령 코어로. 값이 바뀐 것은 줄에 보이니 답은 알릴 것이 있을 때만 머리줄에 */
    private void command(String name, java.util.function.Supplier<java.util.Map<String, String>> args) { command(name, args, null); }

    private void command(String name, java.util.function.Supplier<java.util.Map<String, String>> args, android.net.Uri picked) { command(name, args, picked, SettingsPage.quiet(name)); }

    /**
     * @param picked 시스템 파일 창에서 고른 파일, 없으면 null
     * @param quiet  잘 된 답은 알리지 않는다 (바뀐 것이 화면에 보인다)
     */
    private void command(String name, java.util.function.Supplier<java.util.Map<String, String>> args, android.net.Uri picked, boolean quiet) {
        android.content.Context app = act.getApplicationContext();
        PocketopMcp mcp = PocketopMcp.get(act);
        mcp.screen.run(name, args, picked == null ? null : picked.toString(), reply -> {
            if (reply.error && picked != null && name.equals("backup_export")) io.github.gjaku1031.pocketop.guest.Backup.deleteIfEmpty(app, picked);
            // 몇 분 걸리는 일은 그새 화면이 새로 만들어졌을 수 있다: 지금 화면에 알린다. 로그 꼬리 같은 뒷줄은 머리줄에 맞지 않아 첫 줄만
            if (reply.error && name.equals(SettingsUbuntu.RESTORE)) act.runOnUiThread(act::openGuide);   // 설치 가이드에서 고른 복원을 그만뒀다: 우분투 단계로 돌아간다
            if (reply.error) mcp.tell(PhoneHeadline.Toast.WARN, reply.text.split("\n")[0]);
            else if (!quiet) mcp.tell(PhoneHeadline.Toast.INFO, reply.text);
        });
        act.recapture();
    }

    /** 우분투를 만지는 일이 없나. 있으면 알린다: 파일을 다 고른 뒤에 안 된다고 하지 않게 */
    private boolean free() {
        String busy = io.github.gjaku1031.pocketop.guest.GuestWork.PROCESS.now();
        if (busy != null) act.toast(PhoneHeadline.Toast.WARN, Texts.get(R.string.ubuntu_work_busy, busy));
        return busy == null;
    }

    /** 설치 가이드의 '백업에서 가져오기' (#24) */
    void restoreFromGuide() { if (free()) act.pickBackup(true); }

    /** 설정의 글꼴·테마 파일을 시스템 파일 창에서 골랐다 */
    void pickedFor(String command, android.net.Uri file) { command(command, java.util.Map::of, file); }

    /** 시스템 파일 창에서 백업을 골랐다 */
    void picked(boolean restore, android.net.Uri file) {
        if (!restore) { command("backup_export", java.util.Map::of, file); return; }
        nowOrLater(null, SettingsUbuntu.RESTORE, file);
    }

    /**
     * 모니터에서 연 프로그램이 닫히는 일: 열린 것이 있으면 지금 할지 종료할 때 할지 묻는다 (결정 71). 이미 미룬 일이 있으면 그것을 그만둘 수도 있다
     * @param command 할 일. null 이면 미룬 것을 어떻게 할지만 묻는다
     */
    private void nowOrLater(SettingsPage.Row r, String command, android.net.Uri picked) {
        QuitLater later = QuitLater.of(act);
        // 갱신은 떠 있는 데스크탑을 내리고 할 뿐이고, 복원은 우분투의 프로그램을 모두 끝낸다
        boolean open = SettingsUbuntu.REFRESH.equals(command) ? act.desktopOpen() : act.monitorOpen(), waiting = later.command() != null;
        if (command != null && !free()) return;
        Runnable now = command == null ? () -> act.pickBackup(true)
                : () -> command(command, () -> command.equals(SettingsUbuntu.REFRESH) ? SettingsUbuntu.refresh(act.desktopOpen()) : java.util.Map.of(), picked);
        if (!open && !waiting) { now.run(); return; }
        java.util.Map<String, Runnable> what = new java.util.LinkedHashMap<>();
        what.put(Texts.get(R.string.later_now), () -> { later.clear(); now.run(); });
        if (command != null && open) what.put(Texts.get(R.string.later_quit), () -> later.set(command, picked == null ? null : picked.toString()));
        if (waiting) what.put(Texts.get(R.string.later_cancel), later::clear);
        ask(r == null ? Texts.get(R.string.settings_ubuntu_restore) : r.label(), open ? Texts.get(R.string.ubuntu_closes) : null, what);
    }

    /** 테마를 골랐다. 입은 것을 벗겨야 하고 그 뒤에 바뀐 것이 있으면 묻는다 (규격 3.7, 기본은 되돌리기) */
    private void pickTheme(ThemeRows.Row r) {
        io.github.gjaku1031.pocketop.extension.ThemeWork work = ((PocketopApp) act.getApplicationContext()).themeWork();
        work.pick(r.key(), changed -> {
            java.util.Map<String, Runnable> what = new java.util.LinkedHashMap<>();
            what.put(Texts.get(R.string.themes_ask_restore), () -> work.go(r.key(), false));
            what.put(Texts.get(R.string.themes_ask_keep), () -> work.go(r.key(), true));
            ask(Texts.get(R.string.themes_ask_title), String.join("\n", changed), what);
        });
    }

    /** 고를 것을 띄운다. 이름 → 할 일 */
    void ask(String title, String text, java.util.Map<String, Runnable> what) {
        clearPick(title);
        if (text != null) pickRows.addView(SettingsView.text(act, text, 15, TileGrid.SUB, false), SettingsView.gap(act));
        what.forEach((name, r) -> {
            TextView t = SettingsView.text(act, name, 17, TileGrid.TEXT, true);
            t.setGravity(Gravity.CENTER_VERTICAL);
            SettingsView.press(act, t, TileGrid.TILE, () -> { closePick(); r.run(); });
            pickRows.addView(t, SettingsView.gap(act));
        });
        pickPopup.setVisibility(View.VISIBLE);
    }

    /** 고르기 창에 이 뷰를 띄운다 (아이콘 고르기) */
    void pick(String title, View body) {
        clearPick(title);
        pickRows.addView(body, SettingsView.gap(act));
        pickPopup.setVisibility(View.VISIBLE);
    }

    /** 고르기 창이 바뀐 횟수: 늦게 온 답이 그새 닫히거나 다른 것이 된 창을 덮지 않게 */
    int picks() { return picks; }

    /** 홈에 그린 타일 */
    List<TileGrid.Tile> homeTiles() { return home.tiles; }

    // ================= 아이콘 이미지 (사용자 12-15) =================
    /** 즐겨찾기가 아닌 홈 타일을 꾹 눌러 제자리에 놓았다: 고칠 수 있는 것은 아이콘 이미지뿐이다 */
    private void tileMenu(TileGrid.Tile t) {
        java.util.Map<String, Runnable> what = new java.util.LinkedHashMap<>();
        iconChoices(t.id, what);
        ask(t.label, null, what);
    }

    /** 고르기 창에 아이콘 이미지의 줄을 더한다: 사진 고르기와, 이미 골랐으면 기본 아이콘으로 */
    void iconChoices(String id, java.util.Map<String, Runnable> what) {
        what.put(Texts.get(R.string.tile_icon_image), () -> act.pickTileIcon(id));
        if (act.settings.tileIcons().file(id) != null) what.put(Texts.get(R.string.tile_icon_default), () -> dropTileIcon(id));
    }

    /** 그 타일을 기본 아이콘으로. 그림이 없으면 아무 일 없다 */
    void dropTileIcon(String id) { TileIconFiles.drop(act, id, name -> { if (name != null) tileIconChanged(name); }); }

    /** 갤러리에서 그 타일의 아이콘 이미지를 골랐다. 그새 홈에서 사라진 타일이면 버린다 */
    void pickedTileIcon(String id, android.net.Uri photo) {
        if (home.tiles.stream().noneMatch(t -> t.id.equals(id))) return;
        TileIconFiles.save(act, id, photo, home.tileSize(), this::tileIconChanged, why -> {
            if (!act.isDestroyed()) act.toast(PhoneHeadline.Toast.WARN, why);
        });
    }

    /** 파일이 바뀌었다: 읽어 둔 것을 버리고, 짝이 바뀐 것으로 홈을 다시 그린다 */
    private void tileIconChanged(String name) {
        tileImages.forget(name);
        io.github.gjaku1031.pocketop.settings.SettingEffects.of(act).changed(PocketopSettings.TILE_ICONS);
    }

    private void showPick(SettingsPage.Row r) {
        // 지금 값이 아니라 할 일을 고르는 줄
        if (SettingsPage.actions(r.id())) {
            java.util.Map<String, Runnable> what = new java.util.LinkedHashMap<>();
            for (SettingsPage.Option o : SettingsPage.options(r.id(), SettingsPage.Values.NONE)) {
                SettingsPage.Press p = SettingsPage.choose(r.id(), o.value());
                what.put(o.label(), () -> command(p.command(), p::args));
            }
            ask(r.label(), null, what);
            return;
        }
        clearPick(r.label());
        for (SettingsPage.Option o : SettingsPage.options(r.id(), AndroidPhoneScreenSources.settingsPage(act))) {
            TextView t = SettingsView.text(act, (o.on() ? "● " : "○ ") + o.label(), 17, o.on() ? TileGrid.ON : TileGrid.TEXT, true);
            t.setGravity(Gravity.CENTER_VERTICAL);
            SettingsView.press(act, t, TileGrid.TILE, () -> {
                closePick();
                command(SettingsPage.SET, () -> SettingsPage.set(r.id(), o.value()));
            });
            pickRows.addView(t, SettingsView.gap(act));
        }
        pickPopup.setVisibility(View.VISIBLE);
    }

    void closePick() {
        hidePick();
        act.recapture();
    }

    private void hidePick() {
        picks++;
        rates.close();
        pickPopup.setVisibility(View.GONE);
    }

    /** 고르기 창을 이 제목의 빈 창으로 */
    private void clearPick(String title) {
        picks++;
        rates.close();
        pickTitle.setText(title);
        pickRows.removeAllViews();
    }

    private List<Legal.Doc> legal() {
        try {
            return Legal.list(act.getAssets());
        } catch (java.io.IOException e) {
            android.util.Log.w(PocketopActivity.TAG, "라이선스 목록을 읽지 못함", e);
            return List.of();
        }
    }

    private void buildLicenses() {
        LinearLayout list = SettingsView.column(act);
        for (Legal.Doc d : legal()) {
            LinearLayout row = SettingsView.column(act);
            row.addView(SettingsView.text(act, d.name(), 17, TileGrid.TEXT, true));
            row.addView(SettingsView.text(act, d.path(), 13, TileGrid.SUB, false));
            SettingsView.press(act, row, TileGrid.TILE, () -> { license = d; show(Page.LICENSE); });
            list.addView(row, SettingsView.gap(act));
        }
        licensesScroll.removeAllViews();
        licensesScroll.addView(list);
    }

    private void buildLicense() {
        licenseScroll.removeAllViews();
        if (license == null) return;   // 디버그로 바로 연 때
        title.setText(license.name());
        try {
            licenseScroll.addView(SettingsView.text(act, Legal.text(act.getAssets(), license), 13, TileGrid.TEXT, false));
        } catch (java.io.IOException e) {
            android.util.Log.w(PocketopActivity.TAG, "라이선스를 읽지 못함: " + license.path(), e);
        }
        licenseScroll.scrollTo(0, 0);
    }

    /**
     * 디버그 {@code gui "notice ask <종류>"} (#19): 그 종류의 요청 하나를 줄에 세운다. 폰 모달과 모니터 모달이 같은 요청을 띄우고
     * 한쪽의 답으로 둘 다 닫히는지, 종류마다 모니터에서 무엇이 되는지를 실기에서 본다. 아무 일도 하지 않는 요청이다. 모르는 종류면 null
     */
    @NotShown("디버그 요청의 글")
    private static io.github.gjaku1031.pocketop.notice.PocketopRequest debugRequest(String kind) {
        switch (kind) {
            case "act": return io.github.gjaku1031.pocketop.notice.PocketopRequest.act("debug-act", "디버그: 하기 요청", "아무 일도 하지 않는 시험 요청이에요.", "하기");
            case "offer": return io.github.gjaku1031.pocketop.notice.PocketopRequest.offer("debug-offer", "디버그: 조용한 권유", "알림 타일이나 시스템 알림을 눌러야 떠요.", "하기", null);
            case "approve": return io.github.gjaku1031.pocketop.notice.PocketopRequest.approve("디버그: 허용 요청", "아무 일도 하지 않는 시험 요청이에요.");
            case "secret": return io.github.gjaku1031.pocketop.notice.PocketopRequest.secret("디버그: 비밀값 요청", "넣은 값은 바로 지워요.", "아무 글");
            case "show": return io.github.gjaku1031.pocketop.notice.PocketopRequest.show("debug-show", "디버그: 코드 보이기", "모니터에는 뜨지 않아요.", "1234");
            default: return null;
        }
    }

    /** 디버그 {@code gui "monitor notice [글]"}: 그 글로 모니터 상태 창을 띄운다 (같은 글이어도). 답 */
    @NotShown("디버그 인텐트의 답")
    String showMonitorNotice(String text) {
        popupRule.force(text);
        apply(MonitorStatusPopup.Act.SHOW);
        return "모니터 상태 창: " + text;
    }

    /**
     * 주사율 목록 창을 띄운다 (#474, 주사율 줄 누름·디버그 {@code gui "monitor rates"}): 모니터가 알리는 주사율, 도는 것에 '· 지금'.
     * 누르면 다음에 꽂을 때 걸 값으로 고른다 (#31). 고를 수 없는 폰에서는 까닭과 함께 보기만 한다. 떠 있는 동안 모니터를 따라간다 (#133).
     * 답 = 보인 목록 한 줄
     */
    String showRates() {
        clearPick(MonitorSummary.rateLabel());
        String shown = buildRates(rates.open(gather.monitor()));   // 묶음과 같은 모니터 요약
        pickPopup.setVisibility(View.VISIBLE);
        return shown;
    }

    /** 주사율 창의 줄을 새로 만든다. 답 = 보인 목록 한 줄 */
    private String buildRates(RateWindow.View m) {
        String why = io.github.gjaku1031.pocketop.capability.Capabilities.of(act).unsupported(PocketopSettings.MONITOR_HZ);
        List<String> notes = new java.util.ArrayList<>();
        notes.add(m.canPick() ? Texts.get(R.string.monitor_rate_note) : Texts.get(R.string.capability_setting_unsupported, why == null ? "" : why));
        if (m.pickMissing()) notes.add(Texts.get(R.string.monitor_rate_missing, act.settings.monitorHz() + "Hz"));
        pickRows.removeAllViews();
        for (String n : notes) pickRows.addView(SettingsView.text(act, n, 15, TileGrid.SUB, false), SettingsView.gap(act));
        StringBuilder b = new StringBuilder();
        for (MonitorSummary.Rate r : m.rates()) {
            String name = r.current() ? Texts.get(R.string.pocketop_rate_now, r.text()) : r.text();
            boolean pick = m.canPick() && r.settable();
            TextView t = SettingsView.text(act, pick ? (r.picked() ? "● " : "○ ") + name : name, 17, (m.canPick() ? r.picked() : r.current()) ? TileGrid.ON : TileGrid.TEXT, true);
            t.setGravity(Gravity.CENTER_VERTICAL);
            if (pick) SettingsView.press(act, t, TileGrid.TILE, () -> {
                closePick();
                command(SettingsPage.SET, () -> SettingsPage.set(PocketopSettings.MONITOR_HZ, String.valueOf(r.hz())));
            });
            pickRows.addView(t, SettingsView.gap(act));
            b.append(b.length() > 0 ? " " : "").append(r.current() ? "[" + r.text() + "]" : r.text()).append(r.picked() ? "*" : "");
        }
        @NotShown("디버그 인텐트의 답") String shown = "주사율 목록: " + (b.length() == 0 ? "—" : b);
        android.util.Log.i(PocketopActivity.TAG, shown);
        return shown;
    }

    private void apply(MonitorStatusPopup.Act a) {
        if (a == MonitorStatusPopup.Act.SHOW) {
            popupText.setText(popupRule.shown());
            popup.setVisibility(View.VISIBLE);
            android.util.Log.i(PocketopActivity.TAG, "모니터 상태 창: " + popupRule.shown());
        } else if (a == MonitorStatusPopup.Act.CLOSE) {
            popup.setVisibility(View.GONE);
        }
    }

    // ================= 보임 =================
    private boolean started;

    /** 모습이 바뀌어 새로 세운 폰 화면이 앞의 폰 화면에서 보이던 것을 잇는다. 앞의 것은 멈추고 다시 쓰지 않는다 */
    void succeed(PhoneScreen old) {
        boolean shown = old.started;
        if (shown) old.stop();
        license = old.license;
        settingsView.open(old.settingsView.group());
        gather.monitorProblem(old.gather.monitorProblem());
        // 같은 문제를 새로 생긴 것처럼 다시 띄우지 않는다. 떠 있던 창은 그대로 떠 있다
        popupRule = old.popupRule;
        if (popupRule.shown() != null) apply(MonitorStatusPopup.Act.SHOW);
        marketPage.succeed(old.marketPage);   // 입던 테마를 마켓에서 지우면 이 페이지에서 새로 세워진다
        show(old.tiles.page(), false);
        if (old.cablePopup.getVisibility() == View.VISIBLE) showCableHelp();   // show 가 닫은 뒤에
        if (shown) start();
    }

    /** Activity 가 보이기 시작할 때: 위젯을 돌리기 시작, 폰 화면 상태 구독 (멈춘 동안 바뀐 것을 바로 그린다) */
    void start() {
        started = true;
        widgets.start();
        ((PocketopApp) act.getApplicationContext()).themeWork().addObserver(themesChanged);
        ((PocketopApp) act.getApplicationContext()).declared().addObserver(themesChanged);
        themesChanged.run();
        gather.start(this::redraw);
        ((PocketopApp) act.getApplication()).market().glance();
        if (tiles.page() == Page.MOONLIGHT) moonPage.shown();
    }

    /** Activity 가 안 보일 때: 듣기와 위젯을 멈춘다 (뒤에서 다시 그리지 않게, 옛 Activity 가 붙잡히지 않게, 셸 권한을 닫게) */
    void stop() {
        started = false;
        widgets.stop();
        ((PocketopApp) act.getApplicationContext()).themeWork().removeObserver(themesChanged);
        ((PocketopApp) act.getApplicationContext()).declared().removeObserver(themesChanged);
        gather.stop();
    }
}
