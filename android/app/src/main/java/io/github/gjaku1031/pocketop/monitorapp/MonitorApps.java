package io.github.gjaku1031.pocketop.monitorapp;

import android.util.Log;

import io.github.gjaku1031.pocketop.input.KeyRoute;

/**
 * 모니터 앱 module: 지금 모니터 앱과 그 앞이 무엇인지를 쥔다. 바깥은 '이 앱으로 바꿔라'({@link #open})와
 * '앞이 무엇인가'({@link #front})만 안다. 앱마다 다른 켜고 끄기·키·마우스는 앱마다의 {@link Adapter}({@link DesktopApp}, {@link MoonlightApp})가,
 * 데스크탑을 보일 수 없는 동안의 모니터 안내({@link MonitorNotice})는 이 module 의 상태(Pocketop 이 내린 까닭 + 데스크탑 adapter 가 읽은 상태)다.
 * <p>
 * 세션에 하나 (Activity 보다 오래 산다). 문라이트 adapter 는 세션의 스트림을 쓰므로 늘 있고, 데스크탑 adapter 와 화면 쪽
 * ({@link Screen})은 Activity 가 붙을 때 받는다 ({@link #attach}). 안드로이드 없이 돈다 (JVM 시험). 메인 스레드 전용.
 */
public final class MonitorApps {
    private static final String TAG = "Pocketop";   // 폰 화면(PocketopActivity)과 같은 태그

    /** 모니터의 앞 */
    public enum Front {
        /** 데스크탑이 보인다 */
        DESKTOP,
        /** 문라이트 (영상이 오기 전의 상태 글 포함) */
        MOONLIGHT,
        /** 모니터 앱은 데스크탑인데 보일 수 없다: 모니터 안내 ({@link #notice}) */
        NOTICE
    }

    /** 모니터 앱 하나의 켜고 끄기와 입력 */
    interface Adapter {
        /** 이 앱으로 왔다. 이미 이 앱인데 또 골라도 부른다 (문라이트: 끊긴 뒤 타일을 다시 누르면 다시 붙는다) */
        void enter();
        /** 다른 앱으로 떠난다: 이 앱에 보낸 것을 거둔다 */
        void leave();
        /**
         * 이 앱 몫의 키 갈래({@link KeyRoute.Kind#GUI}·{@code STREAM}·{@code STREAM_HANGUL})를 받는다.
         *
         * @param kind 키 갈래 판단({@link KeyRoute})의 답
         * @param k    키 하나
         * @return 먹었으면 true. 제 갈래가 아니면 false
         */
        public boolean key(KeyRoute.Kind kind, Key k);
        /** 켜져 있어 전환({@link #switchNext})이 갈 수 있다. 데스크탑에는 묻지 않는다: 늘 갈 수 있다 */
        boolean switchable();
        /** 진짜 뗌이 오지 않을 때 이 앱에 눌러 둔 것을 뗀다 ({@link MonitorApps#releaseInput}). 앞이 아니어도 부른다 */
        public void releaseInput();
        /**
         * 단축키 하나를 치고 뗀다 (즐겨찾기 타일).
         *
         * @param s      칠 단축키
         * @param layout 데스크탑이 키의 자리를 푸는 배열
         * @return 보냈으면 true. 지금 받을 곳이 없으면 false (기본: 늘 false)
         */
        public default boolean strike(io.github.gjaku1031.pocketop.favourite.Shortcut s, io.github.gjaku1031.pocketop.input.KeyboardLayout layout) { return false; }
        /**
         * 앞일 때 마우스가 갈 컴포지터.
         *
         * @return 데스크탑의 컴포지터 연결. 데스크탑이 아니면 null (기본)
         */
        public default io.github.gjaku1031.pocketop.gui.GuiClient gui() { return null; }
        /**
         * 앞일 때 마우스가 갈 스트림 PC.
         *
         * @return 문라이트의 입력. 문라이트가 아니면 null (기본)
         */
        public default io.github.gjaku1031.pocketop.moonlight.StreamInput stream() { return null; }
    }

