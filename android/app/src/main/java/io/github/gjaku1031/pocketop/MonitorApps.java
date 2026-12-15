package io.github.gjaku1031.pocketop;

import android.util.Log;

/**
 * 모니터 앱 module (#163): 지금 모니터 앱과 그 앞이 무엇인지를 쥔다. 바깥은 '이 앱으로 바꿔라'({@link #open})와
 * '앞이 무엇인가'({@link #front})만 안다. 앱마다 다른 켜고 끄기·키·마우스는 앱마다의 {@link Adapter}({@link DesktopApp}, {@link MoonlightApp}, {@link ProgramApp})가,
 * 데스크탑을 보일 수 없는 동안의 모니터 안내({@link MonitorNotice})는 이 module 의 상태(Pocketop 이 내린 까닭 + 데스크탑 adapter 가 읽은 상태)다.
 * <p>
 * 세션에 하나 (Activity 보다 오래 산다). 문라이트 adapter 는 세션의 스트림을 쓰므로 늘 있고, 데스크탑 adapter 와 화면 쪽
 * ({@link Screen})은 Activity 가 붙을 때 받는다 ({@link #attach}). 안드로이드 없이 돈다 (JVM 시험). 메인 스레드 전용.
 */
final class MonitorApps {
    private static final String TAG = PocketopActivity.TAG;

    /** 모니터의 앞 */
    enum Front {
        /** 데스크탑이 보인다 */
        DESKTOP,
        /** 문라이트 (영상이 오기 전의 상태 글 포함) */
        MOONLIGHT,
        /** 확장의 프로그램이 보인다 (#40) */
        PROGRAM,
        /** 모니터 앱은 데스크탑이나 확장의 프로그램인데 보일 수 없다: 모니터 안내 ({@link #shownNotice}) */
        NOTICE
    }

    /** 모니터 앱 하나의 켜고 끄기와 입력 */
    interface Adapter {
        /** 이 앱으로 왔다. 이미 이 앱인데 또 골라도 부른다 (문라이트: 끊긴 뒤 타일을 다시 누르면 다시 붙는다) */
        void enter();
        /** 다른 앱으로 떠난다: 이 앱에 보낸 것을 거둔다 */
        void leave();
        /** 이 앱 몫의 키 갈래({@link KeyRoute.Kind#GUI}·{@code STREAM}·{@code STREAM_HANGUL}). 제 갈래가 아니면 false */
        boolean key(KeyRoute.Kind kind, Key k);
        /** 이 앱으로 갈 수 있다. 꺼진 앱 기능이면 아니다 ({@code extension.AppFeatures}) */
        default boolean usable() { return true; }
        /** 켜져 있어 전환({@link #switchNext})이 갈 수 있다. 데스크탑에는 묻지 않는다: 늘 갈 수 있다 */
        boolean switchable();
        /** 진짜 뗌이 오지 않을 때 이 앱에 눌러 둔 것을 뗀다 ({@link MonitorApps#releaseInput}). 앞이 아니어도 부른다 */
        void releaseInput();
        /** 이 앱에 눌린 ⌘·Alt 가 혼자 눌렸다 떼인 것으로 보이지 않게 한다 ({@link MonitorApps#coverModifiers}) */
        default void coverModifiers() { }
        /** 단축키 하나를 치고 뗀다 (즐겨찾기 타일, #157). 지금 받을 곳이 없으면 false. layout 은 데스크탑이 자리를 푸는 배열 */
        default boolean strike(io.github.gjaku1031.pocketop.favourite.Shortcut s, io.github.gjaku1031.pocketop.input.KeyboardLayout layout) { return false; }
        /** 이 모니터 앱 안의 다음 것으로 (확장의 프로그램이 여럿). 더 없으면 false: 전환이 다음 모니터 앱으로 간다 */
        default boolean step() { return false; }
        /** 앞일 때 마우스가 갈 컴포지터 (데스크탑, 확장의 프로그램) */
        default io.github.gjaku1031.pocketop.gui.GuiClient gui() { return null; }
        /** 앞일 때 마우스가 갈 스트림 PC (문라이트) */
        default io.github.gjaku1031.pocketop.moonlight.StreamInput stream() { return null; }
    }

