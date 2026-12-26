package io.github.gjaku1031.pocketop.session;

import android.content.Context;
import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.headline.PhoneHeadline;
import io.github.gjaku1031.pocketop.monitorapp.MonitorApp;
import io.github.gjaku1031.pocketop.monitorapp.MonitorApps;
import io.github.gjaku1031.pocketop.monitorapp.MoonlightApp;
import io.github.gjaku1031.pocketop.moonlight.MoonlightStream;
import io.github.gjaku1031.pocketop.terminal.TerminalBackend;
import io.github.gjaku1031.pocketop.text.Texts;

/**
 * 세션: 로컬 터미널(폰 터미널의 셸), 모니터 앱, 문라이트 스트림, 게스트 브라우저에 주소 열기를
 * 만들고 붙이고 뗀다.
 * 프로세스에 하나이고 Activity 보다 오래 산다 ({@link PocketopService} 가 프로세스를 붙잡아 둔다):
 * 화면이 닫히거나 최근 앱에서 지워도 셸이 이어진다. 앱 재설치·강제 종료 때는 끊긴다.
 * <p>
 * 터미널은 데스크탑의 터미널과 폰 터미널이다 (ADR-0031 결정 4).
 * Activity 는 {@link #attach} 와 {@link #detach} 만 알린다. 새 Activity 의 onCreate 가 옛 Activity 의 onDestroy 보다
 * 먼저 올 수 있어서, 누가 지금 붙어 있는지는 여기서만 정한다. 메인 스레드 전용.
 */
public final class Session {
    static final String TAG = "PocketopSession";
    /** 셸이 끝난 뒤 새 셸을 띄우기까지 (ms) */
    private static final long RESTART_DELAY_MS = 300;

    /**
     * 세션에 붙는 쪽 (운영: {@link PocketopActivity}). 붙어 있는 동안 로컬 터미널과 입력 대기 소식을 듣고,
     * 게스트가 연 주소를 브라우저에 연다 ({@link io.github.gjaku1031.pocketop.web.BrowserOpen.Port})
     */
    public interface Ui extends TerminalBackend.Listener, io.github.gjaku1031.pocketop.web.BrowserOpen.Port {
        /**
         * 로컬 터미널을 이쪽의 글꼴·크기로 만든다. 살아 있는 터미널이 없을 때만 불리고, 시작은 세션이 한다.
         *
         * @return 아직 시작하지 않은 터미널 (null 아님)
         */
        TerminalBackend newLocalTerminal();
        /** 이쪽의 모니터 화면을 닫는다. 다음 Activity 가 붙기 직전에 불린다: 먼저 닫아야 삼성이 미러링으로 되돌리지 않는다 */
        void releasePresentation();
    }

    /** 세션이 기기에 시키는 일. 운영은 {@link AndroidSessionPlatform}, 시험은 가짜 */
    interface Platform {
        /** 폰 게스트의 xdg-open·BROWSER 가 붙는 소켓 {@code @pocketop-open} 을 연다. 받은 주소는 메인 스레드에서 open 에. 세션에 한 번 */
        void listenOpen(io.github.gjaku1031.pocketop.web.GuestOpen.Opener open);
        /** 문라이트 스트림을 만든다 (아직 아무 데도 붙지 않은 상태로). 세션에 하나 */
        MoonlightStream newMoonlight();
        /** 메인 스레드에서 ms 뒤에 */
        void later(long ms, Runnable r);
        /** 단조 시계 (ms). 폰이 잠든 동안은 세지 않는다 */
        long now();
    }