    /**
     * 키 하나 (안드로이드 KeyEvent 에서 Activity 가 옮겨 담는다)
     *
     * @param code      안드로이드 키 코드 ({@code KeyEvent.KEYCODE_*})
     * @param scan      스캔코드 (= Linux evdev). 화면 키보드 등 없으면 0
     * @param device    입력 장치 번호 ({@code InputDevice} id)
     * @param down      누름
     * @param up        뗌 (둘 다 아니면 글자 묶음 ACTION_MULTIPLE)
     * @param repeat    누른 채 되풀이된 횟수 (첫 누름은 0)
     * @param modifiers 스트림 PC 에 함께 보내는 수식키 비트 ({@code StreamInput.MOD_*})
     * @param eventTime 안드로이드가 키를 받은 시각 (uptime ms)
     * @param rxNanos   Pocketop 이 받은 시각 ({@code System.nanoTime}, 키 지연 재기)
     * @param hangul    한글 조합기에 넘길 꼴
     */
    public record Key(int code, int scan, int device, boolean down, boolean up, int repeat, int modifiers, long eventTime, long rxNanos,
               io.github.gjaku1031.pocketop.input.HangulInput.Key hangul) { }

    /** 화면 쪽 (Activity): 모니터 화면·폰 타일. 모두 메인 스레드에서 불린다 */
    public interface Screen {
        /** 모니터 앱이 바뀌기 직전. 아직 떠나는 앱이 마우스를 받는다: 누르고 있던 버튼을 여기서 뗀다 (디버그 원 그리기도 멈춘다) */
        void beforeSwitch();
        /** 모니터 화면의 본문을 지금 상태에 맞춘다 ({@code MonitorPresentation.applyApp}). 모니터 화면이 없으면 아무것도 */
        void applyFront();
        /** 모니터 앱이 바뀐 뒤 (위 막대 아이콘, 커서) */
        void afterSwitch();
    }

    private static volatile UbuntuBoot boot;

    /**
     * 우분투가 어디까지 켜졌는지를 대는 쪽을 꽂는다. 앱이 뜰 때 한 번.
     *
     * @param b 대는 쪽
     */
    public static void use(UbuntuBoot b) { boot = b; }

    /** @return {@link #use} 로 꽂은 것 */
    public static UbuntuBoot boot() { return boot; }

    /** 모니터 앱마다의 adapter. 컴포지터를 쓰는 데스크탑은 화면이 붙어 있을 때만 있다 ({@link #attach}) */
    private final java.util.Map<MonitorApp, Adapter> adapters = new java.util.EnumMap<>(MonitorApp.class);
    private DesktopApp desktop;
    private Screen screen;
    /** 모니터 앱·내린 까닭이 바뀜을 듣는 쪽 (폰 화면 상태 모으기, 폰 화면이 보이는 동안만). 메인 스레드 */
    private final java.util.List<Runnable> observers = new java.util.concurrent.CopyOnWriteArrayList<>();
    /** 처음엔 데스크탑: 모니터를 꽂으면 데스크탑이 뜬다 (ADR-0031 결정 1·2) */
    private MonitorApp app = MonitorApp.DESKTOP;
    /** Pocketop 이 일부러 데스크탑을 내린 까닭과 그 아래 글 (백업·다시 설치·데스크탑 끄기). 없으면 null. 보이는 것은 {@link #holds} 의 맨 뒤 */
    private Integer hold, holdHint;
    /**
     * 내린 까닭마다 그 아래 글, 건 차례대로. 주인마다 제 까닭 하나만 걸고 풀어, 한 주인이 풀어도 다른 주인의 것은 남는다
     * (Windows 프로그램 준비가 우분투 갱신과 겹칠 때 남의 까닭을 대신 되돌리다 갇히던 일, 리뷰 12-20).
     * 데스크탑 끄기({@link MonitorNotice#QUIT})만은 다른 까닭이 걸리면 빠진다: 그 일이 끝나면 데스크탑이 다시 뜬다 (전과 같다).
     * 거꾸로 사람이 데스크탑을 끄면 남은 까닭을 모두 지운다: 끈 뒤 타일을 누르면 데스크탑이 돌아온다. 주인이 풀지 못하고 남은 까닭에서 사람이 벗어나는 길이다
     * (예: 백업이 시간을 넘겨 내림을 풀지 못한 채 끝남. 전에도 한 칸을 바꿔 써 그랬다, 리뷰 12-20). 지워진 까닭의 주인이 나중에 풀면 아무것도 하지 않는다
     */
    private final java.util.LinkedHashMap<Integer, Integer> holds = new java.util.LinkedHashMap<>();
    /** 데스크톱을 띄우기 직전에 묻는 곳: 참이면 그쪽이 데스크톱을 붙잡았다 (데스크톱 전용 모드, {@code AndroidOnly}). 없으면 null */
    private java.util.function.BooleanSupplier beforeDesktop;

