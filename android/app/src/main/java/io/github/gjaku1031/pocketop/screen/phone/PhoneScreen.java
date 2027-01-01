package io.github.gjaku1031.pocketop.screen.phone;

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

import io.github.gjaku1031.pocketop.headline.PhoneHeadline;
import io.github.gjaku1031.pocketop.command.DebugCommands;
import io.github.gjaku1031.pocketop.command.DebugWords;
import io.github.gjaku1031.pocketop.PocketopActivity;
import io.github.gjaku1031.pocketop.command.PocketopCommands;
import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.screen.phone.PhoneScreenTiles.Page;
import io.github.gjaku1031.pocketop.favourite.Favourite;
import io.github.gjaku1031.pocketop.favourite.Favourites;
import io.github.gjaku1031.pocketop.input.InputCapture;
import io.github.gjaku1031.pocketop.moonlight.StreamMenu;
import io.github.gjaku1031.pocketop.screen.moonlight.MoonlightPage;
import io.github.gjaku1031.pocketop.screen.settings.ColorPicker;
import io.github.gjaku1031.pocketop.screen.settings.LicensePage;
import io.github.gjaku1031.pocketop.screen.settings.ReportPage;
import io.github.gjaku1031.pocketop.screen.settings.SettingsPage;
import io.github.gjaku1031.pocketop.screen.settings.SettingsUbuntu;
import io.github.gjaku1031.pocketop.screen.settings.SettingsView;
import io.github.gjaku1031.pocketop.screen.settings.QuitLater;
import io.github.gjaku1031.pocketop.session.Session;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.settings.HomeSlots;
import io.github.gjaku1031.pocketop.settings.TileIconFiles;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.ui.Palette;
import io.github.gjaku1031.pocketop.ui.PocketopColors;
import io.github.gjaku1031.pocketop.ui.TileGrid;
import io.github.gjaku1031.pocketop.ui.TileLayout;

import java.util.List;

/**
 * 폰 = 스트림덱, 손으로 바로 누를 것만 (ADR-0026). 화면: 홈(기능 타일 셋, ADR-0031 결정 8, 둘째 줄 종료) → 앱 화면(그 앱의 타일).
 * 앱 타일을 누르면 그 앱이 모니터에 뜨고, 폰은 그 앱 전용 타일로 바뀐다. 페이지별 타일과 누름 → 할 일은 {@link PhoneScreenTiles}, 이 클래스는 뷰와 할 일 하기. 설정·관리는 설정 페이지와 명령줄이 같은 명령으로 하고(ADR-0035),
 * 사람이 알아야 하는 상태는 머리줄 오른쪽 글({@link PhoneHeadline})로 알리고, 알릴 것이 없으면 머리줄은 비어 있다.
 * 모니터 정보는 설정의 모니터 묶음, 모니터 상태 글('외부 모니터 없음' 등)은 모니터 상태 창.
 * 모든 페이지에서 왼쪽 2/3 만 바뀌고, 오른쪽 1/3 은 위젯 칸({@link PhoneWidgets})으로 고정
 * (ADR-0002. 절반으로 넓혔다가 빈 곳이 많아 1/3 로 되돌림). 칸을 끄면 왼쪽이 화면 전체를 쓴다.
 */
