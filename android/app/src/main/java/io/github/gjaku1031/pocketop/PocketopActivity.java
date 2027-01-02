package io.github.gjaku1031.pocketop;

import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Display;
import android.view.KeyEvent;
import android.view.WindowManager;

import io.github.gjaku1031.pocketop.command.DebugCommands;
import io.github.gjaku1031.pocketop.command.DebugWords;
import io.github.gjaku1031.pocketop.command.PocketopCommands;
import io.github.gjaku1031.pocketop.input.AndroidKeyGrab;
import io.github.gjaku1031.pocketop.input.DesktopText;
import io.github.gjaku1031.pocketop.input.HangulInput;
import io.github.gjaku1031.pocketop.input.HangulKeys;
import io.github.gjaku1031.pocketop.input.InputCapture;
import io.github.gjaku1031.pocketop.input.KeyGrab;
import io.github.gjaku1031.pocketop.input.KeyRoute;
import io.github.gjaku1031.pocketop.input.KeyStroke;
import io.github.gjaku1031.pocketop.input.KeyboardLayoutWatch;
import io.github.gjaku1031.pocketop.input.MouseController;
import io.github.gjaku1031.pocketop.input.MouseLagProbe;
import io.github.gjaku1031.pocketop.monitorapp.DesktopApp;
import io.github.gjaku1031.pocketop.monitorapp.MonitorApp;
import io.github.gjaku1031.pocketop.monitorapp.MonitorApps;
import io.github.gjaku1031.pocketop.monitorapp.MonitorNotice;
import io.github.gjaku1031.pocketop.screen.monitor.CursorSprite;
import io.github.gjaku1031.pocketop.screen.monitor.MonitorPresentation;
import io.github.gjaku1031.pocketop.screen.monitor.MonitorShow;
import io.github.gjaku1031.pocketop.screen.monitor.PocketopCursor;
import io.github.gjaku1031.pocketop.headline.PhoneHeadline;
import io.github.gjaku1031.pocketop.screen.phone.PhoneScreen;
import io.github.gjaku1031.pocketop.screen.terminal.PhoneTerminal;
import io.github.gjaku1031.pocketop.screen.AndroidPocketopQuit;
import io.github.gjaku1031.pocketop.session.PocketopOff;
import io.github.gjaku1031.pocketop.session.PocketopQuit;
import io.github.gjaku1031.pocketop.session.Session;
import io.github.gjaku1031.pocketop.terminal.TerminalBackend;
import io.github.gjaku1031.pocketop.terminal.GhosttyBackend;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.ui.Fonts;

/**
 * 폰 화면 = 조종판(폰 화면·키보드·마우스 입력), 외부 모니터 = Presentation (데스크탑·문라이트, ADR-0031).
 * 폰 터미널의 셸·모니터 앱·알림은 {@link Session} 이 쥐고, 이 Activity 는 onCreate 에 붙고 onDestroy 에 떨어진다.
 */
public class PocketopActivity extends io.github.gjaku1031.pocketop.screen.PhoneActivity implements Session.Ui, MouseController.Host {
    public static final String TAG = "Pocketop";
    /** 키가 어디로 갔는지 (Cmd 조합·F2, 폰 관문이 읽는다) */
    static final String KEY_TAG = "PocketopKeys";

    /** 이 프로세스의 세션. onCreate 에서 받는다 */
    public Session session;
    /** 폰 화면 끄기의 덮개와 밝기 (ADR-0080) */
    private io.github.gjaku1031.pocketop.screen.phone.DarkCover darkCover;
    /** 한/영 상태. 바뀌면 onHangulChanged 가 폰 터미널 키를 다시 그린다 (폰 화면에는 한/영 표시 없음) */
    public final HangulInput hangul = new HangulInput(this::onHangulChanged);
    final MouseController mouse = new MouseController(this);
    /** 마우스 지연 재기 (디버그 {@code debug mouse lag}): 기록은 mouseLag, 표시 시각을 받는 기기 쪽은 lagProbe (안드로이드 13 부터) */
    private final io.github.gjaku1031.pocketop.input.MouseLag mouseLag = new io.github.gjaku1031.pocketop.input.MouseLag(System::nanoTime);
    private MouseLagProbe lagProbe;
    /**
     * Pocketop 커서 module: 모니터 위 커서의 자리·보임·모양과 그릴 곳(커서 레이어 / 모니터 창의 오버레이). 마우스·잡기·설정·게스트
     * 그림이 바뀌면 {@link PocketopCursor#update}, 모니터 화면은 제 상태를 알린다. 커서 레이어는 화면마다 {@link CursorSprite}
     */
    public final PocketopCursor<android.view.SurfaceView> cursor = new PocketopCursor<>(new PocketopCursor.Pointer() {
        @Override public float x() { return mouse.x; }
        @Override public float y() { return mouse.y; }
        @Override public boolean visible() { return mouse.visible(); }
        @Override public void keepInside(int w, int h) { mouse.keepInside(w, h); }
    }, () -> this.gui.cursor(), () -> this.settings.getFloat(PocketopSettings.CURSOR_SCALE),
            (v, pictureScale) -> new CursorSprite(v.getSurfaceControl(), pictureScale, this::lagProbe));
    /**
     * 잡은 마우스의 이동을 폰 박자에 묶지 않고 오는 대로 받는다 ({@link #unbufferMouse}).
     * 디버그 {@code debug mouse unbuffered off} 가 꺼서 견준다
     */
    private boolean mouseUnbuffered = true;
    /** 모니터 없이 폰 화면 전체에 로컬 터미널. 열려 있으면 키를 먼저 가져간다 */
    public final PhoneTerminal phoneTerminal = new PhoneTerminal(this);
    /** 우분투 GUI 앱(데스크탑) 컴포지터 연결 */
    public final io.github.gjaku1031.pocketop.gui.GuiClient gui = new io.github.gjaku1031.pocketop.gui.GuiClient(this);
    /** 폰 출력: 폰 화면을 데스크탑의 둘째 출력으로 (타일, Ctrl+Alt+Shift+D, 명령) */
    public final io.github.gjaku1031.pocketop.screen.phone.PhoneOutput phoneOutput =
            new io.github.gjaku1031.pocketop.screen.phone.PhoneOutput(new io.github.gjaku1031.pocketop.screen.phone.PhoneOutput.Host() {
                @Override public android.app.Activity activity() { return PocketopActivity.this; }
                @Override public io.github.gjaku1031.pocketop.gui.GuiClient gui() { return gui; }
                @Override public boolean desktopFront() { return presentation != null && session.monitorApp() == MonitorApp.DESKTOP; }
                @Override public void cursorChanged() { mouse.updateCursor(); cursor.update(); }
                @Override public void covered(boolean on) {
                    if (on) phoneTerminal.close();
                    pocketop.root.setVisibility(on ? android.view.View.GONE : android.view.View.VISIBLE);
                    recapture();
                    darkCover.changed();   // 둘째 화면인 동안은 폰 화면을 끄지 않는다
                }
            });
    /** 게스트 데스크탑에 넘길 키보드 배열 */
    public KeyboardLayoutWatch keyboardLayouts;
    /** 폰 클립보드 ↔ 데스크탑·문라이트 PC */
    public io.github.gjaku1031.pocketop.clip.ClipboardHub clips;
    /** 데스크탑으로 내보내는 조합 (폰 터미널 것과 따로) */
    private final DesktopText desktopText = new DesktopText(hangul, new DesktopGuest());
    public final HangulInput.Composition guiText = desktopText.composition;

    /** 데스크탑 모니터 앱의 adapter: 이 Activity 의 컴포지터 연결로 키를 보내고 떠날 때 뗀다. 붙는 곳은 세션의 모니터 앱 module */
    private final DesktopApp desktopApp = new DesktopApp(new DesktopApp.Compositor() {
        @Override public void key(int scan, boolean down) {
            if (down) desktopText.pressed(scan);
            gui.key(scan, down);
        }
        @Override public void quit() { gui.quit(); }
        @Override public void restart() { gui.restartDesktop(); }
        @Override public void desktopWanted(boolean on) { gui.desktopWanted(on); }
        @Override public io.github.gjaku1031.pocketop.gui.GuiClient client() { return gui; }
        @Override public void readNotice(MonitorNotice.State st) {
            io.github.gjaku1031.pocketop.guest.GuestState g = io.github.gjaku1031.pocketop.guest.GuestState.read();
            st.noUbuntu = !g.installed;
            st.ubuntuInterrupted = g.stage1Interrupted();
            st.cut = io.github.gjaku1031.pocketop.guest.UbuntuSetup.get(PocketopActivity.this).cut();
            st.installing = io.github.gjaku1031.pocketop.guest.UbuntuSetup.get(PocketopActivity.this).running();
            st.desktopInstalled = g.desktopUsable();
            st.desktopUp = gui.desktopUp();
            st.gaveUp = gui.desktopGaveUp();
            st.otherApp = gui.desktopOtherApp();
            st.ubuntuOff = gui.desktopUbuntuOff();
            st.failed = gui.desktopFailed();
            st.lost = gui.desktopLost();
            st.startingMs = gui.desktopStartingMs();
            st.browserStarting = gui.browserStarting();
        }
    }, guiText);
    /** 모니터 앱 module 이 이 Activity 에 시키는 일 */
    private final MonitorApps.Screen appScreen = new MonitorApps.Screen() {
        @Override public void beforeSwitch() {
            mouse.stopCircle("모니터 앱 바꿈");
            mouse.retarget();   // 누르고 있던 버튼은 떠나는 앱에서 뗀다: 손을 뗄 때의 뗌은 새 앱의 차례라 닿지 않는다
        }
        @Override public void applyFront() { if (presentation != null) presentation.applyApp(); }
        @Override public void afterSwitch() {
            phoneOutput.appChanged();   // 데스크탑을 떠나면 폰 출력을 끈다 (게임 스트리밍에서는 쓰지 않는다)
            cursor.update();
        }
    };
    /**
     * 입력 잡기 module: 키보드·마우스 잡기, 키 갈래, 키 잡기(⌘ 조합을 Pocketop 창으로), Pocketop 커서 보임 규칙.
     * 이 Activity 는 사건(쉬어 감·돌아옴·포커스·키)을 알리고 안드로이드 쪽 일(포인터 캡처)만 한다
     */
    public final InputCapture capture = new InputCapture(new InputCapture.Host() {
        @Override public void capturePointer() { requestCapture(); }
        @Override public void refocus(boolean pointer) {
            if (root == null) return;
            root.post(() -> {
                if (!root.hasFocus()) root.requestFocus();
                unbufferMouse();
                if (pointer && !root.hasPointerCapture()) root.requestPointerCapture();
            });
        }
        /** 잡은 것은 뷰가 아니라 창이다. 폰 터미널이 열려 있으면 root 는 창에서 떨어져 있어 root 로는 놓지 못한다 */
        @Override public void releasePointer() { getWindow().getDecorView().releasePointerCapture(); }
        @Override public void stopCircle(@NotShown("로그") String why) { mouse.stopCircle(why); }
        @Override public void flushText() { guiText.flush(); }
        @Override public void updateCursor() { mouse.updateCursor(); }
        @Override public void liftMouse() { mouse.retarget(); }
    }, new InputCapture.Apps() {
        @Override public void releaseInput() { session.apps().releaseInput(); }
        @Override public void fillRoute(KeyRoute.Input in) { session.apps().fillRoute(in); }
        @Override public void switchNext() { session.apps().switchNext(); }
        @Override public void togglePhoneOutput() { pocketop.togglePhoneOutput(); }
        @Override public boolean pcCursor() {
            io.github.gjaku1031.pocketop.moonlight.StreamInput s = session.apps().stream();   // 문라이트일 때만 있다
            return s != null && !s.pocketopCursor();
        }
        @Override public String appId() { return session.monitorApp().id; }
    },
    // 키 잡기는 삼성 것만: 공식 setKeyboardCaptureEnabled 를 켠 창에서는 ESC 가 안드로이드 '앱 끝내기' 몸짓이 된다 (F-50)
    new KeyGrab.Logged(new AndroidKeyGrab.Samsung(this)), android.os.SystemClock::uptimeMillis);