    /**
     * module 을 만든다. 세션이 하나 만든다. 처음 모니터 앱은 데스크탑이다.
     *
     * @param moonlight 문라이트 adapter (세션의 스트림을 쓰므로 늘 있다)
     */
    public MonitorApps(MoonlightApp moonlight) {
        adapters.put(MonitorApp.MOONLIGHT, moonlight);
    }

    // ================= 붙기 =================
    /**
     * Activity 가 붙는다. 이미 내린 까닭이 있으면 새 데스크탑 adapter 에도 데스크탑을 바라지 않는다고 알린다.
     *
     * @param screen  그 Activity 의 화면 쪽
     * @param desktop 그 Activity 의 컴포지터를 쓰는 데스크탑 adapter
     */
    public void attach(Screen screen, DesktopApp desktop) {
        this.screen = screen;
        this.desktop = desktop;
        adapters.put(MonitorApp.DESKTOP, desktop);
        if (hold != null) desktop.wanted(false);
    }

    /**
     * 데스크톱을 띄우기 직전에 물을 곳을 단다 (미뤄 둔 Windows 프로그램 준비가 그때 데스크톱을 붙잡는다).
     *
     * @param b 물을 곳 (참이면 그쪽이 데스크톱을 붙잡았다)
     */
    public void beforeDesktop(java.util.function.BooleanSupplier b) { beforeDesktop = b; }

    /** @return 데스크톱을 띄우기 전에 할 일이 시작되어 그쪽이 붙잡았다 */
    private boolean askBeforeDesktop() { return beforeDesktop != null && beforeDesktop.getAsBoolean(); }

    /**
     * 그 화면이 떨어진다 (그새 다른 Activity 가 붙었으면 그대로). 데스크탑 adapter 도 함께 뗀다.
     *
     * @param screen 떨어지는 Activity 의 화면 쪽
     */
    public void detach(Screen screen) {
        if (this.screen != screen) return;
        this.screen = null;
        this.desktop = null;
        adapters.remove(MonitorApp.DESKTOP);
    }

    /**
     * 모니터 앱이나 내린 까닭이 바뀌면 부를 것을 단다 (폰 타일·머리줄).
     *
     * @param r 메인 스레드에서 불린다
     */
    public void addObserver(Runnable r) { observers.add(r); }

    /**
     * {@link #addObserver} 로 단 것을 뗀다.
     *
     * @param r 단 것과 같은 객체 (없으면 아무 일도 없다)
     */
    public void removeObserver(Runnable r) { observers.remove(r); }

    private void changed() { for (Runnable r : observers) r.run(); }