    private final Platform platform;
    private TerminalBackend local;
    /** 게스트가 연 주소를 받는 소켓을 열었다 (처음 붙을 때 한 번) */
    private boolean openListened;
    /** 게스트가 연 주소를 브라우저에 (붙은 화면이 port) */
    private final io.github.gjaku1031.pocketop.web.BrowserOpen browser = new io.github.gjaku1031.pocketop.web.BrowserOpen();
    /** 머리줄 module: 화면이 없어도 잠깐 알림을 온 때부터 센다. 단조 시계, 사라질 때 다시 그리기는 메인 스레드 예약 */
    private final PhoneHeadline headline = new PhoneHeadline(() -> System.nanoTime() / 1_000_000, this::headlineLater);
    /** 모니터 앱 module: 지금 모니터 앱·Pocketop 이 데스크탑을 내린 까닭. 문라이트 adapter 는 이 세션의 스트림을 쓴다 */
    private final MonitorApps apps = new MonitorApps(new MoonlightApp(this::moonlight, this::moonlightIfMade));
    private MoonlightStream moonlight;
    private Ui attached;

    /** 로컬 터미널의 셸이 뜬 때의 게스트 세대 ({@link io.github.gjaku1031.pocketop.guest.LinuxRuntime#generation}) */
    private int guestGeneration = io.github.gjaku1031.pocketop.guest.LinuxRuntime.generation();
    /** {@link #stopGuest} 로 멈춘 채다: 다음 {@link #syncGuest} 가 다시 띄운다 */
    private boolean guestStopped;
    /** 셸을 띄우거나 멈출 때마다 는다: 그 전에 예약한 다시 띄우기는 버린다 */
    private int shellRun;
    private final ShellRestarts restarts = new ShellRestarts();
    /** 셸이 뜨자마자 끝나기를 되풀이해 그만 띄웠다: 다음 {@link #retryShell} 이나 {@link #syncGuest} 가 다시 띄운다 */
    private boolean shellGivenUp;

    private static Session instance;

    /**
     * 세션이 앱에 부탁하는 일. 게스트가 화면을 빼앗는 일의 되풀이 한도는 명령의 문({@code command.Gate})이 쥐어, 명령을 모르는 이 패키지 대신
     * 앱({@code PocketopApp})이 구현한다 (docs/layers.md 꼴 3)
     */
    public interface Host {
        /** @return 게스트의 주소 열기(xdg-open·BROWSER)를 받지 않을 까닭, 받으면 null. 명령 open 과 같은 입구(GUEST)의 한도를 탄다 */
        String guestTakesScreen();
    }

    /**
     * 이 프로세스의 세션. 처음 부를 때 만들고, {@link #whenMade} 로 기다리던 쪽을 부른다. 메인 스레드.
     *
     * @param c 아무 Context. 그 앱 Context 로 기기 adapter 를 만든다
     * @return 프로세스에 하나인 세션 (null 아님)
     */
    public static Session get(Context c) {
        if (instance == null) {
            instance = new Session(new AndroidSessionPlatform(c.getApplicationContext()));
            for (java.util.function.Consumer<Session> w : made) w.accept(instance);
            made.clear();
        }
        return instance;
    }

    /** 세션이 생기기를 기다리는 쪽 (메인 스레드) */
    private static final java.util.List<java.util.function.Consumer<Session>> made = new java.util.ArrayList<>();

    /**
     * 세션이 있으면 바로, 없으면 생길 때 한 번 부른다 (화면 없이 뜬 앱이 나중에 화면을 띄울 때). 메인 스레드
     * @param w 세션을 받을 쪽
     */
    public static void whenMade(java.util.function.Consumer<Session> w) {
        if (instance != null) w.accept(instance);
        else made.add(w);
    }

    /**
     * 이 프로세스의 세션을 만들지 않고 엿본다: 화면 없이 세션을 만들면 안 되는 곳(예: 백업 진행 알림)이 쓴다. 메인 스레드.
     *
     * @return 세션. 아직 없으면 null
     */
    public static Session ifMade() { return instance; }

    /**
     * 세션을 만든다. 운영은 {@link #get} 하나로, 시험은 가짜 platform 으로 부른다.
     *
     * @param platform 기기에 시키는 일
     */
    public Session(Platform platform) { this.platform = platform; }