    /**
     * 입력을 셸에서 읽는 길의 받는 쪽 (ADR-0037, 기본 끔): 입력 상주가 읽은 키와 마우스를 안드로이드가 준 것과 같은 입구에 넣는다.
     * 키는 {@link #keyIn} 하나를 지난다: 갈래·한글 조합·모니터 모달이 지금 길과 같다. 마우스는 잡고 있을 때만 받는다
     * (글자판과 마우스가 한 장치면 마우스만 놓아도 이동이 온다)
     */
    private final io.github.gjaku1031.pocketop.shellinput.ShellInput.Receiver shellReceiver = new io.github.gjaku1031.pocketop.shellinput.ShellInput.Receiver() {
        @Override public boolean key(KeyStroke s) { return keyIn(s, false) == null; }
        @Override public boolean move(long eventNs, long oldestNs, int samples, float dx, float dy, int buttons) {
            if (!capture.mouse()) return false;
            mouse.shellMoved(eventNs, oldestNs, samples, dx, dy, buttons);
            return true;
        }
        @Override public boolean wheel(float vertical, float horizontal) {
            if (!capture.mouse()) return false;
            mouse.shellWheel(vertical, horizontal);
            return true;
        }
        @Override public void relay(boolean seesKeyboard, boolean holdsKeyboard, boolean holdsMouse, io.github.gjaku1031.pocketop.input.InputCapture.Chord chord) {
            capture.shellState(seesKeyboard, holdsKeyboard, holdsMouse, chord);
        }
    };
    private io.github.gjaku1031.pocketop.shellinput.ShellInput shellInput;

    /** 모니터 module: 꽂혔는지·어느 화면인지·기준 화면이 모니터인지. 이 Activity 는 구독해 모니터 화면을 띄우고 다시 걸기만 한다 */
    private io.github.gjaku1031.pocketop.pacesetter.MonitorFeed monitor;
    public MonitorPresentation presentation;
    private int showRetries;
    /** 이 화면이 앞에 있다 (onResume 부터 onPause 까지) */
    private boolean resumed;
    /** 안드로이드가 포커스 때문에 모니터 창을 거절했다: 횟수로 다시 하지 않고 우리 화면이 맨 앞이 되면 띄운다 */
    private boolean waitsForFocus;
    /** 모니터 화면을 띄운 시각 (uptime ms) */
    private long shownAt;
    /** 모니터 화면을 언제 띄울지: 예약은 하나라 겹치지 않는다 */
    private final MonitorShow show = new MonitorShow(new MonitorShow.Timer() {
        @Override public void post(Runnable r, long ms) { main.postDelayed(r, ms); }
        @Override public void remove(Runnable r) { main.removeCallbacks(r); }
    }, this::showOnExternal);
    public PhoneScreen pocketop;
    /** 폰 모달: 사람의 답을 기다리는 요청. 폰 화면이 보이는 동안만 뜬다 */
    private io.github.gjaku1031.pocketop.notice.AndroidNotices notices;
    public io.github.gjaku1031.pocketop.screen.notice.PhoneModal modal;
    private final Handler main = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    /** 폰 화면의 바탕. 포커스와 잡은 포인터를 쥐므로 Activity 가 사는 동안 하나다. 폰 화면은 그 안에 있다 */
    private android.widget.FrameLayout root;
    private io.github.gjaku1031.pocketop.ui.PocketopColors colors;
    public PocketopSettings settings;
    private Typeface termTypeface;
    private boolean customFont;

    /**
     * adb 디버그 입구 (am start --es pocketop, docs/DEBUGGING.md): onCreate·onNewIntent 둘 다 여기로 넘긴다.
     * 낱말 → 처리기 등록표: 이 Activity 의 것은 {@link PocketopDebugWords}, 폰 화면의 것은 {@link PhoneScreen#attachDebug} 가 붙인다
     */
    private final DebugCommands debug = new DebugCommands(main::post, line -> Log.i(TAG, line),
            () -> new PocketopSettings(this).developer());

    /**
     * 명령 {@code debug <낱말> [글]} 이 이 화면의 진단 낱말을 부른다 ({@link DebugCommands#ask}). 메인 스레드에서 부른다.
     * @param area 낱말
     * @param rest 낱말 뒤 글
     * @param answer 답을 받을 곳
     */
    public void debugAsk(String area, String rest, java.util.function.Consumer<String> answer) { debug.ask(area, rest, answer); }

    @Override
    protected void onNewIntent(android.content.Intent i) {
        super.onNewIntent(i);
        // 디버그 명령이 아닌 실행 (런처·am start·알림, 최근 앱 목록에서 다시 연 것 포함): Activity 가 살아 있어도 시작 페이지로
        if (askMediaPermission(i)) return;
        if (askPhoneFiles(i)) return;
        if (openNotices(i)) return;
        if (debug.newIntent(i)) return;
        if (ACTION_FRONT.equals(i.getAction())) return;
        pocketop.showStartPage();   // 폰 화면은 onCreate 가 만든다: onNewIntent 는 그 뒤에만 온다
        if (!onMonitor()) openGuide();   // singleTask 라 아이콘이나 알림으로 다시 열면 위에 떠 있던 가이드가 닫힌다
    }

    /**
     * 게스트가 카메라·마이크를 열었는데 권한이 없다 ({@link io.github.gjaku1031.pocketop.media.MediaPermission#request}): 폰 화면에 안드로이드 권한 창.
     * 그 인텐트였으면 true
     */
    private boolean askMediaPermission(android.content.Intent i) {
        if (i == null || !io.github.gjaku1031.pocketop.media.MediaPermission.ACTION.equals(i.getAction())) return false;
        String[] miss = io.github.gjaku1031.pocketop.media.MediaPermission.missing(this);
        if (miss.length == 0) io.github.gjaku1031.pocketop.media.MediaPermission.answered(this);
        else requestPermissions(miss, io.github.gjaku1031.pocketop.media.MediaPermission.REQUEST);
        return true;
    }

    /**
     * '우분투에서 폰 파일 쓰기' 를 켜는 중이다 ({@link io.github.gjaku1031.pocketop.phonefiles.PhoneFiles#ask}): 안드로이드의 저장소 권한 창.
     * 그 인텐트였으면 true
     */
    private boolean askPhoneFiles(android.content.Intent i) {
        if (i == null || !io.github.gjaku1031.pocketop.phonefiles.PhoneFiles.ACTION.equals(i.getAction())) return false;
        if (io.github.gjaku1031.pocketop.phonefiles.PhoneFiles.granted(this)) io.github.gjaku1031.pocketop.phonefiles.PhoneFiles.answered();
        else requestPermissions(io.github.gjaku1031.pocketop.phonefiles.PhoneFiles.permissions(), io.github.gjaku1031.pocketop.phonefiles.PhoneFiles.REQUEST);
        return true;
    }