    // ================= 바꾸기 =================
    /**
     * 이 앱으로 바꾼다. 떠나는 앱의 adapter 가 거두고(데스크탑: 눌린 키 떼기, 문라이트: 연결만 끊기), 오는 앱이 켠다.
     * 데스크탑을 끈 뒤('데스크탑 꺼짐' 안내)에 데스크탑을 고르면 다시 띄운다. 뜨지 않거나 잇달아 죽어 멈춘 데스크탑도 그렇다. 백업·다시 설치 동안은 그대로 둔다 (끝나면 그쪽이 다시 띄운다)
     *
     * @param to 바꿀 앱. 지금 앱과 같아도 다시 켠다
     */
    public void open(MonitorApp to) {
        enter(to);
        if (to == MonitorApp.DESKTOP && hold != null && hold == MonitorNotice.QUIT) {
            holds.remove(MonitorNotice.QUIT);
            showTop();
            askBeforeDesktop();   // 미뤄 둔 Windows 프로그램 준비가 있으면 그쪽이 다시 붙잡는다
        }
        else if (to == MonitorApp.DESKTOP && desktop != null && desktopFailed()) desktop.restart();
        settle();
    }

    private void enter(MonitorApp to) {
        if (screen != null) screen.beforeSwitch();
        if (to != app) {
            Adapter from = adapters.get(app);
            if (from != null) from.leave();
        }
        app = to;
        Adapter now = adapters.get(to);
        if (now != null) now.enter();
    }

    /** 바뀐 앞을 화면에 */
    private void settle() {
        if (screen != null) screen.applyFront();
        changed();
        if (screen != null) screen.afterSwitch();
    }

    /** 데스크탑이 앞이 아니면 데스크탑으로 (게스트가 주소를 열었다, {@code BrowserOpen.Port}) */
    public void showDesktop() { if (app != MonitorApp.DESKTOP) open(MonitorApp.DESKTOP); }

    /** 전환이 갈 앱: {@link MonitorApp} 에 적힌 차례로 지금 앱 다음의 켜진 것. 없으면 null */
    private MonitorApp next() {
        MonitorApp[] all = MonitorApp.values();
        for (int i = 1; i < all.length; i++) {
            MonitorApp a = all[(app.ordinal() + i) % all.length];
            Adapter to = adapters.get(a);
            if (a == MonitorApp.DESKTOP || to != null && to.switchable()) return a;
        }
        return null;
    }

    /**
     * Ctrl+Alt+Shift+Q: 다음 모니터 앱으로 (ADR-0031 결정 1). 떠나는 앱이 제 것을 거둔다: 문라이트는 연결만 끊고 PC 세션·가상 화면은
     * 남는다 (다시 오면 곧 잇는다). 갈 곳이 없으면 아무 일도 없다.
     * 키보드·마우스를 다시 잡는 일은 입력 잡기 module 이 한다 ({@link InputCapture#route})
     */
    public void switchNext() {
        MonitorApp to = next();
        if (to == null) return;
        Log.i(TAG, "단축키 Q → 모니터 앱 " + to.id + " 로");
        open(to);
    }

    // ================= Pocketop 이 데스크탑을 내림 (모니터 안내) =================
    /**
     * 데스크탑을 내린다 (백업·다시 설치·데스크탑 끄기): 데스크탑에 눌린 키를 떼고, 모니터 화면이 Surface 를 거두고(다시 띄우지 않게),
     * 컴포지터를 내린다. 모니터는 그 까닭의 안내. 짝은 {@link #release}.
     *
     * @param why  내린 까닭의 {@code R.string} 이름 (안내 제목). 주인마다 제 것 하나: 같은 why 를 다시 걸면 맨 뒤로 옮긴다
     * @param hint 그 아래 글의 {@code R.string} 이름. null 이면 '끝나면 다시 띄운다'
     */
    public void hold(int why, Integer hint) {
        if (why == MonitorNotice.QUIT) holds.clear();
        else holds.remove(MonitorNotice.QUIT);
        holds.remove(why);
        holds.put(why, hint);
        showTop();
        if (desktop != null) desktop.down();
        if (screen != null) screen.applyFront();
        if (desktop != null) desktop.quit();
        changed();
    }