    /**
     * 화면(Activity)이 붙어 있는지. 메인 스레드.
     *
     * @return {@link #attach} 뒤 {@link #detach} 전이면 true
     */
    public boolean hasUi() { return attached != null; }

    /** 머리줄의 잠깐 알림이 사라질 때 다시 그리기 예약 (필드 초기화에서 platform 을 바로 잡을 수 없어 메서드로) */
    private void headlineLater(long ms, Runnable r) { platform.later(ms, r); }

    // ================= 붙기 · 떨어지기 =================
    /**
     * ui 가 세션에 붙는다. 살아 있는 로컬 터미널은 그대로 쓰고, 없으면 만든다.
     * 순서: 로컬 터미널 → 게스트 준비(처음 한 번) → 먼저 붙어 있던 쪽의 모니터 화면 닫기 → 주소 열기 → 사용량·@pocketop-open (처음 한 번).
     *
     * @param ui 붙는 화면 (보통 막 만들어진 {@code PocketopActivity})
     */
    public void attach(Ui ui) {
        boolean reused = local != null;
        if (!reused) {
            local = ui.newLocalTerminal();
            restarts.started(platform.now());
            local.start();
        }
        local.setListener(ui);
        Log.i(TAG, "붙음: 로컬 터미널 " + (reused ? "재사용" : "새로 만듦"));
        if (attached != null && attached != ui) attached.releasePresentation();
        attached = ui;
        browser.attach(ui);
        if (!openListened) {
            openListened = true;
            platform.listenOpen(browser::open);
        }
    }






    /**
     * 게스트 rootfs 가 새로 깔렸으면(설치 화면의 1단계·다시 설치) 로컬 터미널의 셸을 새 게스트에서 다시 띄운다.
     * 우분투가 없을 때 뜬 안드로이드 셸, 지워진 옛 rootfs 의 셸을 그대로 두지 않는다. 화면이 앞으로 올 때 부른다
     */
    public void syncGuest() {
        int g = io.github.gjaku1031.pocketop.guest.LinuxRuntime.generation();
        boolean replaced = g != guestGeneration, stopped = guestStopped;
        if (!replaced && !stopped) return;
        guestGeneration = g;
        guestStopped = false;
        if (local != null) {
            Log.i(TAG, (replaced ? "게스트가 새로 깔림" : "게스트 멈춤 풀림") + ": 로컬 터미널 다시 시작");
            restarts.reset();
            restartShell();
        }
    }

    /**
     * 설치 화면이 쓰던 rootfs 를 갈아 끼우기 직전: 로컬 터미널의 셸(게스트 프로그램)을 멈춘다.
     * 멈춘 셸은 스스로 다시 뜨지 않는다 ({@link TerminalBackend#finish}). 다시 띄우는 것은 {@link #syncGuest}
     */
    public void stopGuest() {
        guestStopped = true;
        shellRun++;   // 셸이 막 끝나 예약해 둔 다시 띄우기가 있으면 버린다
        shellGivenUp = false;
        if (local != null) local.finish();
        Log.i(TAG, "게스트 멈춤: 로컬 터미널");
    }

    /**
     * ui 가 떨어진다. 세션은 끝내지 않는다. ui 가 지금 붙어 있는 쪽이면 로컬 터미널은 세션이 듣고(셸이 끝나면 새 셸),
     * 이미 다른 쪽이 붙었으면 아무것도 하지 않는다.
     *
     * @param ui 떨어지는 화면 (onDestroy 의 Activity)
     */
    public void detach(Ui ui) {
        browser.detach(ui);
        if (attached != ui) return;
        local.setListener(detached);
        attached = null;
        Log.i(TAG, "떨어짐: 세션 유지");
    }

    /** 붙은 쪽이 없을 때 로컬 터미널을 듣는다: 화면 갱신은 버리고, 셸이 끝나면 새 셸 */
    private final TerminalBackend.Listener detached = new TerminalBackend.Listener() {
        @Override public void onSessionEnded() { shellEnded(); }
        @Override public void onCopyRequested(String text) { }
    };