    /**
     * 키 하나 (안드로이드 KeyEvent 에서 Activity 가 옮겨 담는다)
     * @param down 누름, {@code up} 뗌 (둘 다 아니면 글자 묶음 ACTION_MULTIPLE)
     * @param modifiers 스트림 PC 에 함께 보내는 수식키 비트 ({@code StreamInput.MOD_*})
     * @param eventTime 안드로이드가 키를 받은 시각 (uptime ms), {@code rxNanos} Pocketop 이 받은 시각 (키 지연 재기 #325)
     */
    record Key(int code, int scan, int device, boolean down, boolean up, int repeat, int modifiers, long eventTime, long rxNanos,
               io.github.gjaku1031.pocketop.input.HangulInput.Key hangul) { }

    /** 화면 쪽 (Activity): 모니터 화면·폰 타일 */
    interface Screen {
        /** 모니터 앱이 바뀌기 직전 (디버그 원 그리기 멈춤) */
        void beforeSwitch();
        /** 모니터 화면의 본문을 지금 상태에 맞춘다 ({@code MonitorPresentation.applyApp}). 모니터 화면이 없으면 아무것도 */
        void applyFront();
        /** 모니터 앱이 바뀐 뒤 (위 막대 아이콘, 커서) */
        void afterSwitch();
    }

    /** 확장의 프로그램들 (#40). 화면이 떨어져도 돈다 */
    private final MonitorPrograms programs;
    /** 모니터 앱마다의 adapter. 컴포지터를 쓰는 데스크탑과 확장의 프로그램은 화면이 붙어 있을 때만 있다 ({@link #attach}) */
    private final java.util.Map<MonitorApp, Adapter> adapters = new java.util.EnumMap<>(MonitorApp.class);
    private DesktopApp desktop;
    private Screen screen;
    /** 모니터 앱·내린 까닭이 바뀜을 듣는 쪽 (폰 화면 상태 모으기, 폰 화면이 보이는 동안만 #485). 메인 스레드 */
    private final java.util.List<Runnable> observers = new java.util.concurrent.CopyOnWriteArrayList<>();
    /** 처음엔 데스크탑: 모니터를 꽂으면 데스크탑이 뜬다 (ADR-0031 결정 1·2) */
    private MonitorApp app = MonitorApp.DESKTOP;
    /** Pocketop 이 일부러 데스크탑을 내린 까닭과 그 아래 글 (백업·다시 설치·데스크탑 끄기). 없으면 null */
    private Integer hold, holdHint;

    /** 확장의 프로그램이 뜨지 못한 것을 듣는 화면 */
    private java.util.function.Consumer<io.github.gjaku1031.pocketop.extension.ExtensionRun> failed = run -> { };

    MonitorApps(MoonlightApp moonlight, MonitorPrograms programs) {
        this.programs = programs;
        programs.listen(this::programEnded);
        adapters.put(MonitorApp.MOONLIGHT, moonlight);
    }

    // ================= 붙기 =================
    /** Activity 가 붙는다: 그 Activity 의 컴포지터를 쓰는 데스크탑 adapter 와 화면 쪽 */
    void attach(Screen screen, DesktopApp desktop) {
        this.screen = screen;
        this.desktop = desktop;
        adapters.put(MonitorApp.DESKTOP, desktop);
        adapters.put(MonitorApp.PROGRAM, new ProgramApp(programs, desktop));
        // 새 화면의 컴포지터 연결은 처음 값에서 시작한다
        if (app == MonitorApp.PROGRAM) desktop.front(programs.mark());
        if (hold != null) desktop.wanted(false);
    }

    /** 그 화면이 떨어진다 (그새 다른 Activity 가 붙었으면 그대로) */
    void detach(Screen screen) {
        if (this.screen != screen) return;
        this.screen = null;
        this.desktop = null;
        failed = run -> { };
        adapters.remove(MonitorApp.DESKTOP);
        adapters.remove(MonitorApp.PROGRAM);
    }

    /** 모니터 앱이나 내린 까닭이 바뀌면 r 을 부른다 (폰 타일·머리줄) */
    void addObserver(Runnable r) { observers.add(r); }

    void removeObserver(Runnable r) { observers.remove(r); }