    /** 데스크탑 끄기 (데스크탑 페이지 타일, 디버그 gui quit, ADR-0031 결정 2): 데스크탑 타일로 다시 띄운다 ({@link #open}) */
    public void quitDesktop() { hold(MonitorNotice.QUIT, MonitorNotice.QUIT_HINT); }

    /**
     * {@link #hold} 이 끝남: 그 까닭을 뺀다. 남은 까닭이 없으면 데스크탑을 다시 띄우고(모니터가 있으면 Surface 를 넘긴다),
     * 있으면 그 안내로 내린 채 둔다. 걸지 않은 까닭(그새 데스크탑 끄기 등으로 빠진 것)이면 아무것도 하지 않는다
     *
     * @param why {@link #hold} 에 준 까닭
     */
    public void release(int why) {
        if (!holds.containsKey(why)) return;   // 글이 null 인 까닭도 있어 remove 의 답으로는 가리지 못한다
        holds.remove(why);
        showTop();
        if (screen != null) screen.applyFront();
        changed();
    }

    /** 남은 까닭 가운데 맨 뒤의 것을 보인다. 없으면 데스크탑을 바란다 */
    private void showTop() {
        Integer why = null, hint = null;
        for (java.util.Map.Entry<Integer, Integer> e : holds.entrySet()) { why = e.getKey(); hint = e.getValue(); }
        hold = why;
        holdHint = hint;
        if (desktop != null) desktop.wanted(why == null);
    }

    /** 모니터 화면이 보이는 안내가 바뀌었다: 폰 화면이 데스크탑 타일을 다시 그린다 */
    public void noticeChanged() { changed(); }

    /** 안내가 읽는 게스트 상태가 바뀌었다 (설치가 끝남): 모니터 화면이 안내를 다시 정하게 한다 */
    public void refreshNotice() { if (screen != null) screen.applyFront(); }

    // ================= 입력 =================
    /**
     * 키 갈래 판단에 지금 모니터 앱을 적는다 ({@link KeyRoute} 는 순수 함수 그대로).
     *
     * @param in 채울 판단 입력 (데스크탑인지·문라이트인지·전환할 곳이 있는지)
     */
    public void fillRoute(KeyRoute.Input in) {
        in.guiApp = app == MonitorApp.DESKTOP;
        in.moonlightApp = app == MonitorApp.MOONLIGHT;
        in.canSwitch = () -> next() != null;
    }

    /**
     * 앱 몫의 키 갈래를 지금 앱의 adapter 로 보낸다.
     *
     * @param kind 키 갈래
     * @param k    키 하나
     * @return 늘 true (adapter 가 버려도 앱 몫의 키는 다른 데로 흘리지 않는다)
     */
    public boolean key(KeyRoute.Kind kind, Key k) {
        Adapter a = adapters.get(app);
        if (a != null) a.key(kind, k);
        return true;
    }

    /**
     * 진짜 뗌이 오지 않을 때(잡기를 놓음, Activity 가 쉬어 감, 창 포커스를 잃음, 폰 터미널이 열림, 모니터 모달이 뜸) 앱에 눌러 둔 것을 뗀다.
     * 데스크탑에 눌러 둔 키 (조합 중 글자는 확정한다): 게스트는 뗌이 올 때까지 그 키를 눌린 것으로 안다. 잡기 단축키의 Ctrl·Alt·Shift 가
     * 남으면 그 뒤에 친 글자가 조합이 된다.
     * 스트림 PC 의 키·버튼 (문라이트 adapter): 스트림을 만든 적이 없으면 아무 일도 없다
     */
    public void releaseInput() {
        for (Adapter a : adapters.values()) a.releaseInput();
    }