    // ================= 셸 다시 띄우기 =================
    /**
     * 로컬 터미널의 셸이 스스로 끝났다: 조금 뒤 새 셸을 띄운다. 뜨자마자 끝나기를 되풀이하면({@link ShellRestarts}) 그만두고,
     * 셸이 찍은 오류 글을 지우지 않은 채 다시 하는 법을 그 아래에 적는다. 그사이 게스트를 멈췄거나 셸을 새로 띄웠으면 아무것도 하지 않는다.
     * 화면이 붙어 있을 때는 붙은 쪽이, 아니면 세션이 스스로 부른다
     */
    public void shellEnded() {
        int run = shellRun;
        boolean again = restarts.ended(platform.now());
        platform.later(RESTART_DELAY_MS, () -> {
            if (run != shellRun) return;
            if (again) { restartShell(); return; }
            shellGivenUp = true;
            Log.w(TAG, "셸이 뜨자마자 " + ShellRestarts.MAX + "번 잇달아 끝나 다시 띄우지 않음");
            local.notice(Texts.inTerminal(() -> Texts.get(R.string.pocketop_terminal_shell_ended, ShellRestarts.MAX)));
        });
    }

    /**
     * 그만 띄운 셸을 사람이 다시 해 본다 (폰 터미널을 열거나 누르거나 키를 누름).
     *
     * @return 그만둔 채여서 새로 띄웠으면 true, 셸이 살아 있거나 게스트를 멈춘 채면 false (할 일 없음)
     */
    public boolean retryShell() {
        if (!shellGivenUp) return false;
        Log.i(TAG, "그만 띄운 셸을 다시 띄움");
        restarts.reset();
        restartShell();
        return true;
    }

    private void restartShell() {
        shellRun++;
        shellGivenUp = false;
        restarts.started(platform.now());
        local.restart();
    }

    // ================= 세션이 쥔 것 =================
    /**
     * 로컬 터미널 (폰 터미널의 셸).
     *
     * @return 세션이 쥔 터미널. 한 번도 붙지 않았으면 null
     */
    public TerminalBackend local() { return local; }

    /**
     * 게스트 브라우저에 주소 열기 (디버그 web open 도 이 길).
     *
     * @return 세션에 하나 (null 아님)
     */
    public io.github.gjaku1031.pocketop.web.BrowserOpen browser() { return browser; }

    /**
     * 머리줄 module: 상태·잠깐 알림·알릴 것 없을 때 글을 한 목록으로.
     *
     * @return 세션에 하나 (null 아님)
     */
    public PhoneHeadline headline() { return headline; }

    /**
     * 모니터 앱 module: 바꾸기·앞·데스크탑 내리기·앱별 입력.
     *
     * @return 세션에 하나 (null 아님)
     */
    public MonitorApps apps() { return apps; }

    /**
     * 지금 모니터 앱 ({@link MonitorApps#app}).
     *
     * @return 데스크탑이나 문라이트 등 지금 모니터에 보이는 앱
     */
    public MonitorApp monitorApp() { return apps.app(); }

    /**
     * 문라이트 스트림. 처음 부를 때 만든다. 연결은 세션이 갖고(Activity 가 다시 만들어져도 이어진다),
     * 모니터 화면은 그릴 Surface 만 빌려준다 ({@link MonitorPresentation}).
     *
     * @return 세션에 하나 (null 아님)
     */
    public MoonlightStream moonlight() {
        if (moonlight == null) moonlight = platform.newMoonlight();
        return moonlight;
    }

    /**
     * 만들어 둔 문라이트 스트림을 엿본다 (여기서 만들지 않는다: 엔진·박자 재기를 엿보기만 하는 곳이 쓴다).
     *
     * @return 스트림. 아직 없으면 null
     */
    public MoonlightStream moonlightIfMade() { return moonlight; }
}