    private void changed() { for (Runnable r : observers) r.run(); }

    // ================= 바꾸기 =================
    /**
     * 이 앱으로 바꾼다. 떠나는 앱의 adapter 가 거두고(데스크탑: 눌린 키 떼기, 문라이트: 연결만 끊기), 오는 앱이 켠다.
     * 데스크탑을 끈 뒤('데스크탑 꺼짐' 안내)에 데스크탑을 고르면 다시 띄운다. 뜨지 않거나 잇달아 죽어 멈춘 데스크탑도 그렇다 (#114). 백업·다시 설치 동안은 그대로 둔다 (끝나면 그쪽이 다시 띄운다)
     */
    void open(MonitorApp to) {
        if (!usable(to)) { Log.i(TAG, "꺼진 모니터 앱 " + to.id + ": 열지 않음"); return; }
        enter(to);
        if (to == MonitorApp.DESKTOP && hold != null && hold == MonitorNotice.QUIT) setHold(null, null);
        else if (to == MonitorApp.DESKTOP && desktop != null && desktopFailed()) {
            if (programs.isEmpty()) desktop.restart();
            else {   // 컴포지터째 새로 띄우면 그 위의 확장의 프로그램이 함께 끝난다
                desktop.wanted(false);
                desktop.wanted(true);
            }
        }
        settle();
    }

    /**
     * 확장의 프로그램으로 (#40, 규격 3.5 의 monitor): 떠 있으면 앞으로, 아니면 띄운다. label 은 뜨는 동안의 안내에 쓸 이름.
     * 백업·다시 설치 동안에는 열지 않는다: 게스트의 파일을 통째로 다루는 중이다
     */
    void openProgram(io.github.gjaku1031.pocketop.extension.ExtensionRun run, String label) {
        if (hold != null && hold != MonitorNotice.QUIT) return;
        programs.open(run, label);
        enter(MonitorApp.PROGRAM);
        settle();
    }

    /** 확장의 프로그램이 떠 있다. 데스크탑을 꺼 둔 채로도 뜬다 */
    boolean programsOpen() { return !programs.isEmpty(); }

    /** 확장의 프로그램을 모두 내린다 */
    void stopPrograms() { programs.stopAll(); }

    /** 붙은 화면이 듣는다. {@link #detach} 하면 끊긴다 */
    void onProgramFailed(java.util.function.Consumer<io.github.gjaku1031.pocketop.extension.ExtensionRun> r) { failed = r; }

    /** 컴포지터가 그 실행 표시의 창이 떴다고 알렸다 (#40): 안내를 걷는다 */
    void programShown(String mark) {
        if (!programs.shown(mark)) return;
        if (screen != null) screen.applyFront();
        changed();
    }