public class PhoneScreen implements TileGrid.Listener {
    final PocketopActivity act;
    private final Session session;
    /** 폰 화면 전체: [왼쪽 2/3 | 오른쪽 1/3] 이나 왼쪽만, 그 위에 모니터 상태 창이 덮인다 */
    public final FrameLayout root;
    final TextView title, status;
    /** 타일·머리줄 아이콘 글꼴 (터미널 글꼴과 무관하게 늘 내장 OpenMono Nerd, {@link PocketopActivity#iconTypeface}) */
    private final Typeface iconFace;
    private final TextView back;
    private final FrameLayout pages;
    private final TileGrid home, desktop;
    /** 게스트 마이크 고르기: 붙은 입력 장치 전부 + 무음 */
    private final TileGrid mic;
    /** 웹캠 고르기: 열 수 있는 카메라 전부 + 끄기, 가로·세로 */
    private final TileGrid camera;
    private final AudioPage audioPage;
    /** 지난 알림 페이지: 알림 타일로 연다 */
    private final NoticePage noticePage;
    /** 지난 알림 페이지의 머리줄 끝 '모두 비우기': 지울 것이 있을 때만 */
    private final TextView noticeClear;
    /** 설정 페이지 와 그 안의 라이선스 목록·글 */
    private final SettingsView settingsView;
    private final LicensePage licensePage;
    private final ReportPage reportPage;
    /** 고르기 창: 설정의 고를 것, 주사율 목록. 바깥을 누르면 닫힌다 */
    private final FrameLayout pickPopup;
    private final LinearLayout pickRows;
    private final TextView pickTitle;
    private int picks;
    /** 고르기 창이 주사율 창일 때 무엇을 보이는지 */
    private final RateWindow rates = new RateWindow();
    /** 모니터 상태 창 (결정 9): 바깥을 누르면 닫힌다. 창 글 */
    private final FrameLayout popup;
    private final TextView popupText, popupTitle;
    private MonitorStatusPopup popupRule = new MonitorStatusPopup();
    /** 케이블 안내: 페이지 맨 위의 줄, 누르면 뜨는 창, 그 창 맨 위의 '꽂은 것은 보이는데' */
    /** cableBar 는 머리줄 안의 주황 케이블 안내 (따로 된 줄이면 타일이 작아진다) */
    private final TextView cableBar, cablePlugged;
    private final FrameLayout cablePopup;
    /** cableNote 는 차례 끝의 작은 글, cableLink 는 모니터 상태 창에서 안내로 가는 단추 */
    private final TextView cableTitle, cableNote, cableLink;
    private final LinearLayout cableSteps;
    /** 문라이트 페이지 */
    final MoonlightPage moonPage;
    /** 오른쪽 칸과 머리줄 끝의 위젯 */
    final PhoneWidgets widgets;
    /** 지금 페이지·페이지별 타일·누름 → 할 일 */
    private final PhoneScreenTiles tiles = new PhoneScreenTiles();
    /** 쓰는 사람이 만든 타일 */
    private final FavouriteDesk favourites;
    /** 홈 타일의 아이콘 이미지 (사용자 12-15) */
    private final TileIconImages tileImages;
    private final Handler h = new Handler(Looper.getMainLooper());
    /** 마지막으로 그린 머리줄 토막: 같으면 다시 쓰지 않는다 */
    private List<PhoneHeadline.Part> shownHeadline;
    /**
     * 폰 화면 상태 모으기: 묶음과 '바뀌었다' 알림. 원천마다 읽기·구독은 그 안({@link AndroidPhoneScreenSources}). 보이는 동안만 구독한다.
     * Activity 는 제가 쥔 값(모니터 상태 글·소리 출력 고름·화면 돌아옴)만 여기에 알린다
     */
    public final PhoneScreenGather gather;
    /** 폰 화면 다시 그리기 하나: 묶음을 받아 머리줄과 모든 페이지를 그린다 */
    private final PhoneScreenPages drawn = new PhoneScreenPages(new PhoneScreenPages.Screen() {
        @Override public void headline(PhoneHeadline.State s) { refreshHeadline(s); }
        @Override public void home(List<TileGrid.Tile> tiles) { home.set(PhoneScreenTiles.imaged(tiles, act.settings.tileIcons())); }
        @Override public void desktop(List<TileGrid.Tile> tiles) { desktop.set(tiles); }
        @Override public void mic(List<TileGrid.Tile> tiles) { mic.set(tiles); }
        @Override public void camera(List<TileGrid.Tile> tiles) { camera.set(tiles); }
        @Override public void audio(List<PhoneScreenState.AudioRow> rows) { audioPage.show(rows); }
        @Override public void notices(List<NoticeBoard.Row> rows) { noticePage.show(rows); }
        @Override public void settings(SettingsPage.Values v) { settingsView.show(v); }
    });
    /**
     * 폰 화면을 세운다 (뷰를 만들 뿐, 듣기는 보일 때 시작한다).
     *
     * @param act      폰 화면의 Activity
     * @param session  지금 세션
     * @param iconFace 아이콘 글리프의 글꼴
     */
    public PhoneScreen(PocketopActivity act, Session session, Typeface iconFace) {
        this.iconFace = iconFace;
        this.act = act;
        this.session = session;
        // root = [왼쪽 2/3: 머리줄 + 페이지] [오른쪽 1/3: 위젯 칸] (사용자 12-09: 절반으로 넓힌 것은 빈 곳이 많아 되돌림, 모든 페이지).
        // 페이지가 바뀌어도 그 칸은 그대로. 그 위에 모니터 상태 창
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
        head.setBaselineAligned(false);
        back = label("‹", 26, TileGrid.TEXT, true);
        back.setPadding(4, 0, 24, 0);
        back.setOnClickListener(v -> back());
        head.addView(back);
        title = label("Pocketop", 20, TileGrid.TEXT, true);
        // 머리줄의 높이는 어느 페이지에서나 제목 한 줄이다: 높아지면 타일이 작아져 홈과 달라진다
        title.setFallbackLineSpacing(false);   // 한글 제목도 영문 제목과 같은 높이
        head.addView(title);
        back.measure(0, 0);
        title.measure(0, 0);
        LinearLayout.LayoutParams backAt = (LinearLayout.LayoutParams) back.getLayoutParams();
        backAt.topMargin = backAt.bottomMargin = TileLayout.tuck(back.getMeasuredHeight(), title.getMeasuredHeight());
        // 케이블 안내: 머리줄 안의 주황 글. 따로 된 줄로 두면 그 높이만큼 격자가 낮아져 타일이 작아졌다.
        // 누름 칸은 48dp 이지만 tuck 으로 겹쳐 머리줄은 제목의 높이 그대로다. 좁으면 상태 글과 똑같이 줄고 끝이 … 로
        cableBar = label("", 14, TileGrid.WARN, true);
        cableBar.setGravity(Gravity.CENTER_VERTICAL);
        cableBar.setPadding(24, 0, 12, 0);
        cableBar.setMinHeight(Math.round(48 * act.getResources().getDisplayMetrics().density));
        android.graphics.drawable.StateListDrawable cableBg = new android.graphics.drawable.StateListDrawable();
        cableBg.addState(new int[]{android.R.attr.state_pressed}, TileGrid.card(TileGrid.PRESSED, Math.round(8 * act.getResources().getDisplayMetrics().density)));
        cableBar.setBackground(cableBg);
        cableBar.setOnClickListener(v -> { showCableHelp(); act.recapture(); });
        cableBar.setFocusable(false);   // 포커스를 가져가면 잡은 마우스가 풀린다
        cableBar.setVisibility(View.GONE);
        cableBar.measure(0, 0);
        LinearLayout.LayoutParams cableAt = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        cableAt.topMargin = cableAt.bottomMargin = TileLayout.tuck(cableBar.getMeasuredHeight(), title.getMeasuredHeight());
        head.addView(cableBar, cableAt);
        status = label("", 13, TileGrid.SUB, false);
        status.setGravity(Gravity.END);
        // 넘치면 타일 글처럼 옆으로 흐른다 (예전엔 뒤가 잘렸다). 흐르기는 TextView 가 선택됐을 때만 돈다
        status.setEllipsize(TextUtils.TruncateAt.MARQUEE);
        status.setMarqueeRepeatLimit(-1);
        status.setHorizontallyScrolling(true);
        status.setSelected(true);
        status.setPadding(24, 0, 0, 0);
        // 케이블 안내와 남는 폭을 나눈다: 둘 다 들어가면 제 폭, 모자라면 둘이 같은 만큼 줄어든다
        head.addView(status, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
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
        widgets = new PhoneWidgets(act, session);
        head.addView(widgets.top);
        main.addView(head);

        pages = new FrameLayout(act);
        main.addView(pages, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        row.addView(widgets.side, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f));

        home = grid(iconFace);
        home.setMover(new TileGrid.Mover() {
            @Override public void onMove(TileGrid.Tile t, int to) { move(HomeSlots.Area.HOME, home, t, to); }
            @Override public void onStay(TileGrid.Tile t) {
                if (t.source instanceof Favourite f) favourites.edit(f);
                else tileMenu(t);
                act.recapture();
            }
        });
        favourites = new FavouriteDesk(this, session, iconFace);
        home.setAdder(cell -> { favourites.add(cell); act.recapture(); });
        home.setPictures(new GuestPictures(h, home::invalidate));
        tileImages = new TileIconImages(TileIconFiles.dir(act), h, home::invalidate);
        home.setImages(tileImages);
        // 지운 즐겨찾기와 없앤 타일(마켓·확장, ADR-0069)의 그림, 옛 백업을 복원해 짝이 없어진 그림 (복원하면 앱이 다시 뜬다)
        android.content.Context app = act.getApplicationContext();
        TileIconFiles.tidy(app, id -> HomeSlots.gone(id) || Favourite.mine(id) && !Favourites.of(new PocketopSettings(app).favourites()).has(id));
        desktop = grid(iconFace);
        desktop.setMover((t, to) -> move(HomeSlots.Area.DESKTOP, desktop, t, to));
        mic = grid(iconFace);
        camera = grid(iconFace);
        widgets.beforeOff(() -> { fill(HomeSlots.Area.HOME_WIDE, home); fill(HomeSlots.Area.DESKTOP_WIDE, desktop); });
        audioPage = new AudioPage(act, drawn::renewAudio);
        pages.addView(audioPage.view, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        noticePage = new NoticePage(act);
        pages.addView(noticePage.view, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        SettingsView.Listener pressed = new SettingsView.Listener() {
            @Override public void press(SettingsPage.Row r) { pressSetting(r); }
            @Override public void step(SettingsPage.Row r, int dir) {
                command(SettingsPage.SET, () -> SettingsPage.step(r.id(), dir, AndroidPhoneScreenSources.settingsPage(act)));
            }
        };
        settingsView = new SettingsView(act, iconFace, pressed);
        pages.addView(settingsView.view, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        licensePage = new LicensePage(act, emptyScroll(), emptyScroll(), () -> show(Page.LICENSE));
        reportPage = new ReportPage(act);
        pages.addView(reportPage.view, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        moonPage = new MoonlightPage(act, session, c -> command(c.command(), c::args, null, StreamMenu.quiet(c.command()), null));
        pages.addView(moonPage.view, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // 고르기 창: 설정의 고를 것, 주사율 목록. 줄은 띄울 때마다 채운다. 모니터 상태 창보다 먼저 달아 상태 창이 위에 뜨게
        LinearLayout pickCard = overlayCard("");
        pickTitle = (TextView) pickCard.getChildAt(0);
        pickRows = SettingsView.column(act);
        ScrollView pickScroll = new ScrollView(act);
        pickScroll.setFocusable(false);
        pickScroll.addView(pickRows);
        pickCard.addView(pickScroll, new LinearLayout.LayoutParams(Math.round(260 * act.getResources().getDisplayMetrics().density), LinearLayout.LayoutParams.WRAP_CONTENT));
        pickPopup = overlay(pickCard, this::closePick);
        // 케이블 안내 창: 글이 길어 화면만큼 넓히고, 넘치면 굴린다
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
        // 모니터 상태 창 (결정 9): 폰 화면 전체를 흐리게 덮고 가운데 카드. 바깥(흐린 곳)을 누르면 닫힌다 (안내 글 없이)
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
        // 메인 스레드면 바로 (예전처럼 계기 그 자리에서 그린다), 아니면 메인 Handler 로
        gather = new PhoneScreenGather(AndroidPhoneScreenSources.of(act, session, h, tiles::page), tiles::page,
                r -> { if (Looper.myLooper() == Looper.getMainLooper()) r.run(); else h.post(r); });
        show(Page.HOME);
    }

    /** 오른쪽 칸을 처음 끈다: 지금 보이는 차례대로 채운 자리를 저장한다. 그 뒤로는 켰을 때의 자리와 따로다 */
    private void fill(HomeSlots.Area area, TileGrid g) {
        if (act.settings.tiles(area).isEmpty()) act.settings.setTiles(area, PhoneScreenTiles.filled(area, g.tiles));
    }

    /** 끌어 놓은 타일의 새 자리를 저장한다 */
    private void move(HomeSlots.Area page, TileGrid g, TileGrid.Tile t, int to) {
        HomeSlots.Area area = page.when(act.settings.sideColumn());
        act.settings.setTiles(area, PhoneScreenTiles.moved(area, act.settings.tiles(area), g.tiles, t.id, to));
        io.github.gjaku1031.pocketop.settings.SettingEffects.of(act).changed(area.key);   // 바뀜으로 다시 그린다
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

    /**
     * 폰 화면의 한 줄 글 (넘치면 끝을 … 로). 문라이트 페이지도 쓴다
     *
     * @param c     그릴 화면의 Context
     * @param s     글
     * @param sp    글자 크기 (sp)
     * @param color 글자색 0xAARRGGBB
     * @param bold  굵게
     * @return 글 뷰
     */
    public static TextView label(android.content.Context c, String s, float sp, int color, boolean bold) {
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
    /** 시작 페이지 ({@link PhoneScreenTiles#startPage}: 모니터에 떠 있는 앱의 페이지) 로 간다 */
    public void showStartPage() {
        Page p = PhoneScreenTiles.startPage(session.monitorApp());
        android.util.Log.i(PocketopActivity.TAG, "폰 시작 페이지 " + p + " (모니터 앱 " + session.monitorApp() + ")");
        show(p);
    }

    /**
     * 그 페이지로 간다
     *
     * @param p 갈 페이지
     */
    public void show(Page p) {
        tiles.go(p);
        home.setVisibility(p == Page.HOME ? View.VISIBLE : View.GONE);
        desktop.setVisibility(p == Page.DESKTOP ? View.VISIBLE : View.GONE);
        mic.setVisibility(p == Page.MIC ? View.VISIBLE : View.GONE);
        camera.setVisibility(p == Page.CAMERA ? View.VISIBLE : View.GONE);
        audioPage.view.setVisibility(p == Page.AUDIO ? View.VISIBLE : View.GONE);
        if (p == Page.AUDIO) drawn.renewAudio();   // 새로 열면 음량 글도 지금 값으로
        awake.audio(p == Page.AUDIO);   // 열린 동안 폰·KDE 에서 바꾼 음량을 바로 그린다
        noticePage.view.setVisibility(p == Page.NOTICES ? View.VISIBLE : View.GONE);
        moonPage.view.setVisibility(p == Page.MOONLIGHT ? View.VISIBLE : View.GONE);
        if (p == Page.MOONLIGHT) moonPage.shown();
        settingsView.view.setVisibility(p == Page.SETTINGS ? View.VISIBLE : View.GONE);
        if (p != Page.SETTINGS) settingsView.closeInfo();
        if (p != Page.SETTINGS) hidePick();   // 즐겨찾기의 창도 다른 페이지로 가면 닫힌다
        if (!CableHelp.on(p)) cablePopup.setVisibility(View.GONE);
        licensePage.list.setVisibility(p == Page.LICENSES ? View.VISIBLE : View.GONE);
        if (p == Page.LICENSES) licensePage.drawList();
        licensePage.doc.setVisibility(p == Page.LICENSE ? View.VISIBLE : View.GONE);
        reportPage.view.setVisibility(p == Page.REPORT ? View.VISIBLE : View.GONE);
        if (p == Page.REPORT) reportPage.shown();
        back.setVisibility(p == Page.HOME ? View.GONE : View.VISIBLE);
        title.setText(PhoneScreenTiles.title(p));
        if (p == Page.LICENSE) {
            String name = licensePage.drawDoc();
            if (name != null) title.setText(name);
        }
        redraw();
        act.recapture();
    }

    void back() {
        Page to = tiles.back();
        if (to != null) show(to);
    }

    /**
     * 뒤로 키: 모니터 상태 창·케이블 안내 창·고르기 창이 떠 있으면 창부터 닫는다
     *
     * @return 창을 닫았거나 앞 페이지로 갔으면 참, 갈 곳이 없으면 거짓
     */
    public boolean onBackKey() {
        if (popup.getVisibility() == View.VISIBLE) { closePopup(); return true; }
        if (cablePopup.getVisibility() == View.VISIBLE) { closeCableHelp(); return true; }
        if (pickPopup.getVisibility() == View.VISIBLE) { closePick(); return true; }
        if (settingsView.closeInfo()) return true;   // ⓘ 말풍선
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

    // ================= 케이블 안내 =================
    /** 확인할 차례를 보이는 창을 띄운다. 모니터가 잡히면 {@link #drawCableHelp} 가 닫는다. 답은 디버그 {@code debug monitor help} 의 것 */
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
        if (bar != null) { cableBar.setText(bar); cableBar.setContentDescription(CableHelp.spoken(m)); }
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

    // ================= 머리줄 상태 글 =================
    /**
     * 머리줄을 그린다: 머리줄 module 의 한 목록 그대로 ({@link PhoneHeadline#parts}). 잠깐 알림 → 카메라·마이크 아이콘 → 알릴 것,
     * 없으면 빈 줄. 글은 회색·주황, 카메라·마이크는 아이콘 (사용자 12-06): 켜짐 초록, 골라서 끔(빗금) 흰색, 막힘 노랑.
     * 글리프는 아이콘 글꼴(내장 Nerd)에 있다. 넘치면 옆으로 흐른다. 우분투가 없거나 설치가 멈췄다고 말할 때만
     * 눌린다 ({@link PhoneScreenTiles#pressHeadline})
     */
    private void refreshHeadline(PhoneHeadline.State s) {
        List<PhoneHeadline.Part> parts = session.headline().parts(s);
        PhoneScreenTiles.Action press = PhoneScreenTiles.pressHeadline(s, parts.size() == 1);
        status.setOnClickListener(press == PhoneScreenTiles.Action.NONE ? null : v -> act(press));
        status.setClickable(press != PhoneScreenTiles.Action.NONE);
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
     * ({@link TileGrid#describe}), 소리 페이지는 줄. 실기에서 페이지마다 떠 바꾸기 전후를 견준다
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
            case LICENSES: body = licensePage.describeList(); break;
            case LICENSE: body = licensePage.describeDoc(); break;
            case REPORT: body = reportPage.describe(); break;
            default: body = "";
        }
        return title.getText() + " — " + body;
    }

    /** 디버그 답: 머리줄 전체 글과 관문이 읽는 카메라·마이크 부분 (같은 목록) */
    @NotShown("디버그 인텐트의 답")
    String headlineText() {
        PhoneHeadline.State s = gather.headline();
        String t = session.headline().text(s);
        return (t == null ? "(빈 줄)" : t) + ", 머리줄 [" + session.headline().media(s) + "]";
    }

    // ================= 디버그 명령 =================
    /** 폰 화면이 디버그 등록표에 붙이는 낱말: 떨어져 있으면 등록표가 '폰 화면 없음' 으로 답한다 */
    private static final String[] DEBUG_WORDS = {"usage", "headline", "toast", "page", "monitor", "notice", "widget"};
    /** 디버그 진행 글의 열쇠 ({@code debug toast progress …}·{@code debug toast end}) */
    private static final String DEBUG_PROGRESS = "debug";

    /**
     * 폰 사용량·위젯·머리줄 경우·머리줄 잠깐 알림·페이지(스크린샷)·모니터 상태 창과
     * 주사율 목록 창 디버그 명령을 붙인다. gui monitor 의 모니터 화면 한 줄도 여기: 답에 폰 화면 창을 함께 쓰는 낱말이다
     *
     * @param d 붙일 곳
     */
    @NotShown("디버그 인텐트의 답")
    public void attachDebug(DebugCommands d) {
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
        d.attach("page", DebugWords.page(PhoneScreenTiles.Page.class, p -> { show(p); return pageText(); }));   // 그린 타일·줄 (실기 비교)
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

    /**
     * 붙인 낱말을 뗀다 (Activity 가 떠날 때)
     *
     * @param d 붙였던 곳
     */
    public void detachDebug(DebugCommands d) {
        for (String w : DEBUG_WORDS) d.detach(w);
    }

    /** 디버그 {@code debug headline claude|keyboard|wifi|camera|mic|media|blocked|pacer|ubuntu|cut|refresh|all|off}: 머리줄·타일을 그 경우로. 답 */
    @NotShown("디버그 인텐트의 답")
    String fakeHeadline(String what) {
        boolean off = what.equals("off");
        PhoneHeadline.State f = off ? null : PhoneHeadline.State.fake(what);
        if (!off && f == null) return "쓰는 법: headline claude|keyboard|wifi|camera|mic|media|blocked|pacer|ubuntu|cut|refresh|all|off";
        gather.fakeHeadline(f);   // 바뀜으로 다시 그린다
        return "머리줄: " + (off ? "진짜 값" : what) + " — " + headlineText();
    }

    // ================= 다시 그리기 =================
    /**
     * 폰 화면을 다시 그린다: 묶음을 새로 모아({@link PhoneScreenGather#state}) 머리줄과 모든 페이지를 ({@link PhoneScreenPages#draw}),
     * 모니터 상태 글이 바뀌었으면 모니터 상태 창도. 부르는 곳은 둘: 모으기의 '바뀌었다' 알림, 이 폰 화면이 페이지를 바꿀 때
     */
    private void redraw() {
        if (awake.dark()) return;   // 덮개 밑이다: 켜질 때 한 번 그린다 (dark)
        PhoneScreenState s = gather.state();
        if (tiles.page() == Page.MOONLIGHT) moonPage.refresh();
        for (TileGrid g : new TileGrid[]{home, desktop, mic, camera}) g.setWide(!s.side);
        drawn.draw(s);
        noticeClear.setVisibility(tiles.page() == Page.NOTICES && !s.notices.past().isEmpty() ? View.VISIBLE : View.GONE);
        drawCableHelp(s.monitor);
        RateWindow.View v = rates.changed(s.monitor);
        if (v != null) buildRates(v);
        apply(popupRule.changed(s.monitor.problem()));   // 규칙이 같은 글은 거른다 (디버그로 띄운 창은 문제가 없으면 다음 그리기에 닫힌다, 예전처럼)
    }

    /** 타일 누름: 할 일은 {@link PhoneScreenTiles#press} 가 정하고, 여기서는 한다 */
    @Override public void onTile(TileGrid.Tile t) { act(tiles.press(t)); }

    private void act(PhoneScreenTiles.Action a) {
        switch (a.kind()) {
            case FAVOURITE: favourites.press(a.key()); break;
            case PHONE_TERMINAL: act.phoneTerminal.open(); break;
            case OPEN_APP: act.openApp(a.app()); show(a.page()); break;
            case PAGE: show(a.page()); break;
            case NOTICES: openNotices(); break;
            case UBUNTU_SETTINGS: settingsView.open(SettingsPage.Group.UBUNTU); show(Page.SETTINGS); break;
            case UBUNTU_CONTINUE: continueUbuntu(); break;
            case QUIT_DESKTOP: act.quitDesktop(); break;
            case QUIT_POCKETOP:
                if (QuitLater.of(act).run(act)) break;   // '나중에' 로 미룬 우분투 일부터
                act.quitPocketop(true);
                return;   // 확인 없이 바로. 화면이 곧 닫힌다: 다시 그리지 않는다
            case PHONE_OUTPUT: togglePhoneOutput(); break;
            case MOUSE: act.capture.toggleMouse(InputCapture.Cause.TILE); break;
            case KEYBOARD: act.capture.toggleKeyboard(InputCapture.Cause.TILE); break;
            case PICK:
                act.settings.setString(a.key(), a.value());
                android.util.Log.i(a.key().equals(PocketopSettings.MIC_DEVICE) ? "PocketopMic" : "PocketopCamera", "고름: " + a.key() + " = " + io.github.gjaku1031.pocketop.log.Masked.of(a.value()));
                io.github.gjaku1031.pocketop.settings.SettingEffects.of(act).changed(a.key());   // 설정 반영 표: 쓰는 중이면 바로 바꾸고 타일을 다시
                break;
            default: break;
        }
        // 다시 그리기는 바뀜이 한다 (설정 반영 표·잡기·모니터 앱·무선 디버깅 관찰자, 페이지는 show): 예전엔 여기서 한 번 더 그렸다
        act.recapture();
    }

    /** 멈춘 설치를 잇는다. 먼저 풀 것(무선 디버깅 페어링)이 있으면 그것을 하는 설치 가이드로, 아니면 진행이 보이는 설정 › 우분투를 열고 그 화면의 '이어서 설치' 와 같은 명령을 부른다 */
    private void continueUbuntu() {
        if (io.github.gjaku1031.pocketop.guest.UbuntuSetup.get(act).before() != null) { act.showGuide(); return; }
        act(PhoneScreenTiles.Action.of(PhoneScreenTiles.Action.Kind.UBUNTU_SETTINGS));
        command(SettingsUbuntu.DESKTOP, java.util.Map::of);
    }

    private static android.graphics.drawable.Drawable round(int color) { return TileGrid.card(color, 18); }

    // ================= 알림 =================
    /** 알림 타일·시스템 알림 누름: 기다리는 요청이 있으면 폰 모달이 차례로, 없으면 지난 알림 목록 (결정 41) */
    public void openNotices() {
        if (act.modal.open()) return;
        show(Page.NOTICES);
        io.github.gjaku1031.pocketop.notice.AndroidNotices.of(act).notices.markRead();
    }


    // ================= 설정 (ADR-0035) =================
    private ScrollView emptyScroll() {
        ScrollView s = new ScrollView(act);
        s.setFocusable(false);
        s.setPadding(28, 8, 28, 20);
        pages.addView(s, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        return s;
    }

    /** 바탕을 고른 배경색으로 칠한다. 타일 페이지는 바탕을 칠하지 않아 이것이 비친다 */
    public void paint() {
        root.getChildAt(0).setBackground(new ColorDrawable(act.colors().get(PocketopColors.Shade.BACKGROUND)));
    }

    /** 언어가 바뀌었다: 한 번 적고 두는 글을 고친다. 나머지는 바로 뒤의 다시 그리기가 고친다 */
    public void relabel() {
        title.setText(PhoneScreenTiles.title(tiles.page()));
        popupTitle.setText(MonitorSummary.title());
        noticeClear.setText(Texts.get(R.string.notice_clear));
        widgets.relabel();
        drawn.renewAudio();
        if (tiles.page() == Page.LICENSE || tiles.page() == Page.LICENSES || tiles.page() == Page.REPORT) show(tiles.page());
    }

    private void pressSetting(SettingsPage.Row r) {
        SettingsPage.Press p = SettingsPage.press(r);
        switch (p.what()) {
            case COMMAND:
                if (SettingsPage.asksFirst(p, act.desktopOpen())) askWirelessOff(p);
                else if (p.then() == null) command(p.command(), p::args);
                else command(p.command(), p::args, null, SettingsPage.quiet(p.command()), () -> command(p.then(), java.util.Map::of));
                break;
            case WIRELESS_SETTINGS: openWirelessSettings(); break;
            case OPTIONS: showPick(r); break;
            case LICENSES: show(Page.LICENSES); break;
            case REPORT: show(Page.REPORT); break;
            case SIDE: widgets.showSide(!r.on()); break;
            case GUIDE: act.showGuide(); break;
            case RATES: showRates(); break;
            case ONLY: new DesktopOnlyApps(act, this, (name, args, then) -> command(name, () -> args, null, then != null, then)).open(); break;
            case CABLE_HELP: showCableHelp(); break;
            case REFRESH: nowOrLater(r, SettingsUbuntu.REFRESH, null); break;
            case BACKUP: if (free()) act.pickBackup(false); break;
            case RESTORE:
                if (QuitLater.of(act).command() != null) nowOrLater(r, null, null); else if (free()) act.pickBackup(true);
                break;
            case SKIP: io.github.gjaku1031.pocketop.notice.AndroidNotices.of(act).skip.set(!r.on()); break;
            default: break;
        }
        act.recapture();
    }

    /** 데스크탑이 열린 채 무선 디버깅을 끄려 한다: 끄기·취소를 묻는다 ({@link SettingsPage#asksFirst}) */
    private void askWirelessOff(SettingsPage.Press p) {
        java.util.Map<String, Runnable> what = new java.util.LinkedHashMap<>();
        what.put(Texts.get(R.string.settings_wireless_off_yes), () -> command(p.command(), p::args));
        what.put(Texts.get(R.string.page_cancel), () -> { });
        ask(Texts.get(R.string.settings_wireless_off_ask), Texts.get(R.string.settings_wireless_off_warn), what);
    }

    /** 설정 화면의 누름을 명령 코어로. 값이 바뀐 것은 줄에 보이니 답은 알릴 것이 있을 때만 머리줄에 */
    private void command(String name, java.util.function.Supplier<java.util.Map<String, String>> args) { command(name, args, null); }

    private void command(String name, java.util.function.Supplier<java.util.Map<String, String>> args, android.net.Uri picked) { command(name, args, picked, SettingsPage.quiet(name), null); }

    /** 개발자 옵션의 무선 디버깅 줄 (설정의 '무선 디버깅' 줄이 페어링 중이거나 폰의 스위치가 꺼졌을 때). 값을 바꾸지 않는 화면 열기라 명령을 지나지 않는다 */
    private void openWirelessSettings() {
        try {
            act.startActivity(io.github.gjaku1031.pocketop.pacesetter.MonitorPacesetter.wirelessDebuggingIntent());
        } catch (android.content.ActivityNotFoundException e) {
            android.util.Log.w(PocketopActivity.TAG, "개발자 옵션을 열지 못함", e);
        }
    }

    /**
     * @param picked 시스템 파일 창에서 고른 파일, 없으면 null
     * @param quiet  잘 된 답은 알리지 않는다 (바뀐 것이 화면에 보인다)
     * @param then   잘 됐을 때 이어 할 일 (화면 스레드에서), 없으면 null
     */
    private void command(String name, java.util.function.Supplier<java.util.Map<String, String>> args, android.net.Uri picked, boolean quiet, Runnable then) {
        android.content.Context app = act.getApplicationContext();
        PocketopCommands commands = PocketopCommands.get(act);
        commands.screen.run(name, args, picked == null ? null : picked.toString(), reply -> {
            if (reply.error && picked != null && name.equals("backup_export")) io.github.gjaku1031.pocketop.backup.Backup.deleteIfEmpty(app, picked);
            // 몇 분 걸리는 일은 그새 화면이 새로 만들어졌을 수 있다: 지금 화면에 알린다. 로그 꼬리 같은 뒷줄은 머리줄에 맞지 않아 첫 줄만
            if (reply.error && name.equals(SettingsUbuntu.RESTORE)) act.runOnUiThread(act::openGuide);   // 설치 가이드에서 고른 복원을 그만뒀다: 우분투 단계로 돌아간다
            if (reply.error) commands.tell(PhoneHeadline.Toast.WARN, reply.text.split("\n")[0]);
            else if (!quiet) commands.tell(PhoneHeadline.Toast.INFO, reply.text);
            if (!reply.error && then != null) act.runOnUiThread(then);
        });
        act.recapture();
    }

    /** 우분투를 만지는 일이 없나. 있으면 알린다: 파일을 다 고른 뒤에 안 된다고 하지 않게 */
    private boolean free() {
        String busy = io.github.gjaku1031.pocketop.guest.GuestWork.PROCESS.now();
        if (busy != null) act.toast(PhoneHeadline.Toast.WARN, Texts.get(R.string.ubuntu_work_busy, busy));
        return busy == null;
    }

    /** 설치 가이드의 '백업에서 가져오기' */
    public void restoreFromGuide() { if (free()) act.pickBackup(true); }

    /**
     * 시스템 파일 창에서 백업을 골랐다
     *
     * @param restore 복원이면 참, 백업 저장이면 거짓
     * @param file    고른 파일
     */
    public void picked(boolean restore, android.net.Uri file) {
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

    /**
     * 홈에 그린 타일
     *
     * @return 타일들 (빈칸 포함)
     */
    public List<TileGrid.Tile> homeTiles() { return home.tiles; }

    // ================= 명령이 부르는 길 (ADR-0070 결정 2) =================
    /**
     * 명령이 다루는 타일들.
     *
     * @return 명령 {@code tile list} 가 보이는 타일: 홈과 데스크톱 페이지에 그린 것. 글은 그린 것이 아니라 부른 스레드의 언어로 다시 짓는다
     */
    public List<TileGrid.Tile> commandTiles() { return PhoneScreenTiles.reworded(drawn(), PhoneScreenTiles.tiles(gather.state())); }

    private List<TileGrid.Tile> drawn() {
        List<TileGrid.Tile> out = new java.util.ArrayList<>(home.tiles);
        out.addAll(desktop.tiles);
        return out;
    }

    /**
     * 명령 {@code tile press}: 폰 화면에서 그 타일을 누른 것과 같은 길 ({@link #onTile}).
     * @param id 홈이나 데스크톱 페이지의 타일 id
     * @return 그런 타일이 없으면 false
     */
    public boolean pressTile(String id) {
        for (TileGrid.Tile t : drawn()) {
            if (!t.id.equals(id)) continue;
            onTile(t);
            return true;
        }
        return false;
    }

    /**
     * 오른쪽 칸을 열거나 닫는다.
     *
     * @param on 오른쪽 칸을 연다/닫는다: 설정 › 모양의 스위치와 같은 길 (명령 {@code side})
     */
    public void showSide(boolean on) { widgets.showSide(on); }

    /**
     * 명령 {@code favourite add}: 즐겨찾기 타일을 홈 끝에 만든다 ({@link FavouriteDesk#addFromCommand}).
     * @param kind  종류
     * @param name  이름 (빈 글이면 할 일에서 짓는다)
     * @param value 할 일
     * @return 만들 수 없는 이유. 만들었으면 null
     */
    public String addFavourite(io.github.gjaku1031.pocketop.favourite.Favourite.Kind kind, String name, String value) { return favourites.addFromCommand(kind, name, value); }

    /**
     * 명령 {@code favourite remove}: 즐겨찾기 타일을 지운다.
     *
     * @param id 즐겨찾기 타일 id
     * @return 지웠으면 참, 없는 타일이면 거짓
     */
    public boolean removeFavourite(String id) { return favourites.removeById(id); }

    // ================= 아이콘 이미지 (사용자 12-15) =================
    /** 즐겨찾기가 아닌 홈 타일을 꾹 눌러 제자리에 놓았다: 고칠 수 있는 것은 아이콘 이미지뿐이다 */
    private void tileMenu(TileGrid.Tile t) {
        java.util.Map<String, Runnable> what = new java.util.LinkedHashMap<>();
        iconChoices(t.id, what);
        if (t.id.equals(PhoneScreenTiles.PHONE_OUTPUT)) what.put(Texts.get(R.string.favourite_remove), favourites::removePhoneOutput);   // 사람이 넣은 타일이라 뺄 수도 있다
        ask(t.label, null, what);
    }

    // ================= 둘째 화면 =================
    /**
     * 폰 화면을 데스크톱의 둘째 화면으로 쓰거나 그만 쓴다 (홈 타일, Ctrl+Alt+Shift+D). 처음 켤 때는 데스크톱을 다시 열어야 해서
     * 열린 프로그램이 닫힌다고 먼저 묻는다
     */
    public void togglePhoneOutput() {
        if (act.phoneOutput.shown()) { act.phoneOutput.off(); return; }
        int why = act.phoneOutput.refusal();
        if (why != 0) { act.toast(PhoneHeadline.Toast.WARN, Texts.get(why)); return; }
        if (!act.phoneOutput.needsRestart()) { act.phoneOutput.on(false); return; }
        act.phoneTerminal.close();   // 묻는 창은 폰 화면에 뜬다
        java.util.Map<String, Runnable> what = new java.util.LinkedHashMap<>();
        what.put(Texts.get(R.string.second_screen_reopen), () -> act.phoneOutput.on(true));
        what.put(Texts.get(R.string.page_cancel), () -> { });
        ask(Texts.get(R.string.home_phone_output), Texts.get(R.string.second_screen_reopen_why), what);
    }

    /** 고르기 창에 아이콘 이미지의 줄을 더한다: 사진 고르기와, 이미 골랐으면 기본 아이콘으로 */
    void iconChoices(String id, java.util.Map<String, Runnable> what) {
        what.put(Texts.get(R.string.tile_icon_image), () -> act.pickTileIcon(id));
        if (act.settings.tileIcons().file(id) != null) what.put(Texts.get(R.string.tile_icon_default), () -> dropTileIcon(id));
    }

    /**
     * 그 타일을 기본 아이콘으로. 그림이 없으면 아무 일 없다
     *
     * @param id 타일 id
     */
    public void dropTileIcon(String id) { TileIconFiles.drop(act, id, name -> { if (name != null) tileIconChanged(name); }); }

    /**
     * 갤러리에서 그 타일의 아이콘 이미지를 골랐다. 그새 홈에서 사라진 타일이면 버린다
     *
     * @param id    타일 id
     * @param photo 고른 사진
     */
    public void pickedTileIcon(String id, android.net.Uri photo) {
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
                if (o.value().equals(SettingsPage.CUSTOM_COLOR)) customColor(r.id());
                else command(SettingsPage.SET, () -> SettingsPage.set(r.id(), o.value()));
            });
            pickRows.addView(t, SettingsView.gap(act));
        }
        pickPopup.setVisibility(View.VISIBLE);
    }

    /**
     * 배경색의 '직접 고르기': 색을 고르는 창을 띄우고, 적용하면 다른 고르기와 같은 설정 명령으로 저장한다
     *
     * @param id 배경색 줄의 설정 키
     */
    private void customColor(String id) {
        ColorPicker.show(act, new PocketopSettings(act).getString(id), Palette.CRUST,
                hex -> command(SettingsPage.SET, () -> SettingsPage.set(id, hex)));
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

    /**
     * 디버그 {@code debug notice ask <종류>}: 그 종류의 요청 하나를 줄에 세운다. 폰 모달과 모니터 모달이 같은 요청을 띄우고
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

    /** 디버그 {@code debug monitor notice [글]}: 그 글로 모니터 상태 창을 띄운다 (같은 글이어도). 답 */
    @NotShown("디버그 인텐트의 답")
    String showMonitorNotice(String text) {
        popupRule.force(text);
        apply(MonitorStatusPopup.Act.SHOW);
        return "모니터 상태 창: " + text;
    }

    /**
     * 주사율 목록 창을 띄운다 (주사율 줄 누름·디버그 {@code debug monitor rates}): 모니터가 알리는 주사율, 도는 것에 '· 지금'.
     * 누르면 다음에 꽂을 때 걸 값으로 고른다. 고를 수 없는 폰에서는 까닭과 함께 보기만 한다. 떠 있는 동안 모니터를 따라간다.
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
        String why = io.github.gjaku1031.pocketop.capability.Capabilities.of(act).unsupported(PocketopSettings.needs(PocketopSettings.MONITOR_HZ));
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
    /** 위젯과 음량 듣기를 언제 돌리는지: 보이고 어둡지 않은 동안만 */
    private final PhoneAwake awake = new PhoneAwake(new PhoneAwake.Port() {
        @Override public void wake() { widgets.start(); }
        @Override public void rest() { widgets.stop(); }
        @Override public void volume(boolean on) { audioPage.watch(on); }
    });

    /**
     * 모습이 바뀌어 새로 세운 폰 화면이 앞의 폰 화면에서 보이던 것을 잇는다. 앞의 것은 멈추고 다시 쓰지 않는다
     *
     * @param old 앞의 폰 화면
     */
    public void succeed(PhoneScreen old) {
        boolean shown = old.awake.started();
        if (shown) old.stop();
        dark(old.awake.dark());
        licensePage.succeed(old.licensePage);
        settingsView.open(old.settingsView.group());
        gather.monitorProblem(old.gather.monitorProblem());
        // 같은 문제를 새로 생긴 것처럼 다시 띄우지 않는다. 떠 있던 창은 그대로 떠 있다
        popupRule = old.popupRule;
        if (popupRule.shown() != null) apply(MonitorStatusPopup.Act.SHOW);
        show(old.tiles.page());
        if (old.cablePopup.getVisibility() == View.VISIBLE) showCableHelp();   // show 가 닫은 뒤에
        if (shown) start();
    }

    /** Activity 가 보이기 시작할 때: 위젯을 돌리기 시작, 폰 화면 상태 구독 (멈춘 동안 바뀐 것을 바로 그린다) */
    public void start() {
        awake.started(true);
        gather.start(this::redraw);
        if (tiles.page() == Page.MOONLIGHT) moonPage.shown();
    }

    /** Activity 가 안 보일 때: 듣기와 위젯을 멈춘다 (뒤에서 다시 그리지 않게, 옛 Activity 가 붙잡히지 않게, 셸 권한을 닫게) */
    public void stop() {
        awake.started(false);
        gather.stop();
    }

    /**
     * 폰 화면 끄기의 덮개가 얹혔거나 걷혔다 ({@link DarkCover}). 덮개는 창 위에 얹힐 뿐이라 밑의 화면은 스스로 쉬지 않는다:
     * 위젯(사용량 재기)과 다시 그리기를 쉬고, 흐르는 글이 프레임을 청하지 않게 뷰를 숨긴다. 켜지면 지금 값으로 한 번 그린다.
     * 폰 화면 상태의 구독은 그대로 둔다: 바뀜을 들을 뿐이고, 명령은 그와 상관없이 그때그때 읽는다
     *
     * @param on 덮개가 얹혔다
     */
    public void dark(boolean on) {
        if (on == awake.dark()) return;
        root.setVisibility(on ? View.INVISIBLE : View.VISIBLE);
        status.setSelected(!on);   // 머리줄 글의 흐르기
        awake.dark(on);
        if (awake.awake()) redraw();
    }
}