    /**
     * 모니터의 앞에 단축키를 친다 (즐겨찾기 타일).
     *
     * @param s      칠 단축키
     * @param layout 데스크탑이 키의 자리를 푸는 배열
     * @return 보냈으면 true. 안내가 떠 있거나 PC 에 붙어 있지 않으면 아무것도 보내지 않고 false
     */
    public boolean strike(io.github.gjaku1031.pocketop.favourite.Shortcut s, io.github.gjaku1031.pocketop.input.KeyboardLayout layout) {
        Adapter a = adapters.get(app);
        return a != null && front() != Front.NOTICE && a.strike(s, layout);
    }

    /**
     * 마우스가 갈 컴포지터.
     *
     * @return 모니터 앱이 데스크탑이고 화면이 붙어 있을 때만, 아니면 null
     */
    public io.github.gjaku1031.pocketop.gui.GuiClient gui() { Adapter a = adapters.get(app); return a == null ? null : a.gui(); }

    /**
     * 마우스가 갈 스트림 PC.
     *
     * @return 문라이트일 때만, 아니면 null
     */
    public io.github.gjaku1031.pocketop.moonlight.StreamInput stream() { Adapter a = adapters.get(app); return a == null ? null : a.stream(); }

    // ================= 읽기 =================
    /**
     * 지금 모니터 앱. 안내가 덮고 있어도 데스크탑이다.
     *
     * @return 지금 앱 (null 아님, 처음은 데스크탑)
     */
    public MonitorApp app() { return app; }

    /**
     * 모니터의 앞. 데스크탑이면 모니터 안내까지 정한다 (게스트 상태를 읽는다).
     *
     * @return 데스크탑·문라이트·안내 가운데 하나
     */
    public Front front() {
        if (app == MonitorApp.MOONLIGHT) return Front.MOONLIGHT;
        return notice().kind == MonitorNotice.Kind.NONE ? Front.DESKTOP : Front.NOTICE;
    }

    /**
     * 데스크탑의 모니터 안내. 문라이트여도 데스크탑 쪽을 답한다. 부를 때마다 게스트 상태를 새로 읽는다.
     *
     * @return 보일 안내. 데스크탑을 보일 수 있으면 {@link MonitorNotice#NONE}
     */
    public MonitorNotice notice() {
        MonitorNotice.State st = new MonitorNotice.State();
        if (desktop != null) desktop.readNotice(st);
        st.held = hold;
        st.heldHint = holdHint;
        return MonitorNotice.of(st);
    }

    /**
     * 데스크탑이 뜨지 않는지 (잇달아 죽어 멈췄거나 너무 오래 걸림): 그러면 우분투 데스크탑 타일이 다시 띄운다.
     *
     * @return 안내가 {@link MonitorNotice.Kind#FAILED} 면 true
     */
    public boolean desktopFailed() { return notice().kind == MonitorNotice.Kind.FAILED; }

    /** @return 데스크탑이 뜨지 않으면 우분투 데스크탑 타일에 적을 글. 아니면 null */
    public String desktopTrouble() {
        MonitorNotice n = notice();
        return n.kind == MonitorNotice.Kind.FAILED ? io.github.gjaku1031.pocketop.text.Texts.get(n.tile) : null;
    }

    /**
     * 모니터 화면이 컴포지터의 SurfaceView 를 보일지 (Surface 가 있어야 컴포지터가 데스크탑을 띄운다).
     *
     * @return 데스크탑이고 Pocketop 이 내리지 않았으면 true
     */
    public boolean guiSurface() { return app == MonitorApp.DESKTOP && hold == null; }

    /**
     * 모니터 화면이 문라이트 영상 SurfaceView 를 보일지 (스트림은 Surface 가 있어야 연결을 시작한다).
     *
     * @return 문라이트면 true
     */
    public boolean streamSurface() { return app == MonitorApp.MOONLIGHT; }

    /**
     * Pocketop 이 일부러 데스크탑을 내린 까닭 가운데 보이는 것 (맨 뒤에 건 것).
     *
     * @return 까닭의 {@code R.string} 이름. 없으면 null
     */
    public Integer hold() { return hold; }
}