    /** 확장의 프로그램이 끝났다. 앞이었으면 데스크탑으로. 사람이 꺼 둔 데스크탑은 그대로 둔다: 데스크탑을 고른 것이 아니다 */
    private void programEnded(io.github.gjaku1031.pocketop.extension.ExtensionRun run, boolean notUp) {
        Log.i(TAG, "확장의 모니터 앱 " + run.mark() + (notUp ? " 이 뜨지 못함" : " 이 끝남"));
        if (notUp) failed.accept(run);
        if (app != MonitorApp.PROGRAM || programs.front() != null) {
            changed();
            return;
        }
        enter(MonitorApp.DESKTOP);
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

    private boolean usable(MonitorApp a) {
        Adapter to = adapters.get(a);
        return to == null || to.usable();
    }

    /** 앱 기능을 껐다: 그 앱이 앞이면 데스크탑으로 */
    void turnedOff() { if (!usable(app)) open(MonitorApp.DESKTOP); }

    /** 데스크탑이 앞이 아니면 데스크탑으로 (게스트가 주소를 열었다, {@code BrowserOpen.Port}) */
    void showDesktop() { if (app != MonitorApp.DESKTOP) open(MonitorApp.DESKTOP); }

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
     * 남는다 (#15 정한 것 7). 갈 곳이 없으면 아무 일도 없다.
     * 키보드·마우스를 다시 잡는 일은 입력 잡기 module 이 한다 ({@link InputCapture#route}, #352)
     */
    void switchNext() {
        Adapter now = adapters.get(app);
        if (now != null && now.step()) {
            Log.i(TAG, "단축키 Q → 다음 확장의 프로그램으로");
            enter(app);
            settle();
            return;
        }
        MonitorApp to = next();
        if (to == null) return;
        if (to == MonitorApp.PROGRAM) programs.next();   // 앞인 것이 없을 때라 처음 것
        Log.i(TAG, "단축키 Q → 모니터 앱 " + to.id + " 로");
        open(to);
    }

    // ================= Pocketop 이 데스크탑을 내림 (모니터 안내) =================
    /**
     * 데스크탑을 내린다 (백업·다시 설치·데스크탑 끄기): 데스크탑에 눌린 키를 떼고, 모니터 화면이 Surface 를 거두고(다시 띄우지 않게),
     * 컴포지터를 내린다. 모니터는 그 까닭의 안내. hint 가 null 이면 '끝나면 다시 띄운다'. 짝은 {@link #release}.
     * 확장의 프로그램 (#40) 은 데스크탑 끄기에서는 남는다: 컴포지터는 두고 데스크탑만 내린다. 나머지 까닭에서는 함께 내린다
     */
    void hold(int why, Integer hint) {
        setHold(why, hint);
        if (why != MonitorNotice.QUIT) programs.stopAll();
        if (desktop != null) desktop.down();
        if (screen != null) screen.applyFront();
        if (desktop != null && programs.isEmpty()) desktop.quit();
        changed();
    }

    /** 데스크탑 끄기 (데스크탑 페이지 타일, 디버그 gui quit, ADR-0031 결정 2): 데스크탑 타일로 다시 띄운다 ({@link #open}) */
    void quitDesktop() { hold(MonitorNotice.QUIT, MonitorNotice.QUIT_HINT); }

    /** {@link #hold} 이 끝남: 그 까닭으로 내린 채면 풀고 데스크탑을 다시 띄운다 (모니터가 있으면 Surface 를 넘긴다) */
    void release(int why) {
        if (hold == null || hold != why) return;   // 그새 다른 까닭(데스크탑 끄기 등)으로 바뀌었다
        setHold(null, null);
        if (screen != null) screen.applyFront();
        changed();
    }

    private void setHold(Integer why, Integer hint) {
        hold = why;
        holdHint = why == null ? null : hint;
        if (desktop != null) desktop.wanted(why == null);
    }

    /** 모니터 화면이 보이는 안내가 바뀌었다 (#114): 폰 화면이 데스크탑 타일을 다시 그린다 */
    void noticeChanged() { changed(); }

    /** 안내가 읽는 게스트 상태가 바뀌었다 (설치가 끝남): 모니터 화면이 안내를 다시 정하게 한다 */
    void refreshNotice() { if (screen != null) screen.applyFront(); }

    // ================= 입력 =================
    /** 키 갈래 판단에 지금 모니터 앱을 적는다 ({@link KeyRoute} 는 순수 함수 그대로) */
    void fillRoute(KeyRoute.Input in) {
        in.guiApp = app == MonitorApp.DESKTOP || app == MonitorApp.PROGRAM;
        in.moonlightApp = app == MonitorApp.MOONLIGHT;
        in.canSwitch = () -> next() != null;
    }

    /** 앱 몫의 키 갈래를 지금 앱의 adapter 로. 늘 먹는다 */
    boolean key(KeyRoute.Kind kind, Key k) {
        Adapter a = adapters.get(app);
        if (a != null) a.key(kind, k);
        return true;
    }

    /**
     * 진짜 뗌이 오지 않을 때(잡기를 놓음, Activity 가 쉬어 감, 창 포커스를 잃음, 폰 터미널이 열림, 모니터 모달이 뜸 #19) 앱에 눌러 둔 것을 뗀다.
     * 데스크탑에 눌러 둔 키 (조합 중 글자는 확정한다): 게스트는 뗌이 올 때까지 그 키를 눌린 것으로 안다. 잡기 단축키의 Ctrl·Alt·Shift 가
     * 남으면 그 뒤에 친 글자가 조합이 된다 (#98).
     * 스트림 PC 의 키·버튼 (#85·#352, 문라이트 adapter): 스트림을 만든 적이 없으면 아무 일도 없다
     */
    void releaseInput() {
        for (Adapter a : adapters.values()) a.releaseInput();
    }

    /**
     * {@link #releaseInput} 이 ⌘·Alt 를 떼기 전에 Ctrl 을 한 번 쳐서 가린다 (#160, 검색창). KDE 와 Windows 는 ⌘ 를 누른 사이 다른 키가
     * 있었으면 시작 메뉴를, Alt 사이에 있었으면 메뉴 막대를 열지 않는다
     */
    void coverModifiers() {
        for (Adapter a : adapters.values()) a.coverModifiers();
    }

    /** 모니터의 앞에 단축키를 친다 (#157). 안내가 떠 있거나 PC 에 붙어 있지 않으면 아무것도 보내지 않고 false */
    boolean strike(io.github.gjaku1031.pocketop.favourite.Shortcut s, io.github.gjaku1031.pocketop.input.KeyboardLayout layout) {
        Adapter a = adapters.get(app);
        return a != null && front() != Front.NOTICE && a.strike(s, layout);
    }

    /** 마우스가 갈 컴포지터: 데스크탑이 앞일 때만 */
    io.github.gjaku1031.pocketop.gui.GuiClient gui() { Adapter a = adapters.get(app); return a == null ? null : a.gui(); }

    /** 마우스가 갈 스트림 PC: 문라이트일 때만 */
    io.github.gjaku1031.pocketop.moonlight.StreamInput stream() { Adapter a = adapters.get(app); return a == null ? null : a.stream(); }

    // ================= 읽기 =================
    MonitorApp app() { return app; }

    /** 모니터의 앞. 데스크탑이면 모니터 안내까지 정한다 (게스트 상태를 읽는다) */
    Front front() {
        if (app == MonitorApp.MOONLIGHT) return Front.MOONLIGHT;
        if (app == MonitorApp.PROGRAM) return programs.shown() ? Front.PROGRAM : Front.NOTICE;
        return notice().kind == MonitorNotice.Kind.NONE ? Front.DESKTOP : Front.NOTICE;
    }

    /** 데스크탑의 모니터 안내 (보일 수 있으면 {@link MonitorNotice#NONE}). 문라이트여도 데스크탑 쪽을 답한다 */
    MonitorNotice notice() {
        MonitorNotice.State st = new MonitorNotice.State();
        if (desktop != null) desktop.readNotice(st);
        st.held = hold;
        st.heldHint = holdHint;
        return MonitorNotice.of(st);
    }

    /** 지금 모니터에 보일 안내: 확장의 프로그램이 앞이면 그것이 뜨는 중인지, 아니면 데스크탑의 것 */
    MonitorNotice shownNotice() {
        if (app != MonitorApp.PROGRAM) return notice();
        return programs.shown() ? MonitorNotice.NONE : MonitorNotice.program(programs.label());
    }

    /** 앞에 보이는 확장의 프로그램. 없으면 null */
    io.github.gjaku1031.pocketop.extension.ExtensionRun program() { return app == MonitorApp.PROGRAM ? programs.front() : null; }

    /** 데스크탑이 뜨지 않는다 (잇달아 죽어 멈췄거나 너무 오래 걸림): 우분투 데스크탑 타일이 다시 띄운다 (#114) */
    boolean desktopFailed() { return notice().kind == MonitorNotice.Kind.FAILED; }

    /** 모니터 화면이 컴포지터의 SurfaceView 를 보인다: 확장의 프로그램이거나, 데스크탑이고 Pocketop 이 내리지 않았다 (Surface 가 있어야 컴포지터가 데스크탑을 띄운다) */
    boolean guiSurface() { return app == MonitorApp.PROGRAM || app == MonitorApp.DESKTOP && hold == null; }

    /** 모니터 화면이 문라이트 영상 SurfaceView 를 보인다 (스트림은 Surface 가 있어야 연결을 시작한다) */
    boolean streamSurface() { return app == MonitorApp.MOONLIGHT; }

    /** Pocketop 이 일부러 데스크탑을 내린 까닭 (없으면 null) */
    Integer hold() { return hold; }
}