    /** 시스템 알림을 눌러 열었다: 기다리는 요청이 있으면 폰 모달, 없으면 지난 알림 */
    private boolean openNotices(android.content.Intent i) {
        if (i == null || !io.github.gjaku1031.pocketop.notice.SystemNotice.ACTION_OPEN.equals(i.getAction())) return false;
        pocketop.openNotices();
        return true;
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code == io.github.gjaku1031.pocketop.phonefiles.PhoneFiles.REQUEST) {
            io.github.gjaku1031.pocketop.phonefiles.PhoneFiles.answered();
            recapture();
            return;
        }
        if (code != io.github.gjaku1031.pocketop.media.MediaPermission.REQUEST) return;
        io.github.gjaku1031.pocketop.media.MediaPermission.answered(this);
        recapture();   // 권한 창이 포커스를 가져갔다: 마우스 잡기를 되돌려 키·마우스가 새지 않게
        // 거절했으면 할 일은 막힘 까닭 글이 머리줄에 둔다 ('마이크 권한 없음 — 설정에서 허용'). 따로 잠깐 알림을 띄우지 않는다
    }

    /** 문라이트 스트림의 상태가 바뀜: 모니터의 상태 글을 고친다 (폰 타일은 폰 화면 상태 모으기가 따로 듣는다) */
    private final Runnable streamListener = () -> {
        if (presentation != null) presentation.applyIdle();
        Log.i(TAG, "문라이트: " + session.moonlight().state());   // 글에는 PC 이름과 주소가 들어 있다
        applyStreamInput();
    };

    /**
     * 문라이트 스트림의 상태에 화면 쪽을 맞춘다: 영상이 오는 동안은 Pocketop 커서를 그리지 않는다 (상대 모드 하나, 커서는 영상 속
     * PC 커서). Pocketop 마우스 자리는 StreamInput 에 알려 둔다 (PC 커서 확인이 PC 커서를 거기 둔다).
     * 폰 화면 밝기는 건드리지 않는다 (안드로이드 밝기 그대로)
     */
    private void applyStreamInput() {
        if (session.apps().stream() == null) return;   // 문라이트일 때만 있다
        mouse.updateCursor();
        mouse.syncStream();
        cursor.update();
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        phoneOutput.attach();   // 폰 출력: 컴포지터 연결의 알림을 받는다
        if (b != null) {
            tileIconFor = b.getString(TILE_ICON_FOR);
        }
        // 종료 타일로 꺼 둔 Pocketop: 화면이 열리면(앱 아이콘·최근 앱·어느 길로든) 다시 켠다. 아래 PocketopService 가 감시 작업을 다시 예약한다
        if (PocketopOff.isOff(this)) {
            PocketopOff.set(this, false);
            Log.i(TAG, "종료 타일로 꺼 둔 Pocketop 을 화면이 열어 다시 켬");
        }
        // 폰 화면은 켜 둔다. 밝기는 창에서 정하지 않는다(screenBrightness 기본 = 안드로이드 밝기 그대로)
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        // 삼성 키보드(IME)가 하드웨어 키(Ctrl+Space 등)를 가로채지 않도록 IME 미사용 창으로
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
        session = Session.get(this);
        settings = new PocketopSettings(this);   // applyLook·applyHangulToggle 이 읽는다: 그 전에 (첫 실행 NPE)
        applyLook(false);   // 터미널을 만들기 전에: 새 터미널은 지금 모양으로 태어난다
        applyHangulToggle();
        prefs = getSharedPreferences("pocketop", MODE_PRIVATE);
        audioTarget = prefs.getString(io.github.gjaku1031.pocketop.gui.AudioOut.PREF_TARGET, io.github.gjaku1031.pocketop.gui.AudioOut.AUTO);
        gui.audioTarget(audioTarget);
        mouse.sensitivity = settings.getFloat(PocketopSettings.MOUSE_SPEED);
        mouse.trace = mouseLag;
        if (io.github.gjaku1031.pocketop.capability.Api.android13()) lagProbe = new MouseLagProbe(mouseLag, main, getFilesDir());
        gui.onCursor = cursor::update;   // 게스트가 커서 그림을 바꿨다 (숨김 포함): 데스크탑 화면의 커서 레이어가 새 그림을 쓴다
        termTypeface = loadTypeface();
        capture.addObserver(cursor::update);   // 잡기가 바뀜: Pocketop 커서 보임 (폰 타일은 폰 화면 상태 모으기가 따로 듣는다)
        notices = io.github.gjaku1031.pocketop.notice.AndroidNotices.of(this);
        modal = new io.github.gjaku1031.pocketop.screen.notice.PhoneModal(this, notices);
        darkCover = new io.github.gjaku1031.pocketop.screen.phone.DarkCover(this, modal::showing, phoneOutput::shown,
                on -> { if (pocketop != null) pocketop.dark(on); });
        modal.watch(darkCover::changed);
        buildPhoneUi();

        // 살아 있는 세션이 있으면 다시 붙고, 없으면 만든다. 순서는 Session.attach 가 정한다
        session.attach(this);
        session.apps().attach(appScreen, desktopApp);
        io.github.gjaku1031.pocketop.screen.ScreenFeatures.get(this).attach(this);   // 명령의 백업·상태가 이 화면을 본다
        io.github.gjaku1031.pocketop.settings.SettingEffects.of(this).attach(settingScreen);   // 바뀐 설정을 이 화면에 바로
        session.moonlight().setListener(streamListener);
        clips = new io.github.gjaku1031.pocketop.clip.ClipboardHub(this, gui, session.moonlight());
        clips.start();
        monitor = io.github.gjaku1031.pocketop.pacesetter.MonitorFeed.of(this);
        tellPacesetter();   // 지금 상태를 한 번: 관찰자는 바뀔 때만 불린다
        io.github.gjaku1031.pocketop.pacesetter.ActualRefreshFeed.of(this).listen(refreshObserver);
        immersive();
        PocketopService.opened(this);
        WatchdogJob.schedule(this);   // 감시 작업: 이미 있으면 그대로
        getSystemService(android.hardware.input.InputManager.class).registerInputDeviceListener(inputDevices, main);
        keyboardLayouts = new KeyboardLayoutWatch(this, gui::keyboardLayout,
                io.github.gjaku1031.pocketop.shellinput.ShellInput.of(this)::layoutChanged);
        keyboardLayouts.start();
        monitor.monitor().listen(monitorObserver);
        FRONT.watch(frontWatcher);
        show.seen(monitor.monitor());
        // 입력을 셸에서 읽는 길 (ADR-0037): 모니터 화면을 띄우기 전에 잇는다. 무엇을 쥘지는 입력 잡기 module 이 정한다
        shellInput = io.github.gjaku1031.pocketop.shellinput.ShellInput.of(this);
        capture.shell(new InputCapture.Shell() {
            @Override public void want(int kinds) { shellInput.want(shellReceiver, kinds); }
            @Override public void lift(int kinds) { shellInput.lift(shellReceiver, kinds); }
        });
        shellInput.attach(shellReceiver);
        shellInput.watchNotice(clipAway);
        showOnExternal();
        darkCover.attach();
        PocketopDebugWords.attach(this, debug);
        pocketop.attachDebug(debug);
        // 앱이 떠 있지 않을 때 보낸 디버그 인텐트는 onNewIntent 가 아니라 여기로 온다. 처음 만들어질 때만(b == null)
        debug.created(getIntent(), b == null);
        starting = b == null;
        if (!onMonitor()) started();   // 모니터 쪽에서 열렸으면 폰에 새로 여는 화면이 한다 (lookWhere)
        // 설치가 가상 머신의 권한을 받는 순간 안드로이드가 앱을 내렸다 띄우는데, 맨 위에 있던 가이드는 되살리지 않는다
        if (b != null && !GuideActivity.opened && io.github.gjaku1031.pocketop.guest.UbuntuSetup.get(this).inVm()) openGuide();
        io.github.gjaku1031.pocketop.guest.UbuntuSetup.get(this).setGuestUsers(guestUsers);
    }

    /** 처음 만들어진 화면이 아직 {@link #started} 를 하지 않았다 */
    private boolean starting;

    /** 처음 만들어진 화면이 한 번 하는 일: 연 까닭(알림, 권한)을 처리하고, 처음이면 설치 가이드, 마쳤는데 권한이 빠졌으면 권한 화면을 위에 띄운다 */
    private void started() {
        if (!starting) return;
        starting = false;
        openNotices(getIntent());
        askPhoneFiles(getIntent());
        askMediaPermission(getIntent());   // Pocketop 이 떠 있지 않을 때 누른 카메라·마이크 권한 알림
        if (!openGuide() && io.github.gjaku1031.pocketop.setup.SetupActivity.shouldOpenOnStart(this))
            startActivity(io.github.gjaku1031.pocketop.setup.SetupActivity.intent(this));
    }

    /**
     * 설치 화면의 다시 설치·초기화가 쓰던 rootfs 를 갈아 끼우기 전후: 데스크탑을 내리고(모니터 안내 '우분투 다시 까는 중')
     * 세션의 게스트 프로그램을 멈췄다가 새 rootfs 에서 다시. 데스크탑도 다시 띄운다 (ADR-0031 결정 3)
     */
    private final io.github.gjaku1031.pocketop.guest.UbuntuSetup.GuestUsers guestUsers = new io.github.gjaku1031.pocketop.guest.UbuntuSetup.GuestUsers() {
        @Override public void stop() {
            holdDesktop(REINSTALL_HOLD);
            session.stopGuest();
        }
        @Override public void resume() {
            session.syncGuest();
            releaseDesktop(REINSTALL_HOLD);
        }
        @Override public void installed() {
            gui.desktopInstalled();
            session.apps().refreshNotice();
        }
    };

    /** 모니터 module 의 바뀜: 컴포지터에 기준 화면을 알리고, 모니터 화면을 걷거나 띄우기를 예약한다 ({@link MonitorShow}) */
    private final Runnable monitorObserver = () -> {
        tellPacesetter();
        io.github.gjaku1031.pocketop.pacesetter.Monitor m = monitor.monitor();
        if (presentation != null && presentation.getDisplay().getDisplayId() != m.displayId()) {
            phoneOutput.off();   // 모니터 없는 데스크탑의 둘째 화면만 남지 않게: 폰은 원래 화면으로
            releasePresentation();
            tellMonitorProblem(R.string.monitor_unplugged);
        }
        show.changed(m, presentation != null);
    };

    /**
     * 모니터의 도는 주사율이 바뀌었을 수 있다: 게스트(데스크탑 KWin)에 알린 주사율이 따라가게 한다 (F-26·F-39).
     * 경주로 120Hz 에 붙은 모니터는 박자를 잰 뒤에야 120 이 된다 (그 전에는 모드의 60). GuiLink 가 같은 값은 거르고, Surface 를 넘긴 뒤에만 보낸다
     */
    private final Runnable refreshObserver = () -> {
        gui.monitorRefresh((float) io.github.gjaku1031.pocketop.pacesetter.ActualRefreshFeed.of(this).hz());   // 설정의 주사율 줄은 폰 화면 상태 모으기가 따로 듣는다
    };

    /** 컴포지터(:wayland)에 기준 화면이 모니터인지 알린다. GuiLink 가 같은 값은 거른다 */
    private void tellPacesetter() {
        gui.pacesetterMonitor(monitor.monitor().onPacesetter());
    }

    /**
     * 입력 장치가 떨어짐 (F-40): 그 장치로 문라이트 PC 에 눌러 둔 키만 뗀다. BT 키보드가 떨어지는 사이 눌려 있던 키의 뗌이
     * 오지 않으면 PC 에 그 키가 눌린 채 남는다. 다른 장치의 키는 그대로 (BT 마우스가 다시 붙어도 누르고 있던 Ctrl 이 떨어지지 않게).
     * 붙음은 로그만, 바뀜(배터리 등)은 보지 않는다: 키의 뗌과 무관하고 잦다
     */
    private final android.hardware.input.InputManager.InputDeviceListener inputDevices = new android.hardware.input.InputManager.InputDeviceListener() {
        @Override public void onInputDeviceAdded(int id) { Log.i(TAG, "입력 장치 " + id + " 붙음"); }
        @Override public void onInputDeviceRemoved(int id) {
            int lifted = session.moonlight().input().inputDeviceRemoved(id);
            Log.i(TAG, "입력 장치 " + id + " 떨어짐" + (lifted > 0 ? ": 그 장치로 문라이트 PC 에 눌린 키 " + lifted + "개를 뗌" : ""));
        }
        @Override public void onInputDeviceChanged(int id) { }
    };

    @Override
    protected void onDestroy() {
        if (isFinishing()) SIDE.closed();
        phoneOutput.close();
        darkCover.detach();
        mouse.stopCircle("Activity 끝");   // 디버그 원 그리기의 박자가 사라진 화면에 남지 않게
        pocketop.detachDebug(debug);   // 이미 미뤄 둔 명령이 사라진 폰 화면을 부르지 않게 ('폰 화면 없음')
        show.cancel();
        monitor.monitor().unlisten(monitorObserver);
        FRONT.unwatch(frontWatcher);
        main.removeCallbacks(focusLook);
        getSystemService(android.hardware.input.InputManager.class).unregisterInputDeviceListener(inputDevices);
        keyboardLayouts.stop();
        io.github.gjaku1031.pocketop.pacesetter.ActualRefreshFeed.of(this).unlisten(refreshObserver);
        phoneTerminal.destroy();   // 폰 뷰를 터미널에서 떼고 창 설정만 되돌린다
        // 스트림 듣기를 먼저 뗀다: 아래 모니터 화면 닫기가 Surface 를 돌려주며 스트림이 알리는데, 사라지는 화면을 고칠 일이 없다
        session.moonlight().clearListener(streamListener);
        shellInput.unwatchNotice(clipAway);
        clips.stop();
        releasePresentation();
        shellInput.detach(shellReceiver);   // 새 Activity 가 먼저 붙었으면 그대로 둔다
        // 세션은 끝내지 않는다: 떨어진다고만 알린다. 문라이트 스트림도 그대로 이어진다 (Surface 는 위에서 이미 돌려줬다)
        session.apps().detach(appScreen);
        session.detach(this);
        io.github.gjaku1031.pocketop.screen.ScreenFeatures.get(this).detach(this);
        io.github.gjaku1031.pocketop.settings.SettingEffects.of(this).detach(settingScreen);
        io.github.gjaku1031.pocketop.guest.UbuntuSetup.get(this).clearGuestUsers(guestUsers);
        super.onDestroy();
    }

    // ================= 폰 UI =================
    void buildPhoneUi() {
        colors = chosenColors();
        io.github.gjaku1031.pocketop.ui.TileGrid.wear(colors);
        pocketop = new PhoneScreen(this, session, iconTypeface());
        root = new android.widget.FrameLayout(this);
        root.addView(pocketop.root);
        root.setFocusable(true);
        root.setFocusableInTouchMode(true);
        // 포커스를 쥔 root 위에 안드로이드 기본 포커스 강조(반투명 흰 막)가 폰 화면 전체에 덮여 남색이 회색으로 보였다 (F-49)
        root.setDefaultFocusHighlightEnabled(false);
        root.setOnCapturedPointerListener((v, ev) -> { mouse.onCapturedEvent(ev); return true; });
        showPocketop();
        pocketop.showStartPage();
    }

    /** 폰 화면에 폰 화면을 보인다 (처음, 폰 터미널을 닫을 때) */
    public void showPocketop() { setContentView(root); }

    /** @return 지금 폰 화면의 색 (설정의 배경색에 맞춘 것) */
    public io.github.gjaku1031.pocketop.ui.PocketopColors colors() { return colors; }

    /** 설정에 저장된 배경색에 맞춘 색 */
    private io.github.gjaku1031.pocketop.ui.PocketopColors chosenColors() {
        return io.github.gjaku1031.pocketop.ui.PocketopColors.of(io.github.gjaku1031.pocketop.ui.Palette.pocketop(settings.getString(PocketopSettings.PHONE_COLOR)));
    }

    /**
     * 설정의 배경색이 지금 폰 화면과 다르면 바꾼다. 색은 뷰를 만들 때 정해지므로 폰 화면을 새로 세운다.
     * 포커스와 잡은 포인터는 바깥의 root 가 쥐고 있어 키보드·마우스 잡기가 풀리지 않는다
     */
    private void dress() {
        io.github.gjaku1031.pocketop.ui.PocketopColors now = chosenColors(), was = colors;
        if (now.equals(was)) return;
        colors = now;
        io.github.gjaku1031.pocketop.ui.TileGrid.wear(now);
        if (now.sameButBackground(was)) { pocketop.paint(); return; }
        PhoneScreen old = pocketop;
        old.detachDebug(debug);
        pocketop = new PhoneScreen(this, session, iconTypeface());
        root.removeAllViews();
        root.addView(pocketop.root);
        pocketop.succeed(old);
        pocketop.attachDebug(debug);
        recapture();
        Log.i(TAG, "폰 화면을 새 모습으로 다시 세움");
    }

    /** 폰 전체화면 (상태·내비게이션 바 숨김, 스와이프하면 잠깐 보임) */
    void immersive() {
        getWindow().setDecorFitsSystemWindows(false);
        android.view.WindowInsetsController c = getWindow().getInsetsController();
        if (c != null) {
            c.hide(android.view.WindowInsets.Type.systemBars());
            c.setSystemBarsBehavior(android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        }
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        getWindow().setAttributes(lp);
    }

    /**
     * 모니터 앱을 바꾼다 (폰 타일·문라이트 페이지·명령 desktop open·stream open). 바꾸는 일은 모니터 앱 module ({@link MonitorApps#open}).
     *
     * @param app 모니터에 띄울 앱
     */
    public void openApp(MonitorApp app) {
        session.apps().open(app);
        // 여러 번 실패해 그만둔 뒤에도 사람이 다시 열면 다시 해 본다
        if (io.github.gjaku1031.pocketop.screen.monitor.PhoneSide.leads() && presentation == null) { showRetries = 0; showOnExternal(); }
    }

    /**
     * 모니터 상태 글이 바뀌었을 수 있다 (모니터를 띄울 때마다): 폰 화면 상태 모으기에 알린다. 모니터 상태 창·설정의 모니터 묶음의
     * '상태' 줄이 그 값으로 그린다. problem = 지금 상태 글, 모니터에 띄웠으면 0
     */
    private void tellMonitorProblem(@androidx.annotation.StringRes int problem) {
        monitorProblem = problem;
        if (pocketop != null) pocketop.gather.monitorProblem(problem == 0 ? null : Texts.get(problem));
    }

    /** 모니터 화면이 없는 까닭의 글. 떠 있으면 0 */
    private int monitorProblem;

    /**
     * 모니터 화면이 떠 있지 않은 까닭. 명령이 화면 없이 "열림" 이라고 답하지 않게 묻는다.
     *
     * @return 까닭의 {@code R.string}. 떠 있거나 이 판이 가리지 않으면 0
     */
    @androidx.annotation.StringRes public int monitorProblem() { return presentation != null || !io.github.gjaku1031.pocketop.screen.monitor.PhoneSide.leads() ? 0 : monitorProblem != 0 ? monitorProblem : R.string.monitor_not_found; }

    // ================= 기능 =================
    /**
     * 설정의 터미널 글꼴. 못 읽으면 내장 OpenMono Nerd (opencode 가 권하는 글꼴). 내장 글꼴만 굵게·기울임 글꼴이 따로 있다 (customFont = false).
     */
    Typeface loadTypeface() {
        String f = settings.getString(PocketopSettings.TERM_FONT);
        io.github.gjaku1031.pocketop.ui.FontChoice choice = io.github.gjaku1031.pocketop.ui.FontChoice.of(f);   // 아이콘 글꼴은 여기와 무관 (iconTypeface)
        Typeface t = null;
        switch (choice.terminal()) {
            case D2CODING: t = Fonts.terminalAsset(choice.terminalAsset()); break;
            case MONO: t = Typeface.MONOSPACE; break;
            default: break;   // OPENMONO: 아래 내장 글꼴 (굵게·기울임 글꼴이 따로 있다)
        }
        customFont = t != null;
        if (t == null && !"openmono".equals(f)) Log.w(TAG, "터미널 글꼴 '" + f + "' 을 읽지 못해 OpenMono 로");
        return customFont ? t : Fonts.terminal(Fonts.TermStyle.REGULAR);
    }

    /** 글꼴 설정이 바뀜: 다시 읽어 살아 있는 터미널 모두에 */
    void reloadFonts() {
        termTypeface = loadTypeface();
        styleFaces = null;
        applyToLocal(b -> { if (b instanceof GhosttyBackend) configure((GhosttyBackend) b); });
    }

    /** 폰 터미널 글자 크기 설정이 바뀜 (pocketop settings set phoneTextSize, Ctrl + / − / 0): 살아 있는 폰 터미널에 */
    void applyPhoneTextSize() {
        int px = settings.phoneTextSize();
        applyToLocal(b -> b.setTextSize(px));
    }

    /** 살아 있는 폰 터미널(로컬 터미널)에 설정을 바로 */
    private void applyToLocal(java.util.function.Consumer<TerminalBackend> f) {
        if (session.local() != null) f.accept(session.local());
    }

    // ================= 설정 / 엔진 =================
    /** 터미널 엔진은 Ghostty 하나만 (Termux 엔진은 입력을 가로채는 문제가 있어 선택지에서 뺌) */
    @Override public TerminalBackend newLocalTerminal() {
        GhosttyBackend b = new GhosttyBackend(this, settings.phoneTextSize());
        configure(b);
        Log.i(TAG, "로컬 터미널 새로 만듦 (ghostty)");
        return b;
    }

    // ================= 게스트 브라우저에 주소 열기 (BrowserOpen.Port, ADR-0031 결정 7) =================
    @Override public boolean moonlightShown() { return session.apps().streamSurface(); }
    @Override public void showBrowser(String url) { gui.showBrowser(url); }
    @Override public void showDesktop() { session.apps().showDesktop(); }
    @Override public void notice(io.github.gjaku1031.pocketop.web.BrowserOpen.Notice kind, String text) {
        toast(kind == io.github.gjaku1031.pocketop.web.BrowserOpen.Notice.FAILED ? PhoneHeadline.Toast.WARN : PhoneHeadline.Toast.INFO, text);
    }

    private Typeface[] styleFaces;
    /** 터미널 글자 획 덧그리기 px. 기본 0.4 (사용자가 0·0.4·0.7 캡처 비교로 고름) */
    private float thicken = 0.4f;

    /** Ghostty 터미널(로컬·원격) 공통 글꼴 */
    void configure(GhosttyBackend b) {
        b.setTypeface(termTypeface);
        b.setThicken(thicken);
        if (!customFont) {
            if (styleFaces == null) {
                styleFaces = new Typeface[]{Fonts.terminal(Fonts.TermStyle.BOLD),
                        Fonts.terminal(Fonts.TermStyle.ITALIC), Fonts.terminal(Fonts.TermStyle.BOLD_ITALIC)};
            }
            b.setStyleTypefaces(styleFaces[0], styleFaces[1], styleFaces[2]);
        }
    }

    /** @return 폰 터미널 글자 (조합 중 글자 포함)의 글꼴: 사용자가 고른 터미널 글꼴 */
    public Typeface termTypeface() { return termTypeface; }

    /**
     * 폰 쪽 아이콘 글꼴: 터미널 글꼴 설정과 무관하게 늘 내장 OpenMono Nerd ({@link io.github.gjaku1031.pocketop.ui.FontChoice}).
     * 예전엔 터미널 글꼴을 그대로 써서 {@code mono} 등을 고르면 타일 아이콘이 빈 네모였고, 글꼴을 바꾼 뒤에도 이미 만든 폰 화면은 옛 글꼴을 쥐었다
     *
     * @return 아이콘 글꼴
     */
    public Typeface iconTypeface() { return Fonts.icons(io.github.gjaku1031.pocketop.ui.FontChoice.ICON_ASSET); }

    /**
     * 머리줄 맨 앞의 잠깐 알림 (수명은 종류대로: 진행 글은 다음 알림까지, 결과·안내·실패·경고는 5초). 로그에도 남긴다.
     *
     * @param kind 알림 종류
     * @param s    보일 글 (사용자 언어)
     */
    public void toast(PhoneHeadline.Toast kind, String s) {
        Log.i(TAG, s);
        session.headline().toast(kind, s);
    }



    /**
     * 모니터 화면을 닫는다: 세션이 다음 Activity 를 붙이기 직전, 모니터가 빠지거나 다시 띄울 때, 이 Activity 가 끝날 때.
     */
    @Override public void releasePresentation() {
        dismissPresentation();
        capture.monitor(false);
    }

    /** 모니터 화면만 닫는다. 바로 다시 띄울 때({@link #showOnExternal})는 입력 잡기 module 에 알리지 않는다: 셸 길이 장치를 놓았다 쥐지 않게 */
    private void dismissPresentation() {
        if (presentation != null) { presentation.dismiss(); presentation = null; }
    }

    /** 한/영 바꾸기 키를 설정·폰 언어에서 */
    void applyHangulToggle() {
        HangulInput.ToggleKey k = HangulInput.ToggleKey.of(settings.getString(PocketopSettings.HANGUL_TOGGLE), java.util.Locale.getDefault().getLanguage());
        HangulInput.setToggleKey(k);
        Log.i(TAG, "한/영 바꾸기 키: " + k);
    }

    /** 색 테마를 설정에서 읽어 터미널 모두에. live 면 살아 있는 터미널도 고친다 */
    void applyLook(boolean live) {
        io.github.gjaku1031.pocketop.terminal.TermLook.set(settings.termTheme());
        if (live) applyToLocal(b -> { if (b instanceof GhosttyBackend) ((GhosttyBackend) b).applyLook(); });
    }

    /**
     * 설정 반영 표({@link io.github.gjaku1031.pocketop.settings.SettingEffects})의 화면 할 일: 이 화면이 떠 있는 동안 표에 붙는다.
     * 설정을 바꾸는 길(명령·폰 타일·디버그)은 모두 표를 거쳐 여기에 닿는다
     */
    private final io.github.gjaku1031.pocketop.settings.SettingEffects.Screen settingScreen = new io.github.gjaku1031.pocketop.settings.SettingEffects.Screen() {
        @Override public void phoneTextSize() { applyPhoneTextSize(); }
        @Override public void cursorScale() { cursor.update(); }
        @Override public void mouseSpeed() { mouse.sensitivity = settings.getFloat(PocketopSettings.MOUSE_SPEED); }
        @Override public void termFont() { reloadFonts(); }
        @Override public void look() { applyLook(true); }
        @Override public void hangulToggle() { applyHangulToggle(); }
        @Override public void pocketopLook() { dress(); }
        @Override public void language() {
            pocketop.relabel();
            phoneTerminal.relabel();
            session.apps().refreshNotice();   // 모니터 안내 글
        }
    };

    @Override public void guiBeforeClick() { guiText.flush(); desktopText.clicked(); }

    /** font 디버그 명령: thicken &lt;px&gt; | (빈 값이면 지금 값) */
    @NotShown("디버그 인텐트의 답")
    String fontDebug(String c) {
        String[] a = c.trim().split("\\s+");
        switch (a[0]) {
            case "thicken":
                if (a.length < 2) return "쓰는 법: thicken <px>";
                thicken = Float.parseFloat(a[1]);
                applyToLocal(b -> { if (b instanceof GhosttyBackend) ((GhosttyBackend) b).setThicken(thicken); });
                break;
            case "": break;
            default: return "모르는 명령: " + a[0] + " (thicken)";
        }
        return "thicken " + thicken;
    }

    private static final io.github.gjaku1031.pocketop.favourite.Shortcut FIND = io.github.gjaku1031.pocketop.favourite.Shortcut.parse("Ctrl+F");

    /** 데스크탑의 글자가 가는 곳 ({@link DesktopText}) */
    private final class DesktopGuest implements DesktopText.Guest {
        @Override public String mark(String name) {
            try { return new String(java.nio.file.Files.readAllBytes(new java.io.File(getFilesDir(), ".wayland-rt/" + name).toPath())); }
            catch (Exception e) { return ""; }
        }
        @Override public void commit(String text) { gui.commit(text); }
        @Override public void preedit(String composing) { gui.preedit(composing); }
        /** Ctrl+F 는 KDE 의 검색칸이 스스로 받는 단축키다 (SearchField 의 focusSequence) */
        @Override public void searchMenu() {
            gui.awaitField();
            desktopApp.strike(FIND, keyboardLayouts.effective());
        }
    }

    /** Pocketop 이 데스크탑을 내린 까닭 (모니터 안내 제목, {@link MonitorNotice}). 백업의 것은 백업 진행 module 이 쥔다 ({@code BackupRunner.Kind.hold}) */
    public static final int REINSTALL_HOLD = R.string.notice_reinstalling;

    /**
     * 데스크탑(우분투 GUI) 끄기 (데스크탑 페이지 타일, 디버그 gui quit, ADR-0031 결정 2): 컴포지터 프로세스째 내린다.
     * 모니터는 '데스크탑 꺼짐' 안내. 데스크탑 타일로 다시 띄운다 ({@link MonitorApps#quitDesktop})
     */
    public void quitDesktop() { session.apps().quitDesktop(); }

    /** 종료 타일: 처음 누를 때 만든다 (기기 쪽이 앱 Context 를 쓴다) */
    private PocketopQuit quit;
    /** 종료 진행 글의 열쇠 */
    private static final String QUIT_PROGRESS = "pocketopquit";

    /**
     * 무선 디버깅 타일: {@code adb_wifi_enabled} 를 확인 없이 뒤집는다. 못 바꾸면 머리줄에 까닭('권한 없음' 등) 짧은 글과
     * 개발자 옵션의 무선 디버깅 화면. 다시 켜지면 연결 순간 경주가 상주를 다시 띄운다 (ConnectRace 의 '무선 디버깅 켜짐'). 메인 스레드.
     * @return 바뀐 뒤 상태 {@link DebugWords#WIRELESS_ON}·{@link DebugWords#WIRELESS_OFF}, 못 바꿨으면 까닭 ({@code WirelessDebugging.set}). 디버그 답
     */
    String toggleWireless() {
        boolean was = io.github.gjaku1031.pocketop.pacesetter.WirelessDebugging.known(this) == io.github.gjaku1031.pocketop.pacesetter.Known.ON;
        io.github.gjaku1031.pocketop.pacesetter.WirelessDebugging.Failure why = io.github.gjaku1031.pocketop.pacesetter.WirelessDebugging.set(this, !was);
        if (why != null) {
            toast(PhoneHeadline.Toast.WARN, why.text());
            Log.i(TAG, "무선 디버깅 타일: 바꾸지 못함 (" + why + ") — 개발자 옵션을 엶");
            try {
                startActivity(io.github.gjaku1031.pocketop.pacesetter.MonitorPacesetter.wirelessDebuggingIntent());
            } catch (android.content.ActivityNotFoundException e) {
                Log.w(TAG, "개발자 옵션을 열지 못함", e);
            }
            return why.text();
        }
        Log.i(TAG, "무선 디버깅 타일: " + (was ? "켜짐 → 꺼짐" : "꺼짐 → 켜짐"));
        return was ? DebugWords.WIRELESS_OFF : DebugWords.WIRELESS_ON;
    }

    /**
     * 종료 타일: 확인 없이 Pocketop 을 통째로 끈다 ({@link PocketopQuit}). 긴 일이 돌면 아무것도 끄지 않고 머리줄에 '… 끝나면 다시 눌러 주세요'.
     * @param wireless 무선 디버깅도 끈다. 디버그 인텐트 {@code gui pocketopquit} 은 false (VM 의 adb 가 끊기지 않게)
     * @return 막은 까닭 (머리줄 글), 시작했으면 null
     */
    public String quitPocketop(boolean wireless) {
        if (quit == null) quit = new PocketopQuit(new AndroidPocketopQuit(this), r -> new Thread(r, "pocketop-quit").start());
        String blocked = quit.press(wireless);
        if (blocked != null) toast(PhoneHeadline.Toast.WARN, blocked);
        else session.headline().progress(QUIT_PROGRESS, Texts.get(R.string.pocketop_quitting));
        return blocked;
    }

    /** @return 데스크탑이 떠 있나 (내려 둔 채가 아니고 컴포지터가 떴다고 알림). 메인 스레드 */
    public boolean desktopOpen() { return session.apps().hold() == null && gui.desktopUp(); }

    /** @return 모니터에서 연 프로그램이 있을 수 있나 (결정 71): 앱이나 우분투를 통째로 내리면 닫힌다. 데스크탑 안의 창 하나하나는 앱이 모른다. 메인 스레드 */
    public boolean monitorOpen() { return desktopOpen(); }

    /** 홈 타일의 아이콘 이미지 (사용자 12-15) */
    private static final int PICK_TILE_ICON = 68;
    private static final int GUIDE = 70, PICK_BACKUP = 71, PICK_RESTORE = 72;
    private static final String TILE_ICON_FOR = "tileIconFor";
    /** 갤러리에서 고르는 그림이 아이콘이 될 홈 타일의 id. 갤러리가 떠 있는 동안 앱이 죽어도 남는다 ({@link #onSaveInstanceState}) */
    private String tileIconFor;

    /**
     * 홈 타일의 아이콘 이미지를 갤러리에서 고른다 (사용자 12-15): 안드로이드의 사진 선택기로, 없는 폰이면 파일 창으로. 파일 창은 앞서 쓴
     * 폴더로 열려서 사진이 하나도 없을 수 있다. 둘 다 권한이 필요 없다. GIF·움직이는 WebP 도 고를 수 있다.
     *
     * @param tile 아이콘을 바꿀 타일의 이름 (고르는 동안 화면이 다시 만들어져도 남긴다)
     */
    public void pickTileIcon(String tile) {
        tileIconFor = tile;
        pickImage(PICK_TILE_ICON);
    }

    @android.annotation.SuppressLint({"InlinedApi", "NewApi"})   // 판을 보지 않고 띄워 본다: 안드로이드 11·12 에도 시스템 업데이트로 들어온 폰이 있다
    private void pickImage(int request) {
        try {
            startActivityForResult(new Intent(android.provider.MediaStore.ACTION_PICK_IMAGES).setType("image/*"), request);
            return;
        } catch (android.content.ActivityNotFoundException e) {
            Log.i(TAG, "사진 선택기가 없어 파일 창으로 고른다");
        }
        openPicker(new Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), request);
    }

    @Override protected void onSaveInstanceState(Bundle b) {
        super.onSaveInstanceState(b);
        b.putString(TILE_ICON_FOR, tileIconFor);
    }

    /**
     * 설치 가이드를 마치지 않았으면 이어서 띄운다.
     *
     * @return 띄웠으면 true
     */
    public boolean openGuide() {
        if (!io.github.gjaku1031.pocketop.setup.Guide.of(this).pending()) return false;
        showGuide();
        return true;
    }

    /** 설치 가이드. 마친 사람에게는 처음부터 다시 보인다 */
    public void showGuide() { startActivityForResult(new Intent(this, GuideActivity.class), GUIDE); }

    /**
     * 백업 파일을 시스템 파일 창에서 고른다: 만들 자리나 복원할 파일.
     *
     * @param restore true 면 복원할 파일을 열고, false 면 만들 자리를 고른다
     */
    public void pickBackup(boolean restore) {
        Intent i = new Intent(restore ? Intent.ACTION_OPEN_DOCUMENT : Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType(restore ? "*/*" : "application/octet-stream");   // .pocketopbak 은 시스템이 모르는 종류라 열 때는 거르지 않는다
        if (!restore) i.putExtra(Intent.EXTRA_TITLE, io.github.gjaku1031.pocketop.backup.Backup.newName());
        openPicker(i, restore ? PICK_RESTORE : PICK_BACKUP);
    }

    private void openPicker(Intent i, int request) {
        try {
            startActivityForResult(i, request);
        } catch (android.content.ActivityNotFoundException e) {
            Log.w(TAG, "시스템 파일 창이 없음", e);
            toast(PhoneHeadline.Toast.WARN, Texts.get(R.string.backup_no_picker));
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        android.net.Uri u = data == null ? null : data.getData();
        if (request == PICK_TILE_ICON) {
            if (result == RESULT_OK && u != null && tileIconFor != null) pocketop.pickedTileIcon(tileIconFor, u);
            tileIconFor = null;
            return;
        }
        if (request == GUIDE) {
            if (result == GuideActivity.RESULT_RESTORE) pocketop.restoreFromGuide();
            return;
        }
        if (request == PICK_RESTORE && (result != RESULT_OK || u == null)) openGuide();   // 파일을 고르지 않고 돌아왔다
        if (result != RESULT_OK || u == null || request != PICK_BACKUP && request != PICK_RESTORE) return;
        try {
            // 고른 권한은 이 화면이 사라지면 없어진다: 몇 분 걸리는 일과 종료 때로 미룬 일, 마지막 백업이 아직 있는지 보는 일까지 남게
            getContentResolver().takePersistableUriPermission(u, request == PICK_RESTORE ? Intent.FLAG_GRANT_READ_URI_PERMISSION
                    : Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        } catch (SecurityException e) {
            Log.w(TAG, "고른 파일의 권한을 오래 쥐지 못함", e);
        }
        pocketop.picked(request == PICK_RESTORE, u);
    }

    /** 다시 설치 동안 데스크탑을 내린다: 모니터는 그 까닭의 안내. 메인 스레드. 짝은 {@link #releaseDesktop} ({@link MonitorApps#hold}) */
    void holdDesktop(int why) { session.apps().hold(why, null); }

    /** {@link #holdDesktop} 이 끝남: 그 까닭으로 내린 채면 풀고 데스크탑을 다시 띄운다. 메인 스레드 */
    void releaseDesktop(int why) { session.apps().release(why); }

    /** 소리 출력 (데스크탑 등 우분투 GUI 앱과 문라이트 스트림): "auto" 또는 장치 키 */
    public String audioTarget = io.github.gjaku1031.pocketop.gui.AudioOut.AUTO;
    /**
     * 소리 출력을 바꾼다: 저장하고 컴포지터에 알리고 폰 화면의 표시도 고친다.
     *
     * @param t {@link io.github.gjaku1031.pocketop.gui.AudioOut#AUTO} 또는 장치 키
     */
    public void setAudioTarget(String t) {
        audioTarget = t;
        prefs.edit().putString(io.github.gjaku1031.pocketop.gui.AudioOut.PREF_TARGET, t).apply();
        gui.audioTarget(t);
        if (pocketop != null) pocketop.gather.audioTargetChanged();
    }

    /** 한/영이 바뀌었다 (바꾸는 길은 hangul.setHangul 하나): 폰 터미널 키를 갱신 */
    private void onHangulChanged(boolean on) { phoneTerminal.onHangulChanged(); }

    /** 키의 수식키 상태 → 스트림 PC 에 함께 보내는 비트 */
    private static int streamModifiers(KeyStroke s) {
        return (s.shift() ? io.github.gjaku1031.pocketop.moonlight.StreamInput.MOD_SHIFT : 0)
                | (s.ctrl() ? io.github.gjaku1031.pocketop.moonlight.StreamInput.MOD_CTRL : 0)
                | (s.alt() ? io.github.gjaku1031.pocketop.moonlight.StreamInput.MOD_ALT : 0)
                | (s.meta() ? io.github.gjaku1031.pocketop.moonlight.StreamInput.MOD_META : 0);
    }

    /** 오른쪽 칸 시계·패널 목록은 보일 때만 갱신한다 */
    @Override
    protected void onStart() {
        super.onStart();
        if (pocketop != null) pocketop.start();
        notices.system.visible(true);
        modal.start();
    }

    @Override
    protected void onStop() {
        if (pocketop != null) pocketop.stop();
        modal.stop();
        notices.system.visible(false);
        super.onStop();
    }

    @Override
    protected void onPause() {
        resumed = false;
        capture.paused();
        darkCover.front(false);
        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        main.post(() -> { if (resumed) lookWhere(); });   // 맨 앞이 됐다는 부름(onTopResumedActivityChanged)은 onResume 다음에 온다
        // 포그라운드 서비스를 Pocketop 이 보이는 지금 다시 걸어 둔다: 안드로이드는 서비스가 startForeground 를 부른 때 앱이 보였는지로
        // 카메라·마이크(while-in-use 권한)를 줄지 정하고, 두 번째부터의 startForeground 에서 다시 본다. 부팅·감시 작업이 뒤에서 띄운
        // 서비스도 이렇게 한 번 보인 뒤에는 폰 화면이 꺼져도 카메라·마이크가 산다.
        PocketopService.refreshForeground(this);
        // 그새 우분투가 깔렸을 수 있다 (adb·명령줄): 새로 깔렸으면 로컬 셸을 그 게스트로, 타일의 설치 상태도 다시
        session.syncGuest();
        // 안드로이드 설정에서 물리 키보드 배열을 바꾸고 돌아왔을 수 있다. 폰 화면이 값을 모으기 전에 읽는다
        keyboardLayouts.look(KeyboardLayoutWatch.Why.RESUMED);
        if (pocketop != null) pocketop.gather.resumed();
        // 키 잡기·풀린 포인터 캡처를 다시 (창 포커스가 그대로면 onWindowFocusChanged 가 오지 않는다, F-19)
        capture.resumed();
        darkCover.front(hasWindowFocus());
        main.postDelayed(this::tellUnconfirmed, 1_000);
    }

    /** 확인 안 된 기기면 처음 한 번 머리줄에 한 줄. 권한 마법사나 폰 모달에 가렸으면 다음에 보일 때 */
    private void tellUnconfirmed() {
        if (!hasWindowFocus() || !io.github.gjaku1031.pocketop.capability.Capabilities.of(this).tellUnconfirmed()) return;
        toast(PhoneHeadline.Toast.INFO, io.github.gjaku1031.pocketop.text.Texts.get(R.string.capability_unconfirmed_line));
    }

    /** 폰 화면을 만진 뒤: 포커스가 다른 뷰로 가면 잡은 마우스 이벤트가 그 뷰로 가서 사라진다 → root 로 되돌린다 */
    public void recapture() { capture.touched(); }

    /**
     * 잡은 마우스의 사건을 받은 뷰가 없으면 여기서 버린다 (F-162): 안드로이드 14 까지는 남은 이동을 화살표 키로, 버튼을
     * 가운데 키로 바꿔 넣어 폰 터미널의 셸이나 모니터 앱에 글자로 들어간다. 마우스를 놓으라고 한 뒤 늦게 온 사건도 여기로 온다
     */
    @Override
    public boolean onTrackballEvent(android.view.MotionEvent e) {
        return e.isFromSource(android.view.InputDevice.SOURCE_MOUSE_RELATIVE) || super.onTrackballEvent(e);
    }

    void requestCapture() {
        root.post(() -> { root.requestFocus(); unbufferMouse(); root.requestPointerCapture(); });
    }

    /**
     * 잡은 마우스의 이동을 폰 박자에 묶지 않고 오는 대로 받게 청한다.
     * <p>
     * 안드로이드는 이동 사건을 모아 두었다가 다음 박자(Choreographer)에 한 번에 넘기고, 그 박자의 5ms 안쪽에 온 것은 그다음
     * 박자로 미룬다 (터치를 박자에 맞춰 고르게 하려는 것). 폰 60Hz 면 마우스 이동이 평균 13ms, 길게는 22ms 를 기다린 뒤에야
     * Pocketop 에 온다. 커서는 박자와 무관하게 옮길 수 있으므로(커서 레이어의 자리 트랜잭션) 기다릴 까닭이 없다. 상류 문라이트도
     * 같은 까닭으로 같은 청을 한다 (moonlight-android Game.java).
     * <p>
     * 잡은 마우스의 출처는 SOURCE_MOUSE_RELATIVE 로 트랙볼 클래스다. 터치(포인터 클래스)는 그대로 모아 받는다: 폰 화면의 스크롤.
     * 포인터 클래스가 아닌 청은 포커스를 쥔 뷰의 것만 창까지 올라간다 (ViewGroup.onDescendantUnbufferedRequested). 그래서
     * root 로 포커스를 되돌릴 때마다 다시 청하고, 같은 값이면 무시되므로 한 번 비웠다가 건다
     */
    private void unbufferMouse() {
        if (root == null) return;
        root.requestUnbufferedDispatch(android.view.InputDevice.SOURCE_CLASS_NONE);
        if (mouseUnbuffered) root.requestUnbufferedDispatch(android.view.InputDevice.SOURCE_CLASS_TRACKBALL);
    }

    /** 디버그 {@code debug mouse unbuffered on|off}. 답 */
    @NotShown("디버그 인텐트의 답")
    String setMouseUnbuffered(boolean on) {
        mouseUnbuffered = on;
        unbufferMouse();
        return on ? "잡은 마우스를 오는 대로 받음 (박자에 묶지 않음)" : "잡은 마우스를 폰 박자에 모아 받음 (안드로이드 기본)";
    }

    /** 표시 시각을 받는 쪽. 안드로이드 13 미만이면 null */
    MouseLagProbe lagProbe() { return lagProbe; }

    /** 디버그 {@code debug mouse probe stats|sparse|swap}: 마우스 지연 재기가 커서 레이어의 표시 시각을 받는 길. 답 */
    @NotShown("디버그 인텐트의 답")
    String setMouseProbe(String way) {
        if (!io.github.gjaku1031.pocketop.capability.Api.android13() || lagProbe == null) return "실패: 안드로이드 13 부터 잴 수 있음";
        return lagProbe.probe(way.equals("swap") ? MouseLagProbe.Way.SWAP : way.equals("sparse") ? MouseLagProbe.Way.SPARSE : MouseLagProbe.Way.STATS);
    }

    /**
     * 디버그 {@code debug mouse lag [초] [기다림초]}: 기다린 뒤 그동안의 마우스 이동마다 사건→받음→내보냄→모니터 표시를
     * 적는다. 끝나면 답 줄 {@code mouse lag 끝: …} 과 files/mouse-lag.tsv (tools/debug/mouse-lag.sh). 답
     */
    @NotShown("디버그 인텐트의 답")
    String startMouseLag(int seconds, int waitSeconds) {
        if (!io.github.gjaku1031.pocketop.capability.Api.android13() || lagProbe == null) return "실패: 안드로이드 13 부터 잴 수 있음";
        if (waitSeconds > 0) {
            // 조건(모니터 앱·커서가 가는 길)은 재기 시작할 때의 것을 적는다
            main.postDelayed(() -> Log.i(TAG, "mouse lag 시작: " + startMouseLag(seconds, 0)), waitSeconds * 1000L);
            return waitSeconds + "초 뒤부터 " + seconds + "초 잼 — 시작하면 'mouse lag 시작' 줄, 끝나면 'mouse lag 끝' 줄과 files/" + MouseLagProbe.FILE;
        }
        if (presentation == null) return "실패: 모니터 화면 없음";
        boolean onLayer = cursor.update();
        Display phone = getDisplay();
        String conditions = "모니터 앱 " + session.monitorApp().id
                + " | 커서 " + (onLayer ? "커서 레이어" : "오버레이(모니터 창)")
                + " | 박자에 묶지 않고 받기 " + (mouseUnbuffered ? "on" : "off")
                + " | 마우스 잡기 " + (capture.mouse() ? "on" : "off")
                + " | 표시 시각 " + lagProbe.method()
                // 모니터 주사율은 실제로 도는 것 (F-39: 연결 순간 경주로 120Hz 에 붙어도 DisplayManager 의 모드는 60). 모드 값은 괄호에
                + String.format(java.util.Locale.US, " | 폰 화면 %.2fHz | 모니터 %.2fHz %dx%d (모드 %.0fHz) | 감도 %.2f",
                        phone == null ? 0f : phone.getRefreshRate(), presentation.actualRefresh(), viewWidth(), viewHeight(),
                        io.github.gjaku1031.pocketop.pacesetter.ActualRefreshFeed.of(this).modeHz(), mouse.sensitivity);
        lagProbe.start(seconds, conditions, line -> Log.i(TAG, "mouse lag 끝: " + line));
        return seconds + "초 재기 시작 (" + conditions + ") — 끝나면 'mouse lag 끝' 줄과 files/" + MouseLagProbe.FILE;
    }

    /** 다른 앱이 앞인데 키보드·마우스는 모니터에 남아 있다: 그 앱에서 복사한 글을 돌아오기 전에 받는다. 포커스와 셸 입력 길이 바뀔 때마다 */
    private final Runnable clipAway = () -> clips.away(!hasWindowFocus() && shellInput.alongside());

    @Override
    public void onPointerCaptureChanged(boolean has) {
        super.onPointerCaptureChanged(has);
        if (has && presentation != null) presentation.pointerCaptured();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        capture.focus(hasFocus);
        darkCover.front(hasFocus);
        if (presentation != null) presentation.modal.focusChanged();
        clipAway.run();
        if (hasFocus) { immersive(); clips.focused(); }   // 안드로이드 10+: 뒤에 있는 동안 바뀐 클립보드는 포커스를 얻어야 읽힌다
    }

    /** 사람이 폰을 쓰는 중이다 (폰 키보드의 글은 이 창에 터치도 키도 오지 않는다): 폰 화면 저절로 끄기를 다시 센다 */
    public void phoneUsed() { darkCover.touched(); }

    /** 폰 화면에 닿은 손가락: 저절로 끄기를 다시 센다 */
    @Override
    public boolean dispatchTouchEvent(android.view.MotionEvent e) {
        darkCover.touched();
        return super.dispatchTouchEvent(e);
    }

    // ================= 키 입력 =================
    /** 안드로이드가 준 키: 값으로 옮겨 {@link #keyIn} 에 넣고, KeyEvent 가 있어야 보낼 수 있는 두 갈래만 여기서 보낸다 */
    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        darkCover.key(e);
        KeyRoute.Kind left = keyIn(KeyStroke.of(e), false);
        if (left == null) return true;
        if (left == KeyRoute.Kind.PHONE_TERMINAL) darkCover.touched();
        return left == KeyRoute.Kind.SYSTEM ? super.dispatchKeyEvent(e) : phoneTerminal.key(e);
    }

    /**
     * 키 하나 (값으로). 어디로 보낼지는 입력 잡기 module 이 {@link KeyRoute} 로 정하고(순서 = 규칙, 잡기 토글·문라이트 Q·K 도 거기서),
     * 여기는 보내기만 한다. KeyEvent 를 모른다: 어느 길로 읽은 키든 같은 값이면 같은 결과다.
     * @param s        키 하나
     * @param injected 명령({@code input key}·{@code input combo})이 넣은 키: 막힌 갈래면 {@link KeyRoute.Kind#REFUSED} 로 버린다
     * @return 다 보냈으면 null. KeyEvent 가 있어야 보낼 수 있는 갈래({@code SYSTEM}·{@code PHONE_TERMINAL})면 그 갈래: 부른 쪽이 보낸다.
     *         넣은 키를 버렸으면 {@code REFUSED} (까닭은 {@link #injectDropped})
     */
    KeyRoute.Kind keyIn(KeyStroke s, boolean injected) {
        int k = s.code();
        boolean down = s.down();
        // 맨 앞: Cmd 조합이 이 Activity 까지 왔는지 (폰 관문이 읽음. 아래 라우팅 결과 줄과 짝)
        if (s.meta() && down && !s.modifier()) Log.i(KEY_TAG, "키 받음 " + KeyEvent.keyCodeToString(k));
        HangulInput.Key hk = HangulKeys.of(s, false, false);
        KeyRoute.Input in = new KeyRoute.Input();
        in.key = k;
        in.action = s.action();
        in.repeat = s.repeat();
        in.ctrl = s.ctrl(); in.alt = s.alt(); in.shift = s.shift(); in.meta = s.meta();
        in.virtualKeyboard = s.virtualKeyboard();
        in.modifierKey = s.modifier();
        in.mouseSource = s.mouseSource();
        in.hangulToggle = hk.isToggle();
        in.injected = injected;
        KeyRoute.Route r = capture.route(in);
        // Cmd 조합·F2 는 어디로 갔는지 info 로 남긴다: 폰 관문(tools/phone-gate)이 ⌘ 조합이 데스크탑(GUI)·PC(STREAM)까지
        // 갔는지 (아니면 CONSUME·SYSTEM 으로 샜는지) 이 줄로 본다. Ctrl 조합은 잦아 debug 그대로
        if (down && (in.meta || k == KeyEvent.KEYCODE_F2)) Log.i(KEY_TAG, "키 " + KeyEvent.keyCodeToString(k) + " meta=" + in.meta + " shift=" + in.shift + " → " + r);
        else if (down && in.ctrl) Log.d(TAG, "key " + KeyEvent.keyCodeToString(k) + " ctrl=" + in.ctrl + " meta=" + in.meta + " → " + r);
        switch (r.kind) {
            case SYSTEM:
            case PHONE_TERMINAL:
                return r.kind;
            case PHONE_BACK: if (!phoneOutput.back() && pocketop != null) pocketop.onBackKey(); return null;
            // 명령이 넣은 키가 막힌 갈래로 가려 했다 (KeyRoute 가 정한다, KeyRouteTest)
            case REFUSED:
                if (down) injectDropped = r.refused == KeyRoute.Kind.MONITOR_MODAL ? R.string.cmd_input_modal_open
                        : r.refused == KeyRoute.Kind.SYSTEM || r.refused == KeyRoute.Kind.PHONE_BACK ? R.string.cmd_input_system_key : R.string.cmd_input_no_stream;
                return KeyRoute.Kind.REFUSED;
            // 앱 몫의 갈래는 그 앱의 adapter 가 보낸다 (데스크탑 = 컴포지터, 문라이트 = 스트림 PC)
            case GUI:
            case STREAM:
            case STREAM_HANGUL:
                session.apps().key(r.kind, new MonitorApps.Key(k, s.scan(), s.device(), down, s.up(), s.repeat(), streamModifiers(s),
                        s.eventTime(), System.nanoTime(), hk));
                return null;
            case TEXT_SIZE: phoneTerminal.resizeText(r.textDelta); return null;   // 폰 터미널이 열려 있을 때만 온다
            // 모니터 모달: 답인지는 모달이 정하고, 아닌 키도 여기서 먹는다 (게스트와 스트림 PC 로 가지 않는다)
            case MONITOR_MODAL:
                if (down && presentation != null)
                    presentation.modal.key(k, !(in.ctrl || in.alt || in.shift || in.meta), s.repeat() == 0, s.eventTime());
                return null;
            // 먹기만 한다. 잡기 토글·문라이트 K·Q 는 입력 잡기 module 이 이미 했다
            default: return null;
        }
    }

    /** 넣는 중에 넣지 않은 까닭 (마지막 것, 글의 번호, 없으면 0). 메인 스레드만 */
    @androidx.annotation.StringRes private int injectDropped;

    /**
     * 명령 {@code input key}·{@code input combo} 의 기본 길 (ADR-0070 결정 4): 바깥 키보드의 키와 같은 값({@link KeyStroke})을 {@link #keyIn} 에 넣어
     * 한글 조합·키 갈래·단축키를 그대로 탄다. 차례로 누르고 조금 뒤 거꾸로 뗀다. 게임 스트리밍 PC·모니터 모달·안드로이드(시스템 키)로 가는 갈래는 넣지 않는다.
     * 메인 스레드에서 부른다.
     * @param codes 안드로이드 키코드들 (누르는 차례)
     * @param scans 그 키의 스캔코드들 (리눅스 evdev 번호, 없으면 0)
     * @return 넣지 않은 키가 있으면 그 까닭 (글의 번호: 부른 쪽이 제 언어로 꺼낸다, 결정 128), 다 넣었으면 0
     */
    @androidx.annotation.StringRes
    public int injectKeys(int[] codes, int[] scans) {
        injectDropped = 0;
        boolean[] mods = new boolean[4];
        for (int i = 0; i < codes.length; i++) stroke(codes[i], scans[i], true, mods);
        int why = injectDropped;
        // 뗌은 조금 뒤에: 같은 차례에 누르고 떼면 받는 쪽(컴포지터·한글 조합)이 한 사건으로 보고 키를 놓칠 수 있다
        main.postDelayed(() -> { for (int i = codes.length - 1; i >= 0; i--) stroke(codes[i], scans[i], false, mods); }, 60);
        return why;
    }

    /** 넣는 키 하나. mods = shift·ctrl·alt·meta 를 쥐고 있는지 (누르고 떼며 바꾼다) */
    private void stroke(int code, int scan, boolean down, boolean[] mods) {
        int m = code == KeyEvent.KEYCODE_SHIFT_LEFT || code == KeyEvent.KEYCODE_SHIFT_RIGHT ? 0
                : code == KeyEvent.KEYCODE_CTRL_LEFT || code == KeyEvent.KEYCODE_CTRL_RIGHT ? 1
                : code == KeyEvent.KEYCODE_ALT_LEFT || code == KeyEvent.KEYCODE_ALT_RIGHT ? 2
                : code == KeyEvent.KEYCODE_META_LEFT || code == KeyEvent.KEYCODE_META_RIGHT ? 3 : -1;
        if (m >= 0) mods[m] = down;
        long now = android.os.SystemClock.uptimeMillis();
        KeyStroke s = new KeyStroke(code, scan, KeyStroke.VIRTUAL_KEYBOARD, down ? KeyEvent.ACTION_DOWN : KeyEvent.ACTION_UP, 0,
                mods[0], mods[1], mods[2], mods[3], KeyEvent.isModifierKey(code), false, now);
        KeyRoute.Kind left = keyIn(s, true);
        if (left == KeyRoute.Kind.PHONE_TERMINAL) {
            int meta = (mods[0] ? KeyEvent.META_SHIFT_ON : 0) | (mods[1] ? KeyEvent.META_CTRL_ON : 0) | (mods[2] ? KeyEvent.META_ALT_ON : 0) | (mods[3] ? KeyEvent.META_META_ON : 0);
            phoneTerminal.key(new KeyEvent(now, now, s.action(), code, 0, meta, KeyStroke.VIRTUAL_KEYBOARD, scan, 0, android.view.InputDevice.SOURCE_KEYBOARD));
        }
    }

    /**
     * 명령 {@code input click}·{@code input move}: 앱의 마우스 입구로 커서를 (x, y) 에 옮기고, 버튼이 있으면 누르고 조금 뒤 뗀다. 메인 스레드에서 부른다.
     * 모니터 모달이 떠 있거나 게임 스트리밍 중이면 누르지 않는다 (Pocketop 의 창에 답하거나 다른 컴퓨터를 누르지 않게).
     * @param x    모니터 가로 픽셀
     * @param y    모니터 세로 픽셀
     * @param mask {@code MotionEvent.BUTTON_*}, 옮기기만 하면 0
     * @return 할 수 없는 이유 (글의 번호: 부른 쪽이 제 언어로 꺼낸다, 결정 128), 됐으면 0
     */
    @androidx.annotation.StringRes
    public int injectClick(int x, int y, int mask) {
        if (capture.monitorModal()) return R.string.cmd_input_modal_open;
        if (session.apps().stream() != null) return R.string.cmd_input_no_stream;
        if (session.apps().gui() == null) return R.string.cmd_input_no_desktop;
        if (!mouse.inject(x, y)) return R.string.cmd_input_no_desktop;   // 모니터 화면이 없다: 자리도 없다
        cursor.update();
        if (mask == 0) return 0;   // 옮기기만 (input move)
        mouse.press(mask, true);
        cursor.update();
        // 뗌은 조금 뒤에: 옮기기·누르기·뗌이 같은 장에 묶이면 게스트가 누르기를 놓칠 수 있다
        main.postDelayed(() -> { mouse.press(mask, false); cursor.update(); }, 80);
        return 0;
    }

    // ================= TerminalBackend.Listener =================
    @Override public void onSessionEnded() { session.shellEnded(); }
    @Override public void onCopyRequested(String text) { copy(text); }

    // ================= MouseController.Host =================
    @Override public int viewWidth() { return presentation != null && presentation.overlay != null ? presentation.overlay.getWidth() : 1; }
    @Override public int viewHeight() { return presentation != null && presentation.overlay != null ? presentation.overlay.getHeight() : 1; }
    @Override public io.github.gjaku1031.pocketop.gui.GuiClient gui() { return session.apps().gui(); }
    @Override public io.github.gjaku1031.pocketop.moonlight.StreamInput stream() { return session.apps().stream(); }
    @Override public android.graphics.Rect streamRect() {
        return presentation == null || presentation.moonView == null ? new android.graphics.Rect() : presentation.moonRect();
    }
    /** 모니터 모달의 마우스 쪽: 떠 있는 동안 왼쪽 버튼이 모달의 버튼을 누른다 */
    private final MouseController.Modal modalPointer = (x, y, down) -> { if (presentation != null) presentation.modal.pointer(x, y, down); };
    @Override public MouseController.Modal modal() { return capture.monitorModal() ? modalPointer : null; }
    /**
     * 폰 클립보드에 넣는다: 폰 터미널의 복사 (OSC 52)와 게임 스트리밍 안내의 '주소 복사'.
     *
     * @param text 넣을 글
     */
    public void copy(String text) {
        // 폰 클립보드에 넣는 길은 ClipboardHub 하나 ('복사했어요' 팝업을 숨기는 표시)
        if (clips != null) clips.copy(text);
    }

    /** 커서의 자리·보임이 바뀌었을 수 있다 (마우스 이동·휠·버튼, 원 그리기): Pocketop 커서 module 이 그릴 곳에 맞춘다 */
    @Override public void cursorMoved() { cursor.update(); phoneOutput.cursorMoved(); }
    @Override public io.github.gjaku1031.pocketop.phoneoutput.PhoneOutputPointer phoneOutput() { return phoneOutput.pointer(); }

    // ================= 외부 모니터 =================
    void showOnExternal() {
        show.cancel();
        // 이 화면이 모니터 쪽에 있으면 안드로이드가 그 모니터의 Presentation 을 거절한다: 폰으로 옮긴 뒤에 띄운다
        if (onMonitor()) { tellMonitorProblem(R.string.monitor_app_on_monitor); return; }
        Display d = monitor.display();
        if (d == null) { tellMonitorProblem(R.string.monitor_not_found); return; }
        // 모니터가 아직 꺼져 있으면(폰 화면이 막 켜지는 중 등) 켜질 때 monitorObserver 가 다시
        if (d.getState() != Display.STATE_ON) {
            tellMonitorProblem(R.string.monitor_waking);
            Log.i(TAG, "모니터 꺼짐 상태 " + d.getState() + " → 켜지면 다시");
            return;
        }
        // 앞에 있는데 포커스는 모니터의 DeX 에 있다: 이대로 띄우면 거절된다. 먼저 되찾는다
        if (needsFocus() && focusTaken() && claimFocus("모니터 화면을 띄우려고")) {
            waitsForFocus = true;
            tellMonitorProblem(R.string.monitor_retrying);
            show.later(MonitorShow.RETRY_MS);
            return;
        }
        waitsForFocus = false;
        dismissPresentation();
        int problem;
        // 창이 원하는 모드(주사율)는 모니터 화면이 고른다 (MonitorPresentation.bestMode)
        presentation = new MonitorPresentation(this, session, d);
        try {
            presentation.show();
            // 폰 관문이 센다: 모니터를 빼고 꽂으면 한 줄
            Log.i(MonitorPresentation.TAG, "모니터 화면 만듦: " + io.github.gjaku1031.pocketop.log.Masked.of(d.getName()) + " (" + d.getDisplayId() + ")");
            showRetries = 0;
            shownAt = android.os.SystemClock.uptimeMillis();
            SIDE.calm();
            problem = 0;   // 이름·해상도는 설정의 모니터 묶음이 Display 에서 바로 읽는다
        } catch (Exception ex) {
            presentation = null;
            Log.w(TAG, "Presentation 실패 (" + showRetries + "): " + ex);
            if (needsFocus() && !FRONT.top() && ex instanceof WindowManager.InvalidDisplayException) {
                waitsForFocus = true;
                problem = R.string.monitor_needs_phone;
            } else if (showRetries++ < 6) {
                problem = R.string.monitor_retrying;
                show.later(MonitorShow.RETRY_MS);
            } else {
                problem = R.string.monitor_show_failed;
                showRetries = 0;
            }
        }
        tellMonitorProblem(problem);
        capture.monitorShown();
        capture.monitor(presentation != null);
    }

    // ================= 폰 화면의 자리 =================
    /** 이 화면을 맨 앞으로만 부르는 인텐트. 시작 페이지로 돌리지 않는다 */
    private static final String ACTION_FRONT = "io.github.gjaku1031.pocketop.FRONT";
    /** 옮겨 달라고 한 뒤 옮겨졌는지 보기까지, 모니터를 누른 뒤 포커스가 옮겨 갔는지 보기까지 (ms) */
    private static final long MOVE_LOOK_MS = 3_000, TOUCH_LOOK_MS = 150;
    /** 모니터를 꽂고 DeX 가 자리를 잡을 때까지 (ms) */
    private static final long SETTLE_MS = 10_000;
    /** 폰에 새로 연 화면에도 세던 것이 이어지게 프로세스에 하나 */
    private static final io.github.gjaku1031.pocketop.screen.monitor.PhoneSide SIDE = new io.github.gjaku1031.pocketop.screen.monitor.PhoneSide();

    /**
     * 이 화면이 모니터 쪽에 있다 (DeX 가 모니터에 앱을 연 것). 폰에 붙은 바깥 화면(접는 폰의 커버)은 모니터가 아니다:
     * 접혀 있으면 안쪽 화면이 꺼져 있어 옮기면 보이지 않는다.
     * 창에 묻는다: {@code Activity.getDisplay} 는 다른 화면으로 옮겨진 뒤에도 옛 화면을 답할 때가 있다 (F-200)
     */
    private boolean onMonitor() {
        if (!io.github.gjaku1031.pocketop.screen.monitor.PhoneSide.leads()) return false;
        Display d = getWindow().getDecorView().getDisplay();
        if (d == null) d = getDisplay();   // 창이 붙기 전 (onCreate)
        return d != null && d.getDisplayId() != Display.DEFAULT_DISPLAY && (d.getFlags() & Display.FLAG_PRESENTATION) != 0;
    }

    /**
     * 모니터 화면에 폰의 포커스가 있어야 하는가 (F-200). 모니터 화면도 이것으로 작업 표시줄을 숨길지 정한다.
     *
     * @return 이 판이 폰의 앞자리를 챙기고 안드로이드가 17 이상이면 true
     */
    public boolean needsFocus() { return io.github.gjaku1031.pocketop.screen.monitor.PhoneSide.leads() && io.github.gjaku1031.pocketop.capability.Api.android17(); }

    /** 앞에 있는 우리 화면이 포커스를 모니터에 빼앗겼다. 화면을 나눠 쓰는 중이면 옆 앱을 누른 것과 가려지지 않으므로 아니라고 본다 */
    private boolean focusTaken() { return FRONT.lost() && !FRONT.resumed().isInMultiWindowMode(); }

    /** 이 화면이 있는 곳을 보고, 모니터 쪽이면 폰에서 새로 연다. 폰에 있는데 모니터 화면이 없으면 띄운다 */
    private void lookWhere() {
        if (isFinishing() || isDestroyed()) return;
        boolean away = onMonitor();
        if (away) {
            if (presentation != null) releasePresentation();
            show.cancel();
            tellMonitorProblem(R.string.monitor_app_on_monitor);
        }
        switch (SIDE.look(away, android.os.SystemClock.uptimeMillis())) {
            case MOVE:
                Log.i(TAG, "모니터 쪽에서 열림 → 폰 화면에서 다시 엶");
                if (reopenOnPhone()) main.postDelayed(() -> { if (resumed && onMonitor()) stuckOnMonitor(); }, MOVE_LOOK_MS);   // 닫히는 중이면 이미 앞이 아니다
                else stuckOnMonitor();
                break;
            case TELL:
                stuckOnMonitor();
                break;
            default:
        }
        // 여러 번 실패해 그만둔 뒤, 모니터 쪽에 있다가 옮겨 온 뒤
        if (io.github.gjaku1031.pocketop.screen.monitor.PhoneSide.leads() && !away && show.missing(monitor.monitor(), presentation != null)) showOnExternal();
    }

    private void stuckOnMonitor() {
        Log.w(TAG, "폰 화면으로 옮기지 못함");
        toast(PhoneHeadline.Toast.WARN, Texts.get(R.string.monitor_app_on_monitor));
        started();
    }

    /**
     * 이 화면을 닫고 폰 화면에 새로 연다. 있는 화면을 옮기지 않는 까닭: 옮겨진 화면은 제 디스플레이를 옛 것으로 알 때가 있다.
     * 세션은 화면보다 오래 살아 그대로다. 연 까닭을 아직 처리하지 않았으면 새 화면에 넘긴다
     */
    private boolean reopenOnPhone() {
        Intent i = starting ? new Intent(getIntent()) : new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        return startOnPhone(i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
    }

    /** 폰 화면에 연다. 안드로이드가 거절하면 false */
    private boolean startOnPhone(Intent i) {
        try {
            startActivity(i.setClass(this, PocketopActivity.class),
                    android.app.ActivityOptions.makeBasic().setLaunchDisplayId(Display.DEFAULT_DISPLAY).toBundle());
            return true;
        } catch (RuntimeException e) {
            Log.w(TAG, "폰 화면에 열지 못함", e);
            return false;
        }
    }

    /** 이 화면을 폰의 맨 앞으로 불러 포커스를 받는다 */
    private boolean toFront() { return startOnPhone(new Intent(ACTION_FRONT).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION)); }

    /**
     * 포커스를 모니터의 DeX 에서 폰의 우리 화면으로 되찾는다. 권한 화면이나 가이드가 위에 떠 있으면 그대로 둔 채 부른다. 우리 화면이 앞에 보일 때만 부른다: 폰에서 다른 앱을 쓰는 중이면 그 앱의 것이다.
     *
     * @param why 까닭 (로그)
     * @return 불렀으면 true. 요즘 너무 자주 불렀거나 안드로이드가 거절했으면 false
     */
    private boolean claimFocus(@NotShown("로그") String why) {
        if (!SIDE.claim(android.os.SystemClock.uptimeMillis())) return false;
        Log.i(TAG, "포커스를 폰 화면으로 되찾음 (" + why + ")");
        return ourFront();
    }

    /**
     * 앞에 있는 우리 화면을 포커스와 함께 앞으로. 이 화면을 부르면 위에 뜬 것이 닫히므로 그때는 태스크를 부른다.
     * 안드로이드가 이미 맨 앞으로 알고 있으면 둘 다 듣지 않아 따로 가져온다
     */
    private boolean ourFront() {
        if (FRONT.top()) return io.github.gjaku1031.pocketop.screen.monitor.FocusActivity.bring(FRONT.resumed());
        return resumed ? toFront() : taskToFront();
    }

    /** 키가 모니터 창으로 간다. 그 창은 키를 쓰지 않으므로 키보드와 마우스가 아무 데도 닿지 않는다 */
    private boolean keysOnMonitor() { return presentation != null && presentation.hasKeys(); }

    /**
     * 모니터를 꽂으면 One UI 9 의 DeX 가 포커스를 가져간다. 그러면 모니터 창이 거절되고(F-200), 이미 떠 있는 창은 남지만 키보드와 마우스가 폰 화면에
     * 오지 않는다. 키가 모니터 창으로 가면 언제든 되찾는다. 맨 앞자리만 잃었으면 모니터 화면을 띄운 지 {@value #SETTLE_MS}ms 안일 때만 되찾는다:
     * 그 뒤에 잃은 것은 사람이 DeX 를 쓰는 것이다
     */
    private final java.util.function.Consumer<Boolean> frontWatcher = this::frontChanged;
    private final Runnable focusLook = this::lookFocus;

    private void frontChanged(boolean top) {
        if (top && FRONT.resumed() != null && FRONT.resumed().hasWindowFocus()) SIDE.focused();
        if (top && waitsForFocus && presentation == null) main.post(() -> { if (waitsForFocus && presentation == null) showOnExternal(); });
        else if (needsFocus()) lookFocusSoon(top ? io.github.gjaku1031.pocketop.screen.monitor.PhoneSide.BRING_MS : TOUCH_LOOK_MS);   // 막 앞에 온 화면의 창은 포커스를 받기까지 조금 걸린다
    }

    /** 모니터 창이 키를 받기 시작했다 (안드로이드 17 에서 작업 표시줄을 숨긴 창만). 폰의 창이 포커스를 잃은 지 몇 초 뒤에 오기도 한다 */
    public void monitorTookKeys() { lookFocusSoon(TOUCH_LOOK_MS); }

    private void lookFocusSoon(long ms) {
        main.removeCallbacks(focusLook);
        main.postDelayed(focusLook, ms);
    }

    private void lookFocus() {
        io.github.gjaku1031.pocketop.screen.PhoneActivity ours = FRONT.resumed();
        if (presentation == null || ours == null || ours.isInMultiWindowMode() || onMonitor()) return;
        if (FRONT.top() && (keysOnMonitor() || !ours.hasWindowFocus())) {
            // 폰의 화면은 움직이지 않고, 포커스를 쥔 것이 폰의 알림 창이면 아무것도 바뀌지 않는다
            long wait = SIDE.bring(android.os.SystemClock.uptimeMillis());
            if (wait > 0) { lookFocusSoon(wait); return; }
            Log.i(TAG, "포커스를 폰 화면으로 되찾음 (맨 앞인데 창 포커스가 없음)");
            ourFront();
        } else if (focusTaken() && android.os.SystemClock.uptimeMillis() - shownAt < SETTLE_MS) claimFocus("모니터를 꽂은 직후 잃음");
    }

    /** 모니터 화면을 손가락이나 마우스로 눌렀다: 키가 가는 화면이 모니터로 옮겨 갔으면 되돌린다. 폰에서 다른 앱을 쓰는 중이면 두고 본다 */
    public void monitorTouched() {
        main.postDelayed(() -> {
            io.github.gjaku1031.pocketop.screen.PhoneActivity ours = FRONT.resumed();
            if (ours != null && !ours.hasWindowFocus() && !ours.isInMultiWindowMode() && !onMonitor()) ourFront();
        }, TOUCH_LOOK_MS);
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration c) {
        super.onConfigurationChanged(c);
        lookWhere();   // 도는 중에 다른 화면으로 옮겨져도 앞으로 돌아왔다는 부름은 오지 않을 수 있다
    }

}
