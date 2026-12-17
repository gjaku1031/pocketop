package io.github.gjaku1031.pocketop;

import android.content.Context;
import android.util.Log;

import io.github.gjaku1031.pocketop.moonlight.MoonlightStream;
import io.github.gjaku1031.pocketop.terminal.TerminalBackend;

/**
 * 세션: 로컬 터미널(폰 터미널의 셸), 모니터 앱, 문라이트 스트림, 게스트 브라우저에 주소 열기를
 * 만들고 붙이고 뗀다 (#48).
 * 프로세스에 하나이고 Activity 보다 오래 산다 ({@link PocketopService} 가 프로세스를 붙잡아 둔다):
 * 화면이 닫히거나 최근 앱에서 지워도 셸이 이어진다. 앱 재설치·강제 종료 때는 끊긴다.
 * <p>
 * 터미널은 데스크탑의 터미널과 폰 터미널이다 (ADR-0031 결정 4). 터미널의 알림을 폰 알림으로 넘기던 herdr 의 길은 0.5.5 에 뺐다 (#187):
 * 폰 알림은 확장 공통 알림(pocketop-ext notify)만 낸다.
 * Activity 는 {@link #attach} 와 {@link #detach} 만 알린다. 새 Activity 의 onCreate 가 옛 Activity 의 onDestroy 보다
 * 먼저 올 수 있어서, 누가 지금 붙어 있는지는 여기서만 정한다. 메인 스레드 전용.
 */
final class Session {
    static final String TAG = "PocketopSession";
    /** 셸이 끝난 뒤 새 셸을 띄우기까지 (ms) */
    private static final long RESTART_DELAY_MS = 300;

    /**
     * 세션에 붙는 쪽 (운영: {@link PocketopActivity}). 붙어 있는 동안 로컬 터미널과 입력 대기 소식을 듣고,
     * 게스트가 연 주소를 브라우저에 연다 ({@link io.github.gjaku1031.pocketop.web.BrowserOpen.Port})
     */
    interface Ui extends TerminalBackend.Listener, io.github.gjaku1031.pocketop.web.BrowserOpen.Port {
        /** 로컬 터미널을 이쪽의 글꼴·크기로 만든다. 살아 있는 터미널이 없을 때만 불리고, 시작은 세션이 한다 */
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
        /** 게임 스트리밍이 켜졌나 ({@code extension.AppFeatures}) */
        boolean gameStreaming();
        /** 메인 스레드에서 ms 뒤에 */
        void later(long ms, Runnable r);
        /** 확장의 모니터 앱을 띄운다·내린다 (#40, {@link MonitorPrograms.Port}) */
        void startProgram(io.github.gjaku1031.pocketop.extension.ExtensionRun run, java.util.function.IntConsumer ended);
        void stopProgram(io.github.gjaku1031.pocketop.extension.ExtensionRun run);
    }

    private final Platform platform;
    private TerminalBackend local;
    /** 폰 터미널에서 도는 확장의 프로그램들 (#40) */
    final CommandTerminals commands = new CommandTerminals(() -> System.nanoTime() / 1_000_000);
    /** 게스트가 연 주소를 받는 소켓을 열었다 (처음 붙을 때 한 번) */
    private boolean openListened;
    /** 게스트가 연 주소를 브라우저에 (붙은 화면이 port) */
    private final io.github.gjaku1031.pocketop.web.BrowserOpen browser = new io.github.gjaku1031.pocketop.web.BrowserOpen();
    /** 머리줄 module (#461): 화면이 없어도 잠깐 알림을 온 때부터 센다. 단조 시계, 사라질 때 다시 그리기는 메인 스레드 예약 */
    private final PhoneHeadline headline = new PhoneHeadline(() -> System.nanoTime() / 1_000_000, this::headlineLater);
    /** 모니터 앱 module (#163): 지금 모니터 앱·Pocketop 이 데스크탑을 내린 까닭. 문라이트 adapter 는 이 세션의 스트림을 쓴다 */
    private final MonitorApps apps = new MonitorApps(new MoonlightApp(this::gameStreaming, this::moonlight, this::moonlightIfMade), new MonitorPrograms(new MonitorPrograms.Port() {
        @Override public void start(io.github.gjaku1031.pocketop.extension.ExtensionRun run, java.util.function.IntConsumer ended) { platform.startProgram(run, ended); }
        @Override public void stop(io.github.gjaku1031.pocketop.extension.ExtensionRun run) { platform.stopProgram(run); }
    }, () -> System.nanoTime() / 1_000_000));
    private MoonlightStream moonlight;
    private Ui attached;

    /** 로컬 터미널의 셸이 뜬 때의 게스트 세대 ({@link io.github.gjaku1031.pocketop.guest.LinuxRuntime#generation}) */
    private int guestGeneration = io.github.gjaku1031.pocketop.guest.LinuxRuntime.generation();
    /** {@link #stopGuest} 로 멈춘 채다: 다음 {@link #syncGuest} 가 다시 띄운다 */
    private boolean guestStopped;

    private static Session instance;

    /** 이 프로세스의 세션. 처음 부를 때 만든다 (PocketopActivity 가 붙을 때) */
    static Session get(Context c) {
        if (instance == null) instance = new Session(new AndroidSessionPlatform(c.getApplicationContext()));
        return instance;
    }

    /** 이 프로세스의 세션, 아직 없으면 null (만들지 않는다: 화면 없이 세션을 만들면 안 되는 곳, #480 T21 백업 진행). 메인 스레드 */
    static Session ifMade() { return instance; }

    Session(Platform platform) { this.platform = platform; }

    /** 화면(Activity)이 붙어 있다. 메인 스레드 */
    boolean hasUi() { return attached != null; }

    /** 머리줄의 잠깐 알림이 사라질 때 다시 그리기 예약 (필드 초기화에서 platform 을 바로 잡을 수 없어 메서드로) */
    private void headlineLater(long ms, Runnable r) { platform.later(ms, r); }

    // ================= 붙기 · 떨어지기 =================
    /**
     * ui 가 세션에 붙는다. 살아 있는 로컬 터미널은 그대로 쓰고, 없으면 만든다.
     * 순서: 로컬 터미널 → 게스트 준비(처음 한 번) → 먼저 붙어 있던 쪽의 모니터 화면 닫기 → 주소 열기 → 사용량·@pocketop-open (처음 한 번).
     */
    void attach(Ui ui) {
        boolean reused = local != null;
        if (!reused) {
            local = ui.newLocalTerminal();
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
     * 게스트 rootfs 가 새로 깔렸으면(설치 화면의 1단계·다시 설치, #230) 로컬 터미널의 셸을 새 게스트에서 다시 띄운다.
     * 우분투가 없을 때 뜬 안드로이드 셸, 지워진 옛 rootfs 의 셸을 그대로 두지 않는다. 화면이 앞으로 올 때 부른다
     */
    void syncGuest() {
        int g = io.github.gjaku1031.pocketop.guest.LinuxRuntime.generation();
        boolean replaced = g != guestGeneration, stopped = guestStopped;
        if (!replaced && !stopped) return;
        guestGeneration = g;
        guestStopped = false;
        if (local != null) {
            Log.i(TAG, (replaced ? "게스트가 새로 깔림" : "게스트 멈춤 풀림") + ": 로컬 터미널 다시 시작");
            local.restart();
        }
    }

    /**
     * 설치 화면이 쓰던 rootfs 를 갈아 끼우기 직전 (#230): 로컬 터미널의 셸(게스트 프로그램)을 멈춘다.
     * 멈춘 셸은 스스로 다시 뜨지 않는다 ({@link TerminalBackend#finish}). 다시 띄우는 것은 {@link #syncGuest}
     */
    void stopGuest() {
        guestStopped = true;
        if (local != null) local.finish();
        commands.stopAll();   // 다시 띄우지 않는다: 사람이 타일을 다시 누른다
        apps.stopPrograms();
        Log.i(TAG, "게스트 멈춤: 로컬 터미널");
    }

    /**
     * ui 가 떨어진다. 세션은 끝내지 않는다. ui 가 지금 붙어 있는 쪽이면 로컬 터미널은 세션이 듣고(셸이 끝나면 새 셸),
     * 이미 다른 쪽이 붙었으면 아무것도 하지 않는다.
     */
    void detach(Ui ui) {
        browser.detach(ui);
        if (attached != ui) return;
        local.setListener(detached);
        attached = null;
        Log.i(TAG, "떨어짐: 세션 유지");
    }

    /** 붙은 쪽이 없을 때 로컬 터미널을 듣는다: 화면 갱신은 버리고, 셸이 끝나면 새 셸 */
    private final TerminalBackend.Listener detached = new TerminalBackend.Listener() {
        @Override public void onSessionEnded() { platform.later(RESTART_DELAY_MS, () -> local.restart()); }
        @Override public void onCopyRequested(String text) { }
    };

    // ================= 세션이 쥔 것 =================
    /** 로컬 터미널. 한 번도 붙지 않았으면 null */
    TerminalBackend local() { return local; }

    /** 게스트 브라우저에 주소 열기 (디버그 web open 도 이 길) */
    io.github.gjaku1031.pocketop.web.BrowserOpen browser() { return browser; }

    /** 머리줄 module (#461): 상태·잠깐 알림·알릴 것 없을 때 글을 한 목록으로 */
    PhoneHeadline headline() { return headline; }

    /** 모니터 앱 module (#163): 바꾸기·앞·데스크탑 내리기·앱별 입력 */
    MonitorApps apps() { return apps; }

    /** 지금 모니터 앱 ({@link MonitorApps#app}) */
    MonitorApp monitorApp() { return apps.app(); }

    /**
     * 문라이트 스트림. 처음 부를 때 만든다. 연결은 세션이 갖고(Activity 가 다시 만들어져도 이어진다),
     * 모니터 화면은 그릴 Surface 만 빌려준다 ({@link MonitorPresentation}).
     */
    MoonlightStream moonlight() {
        if (moonlight == null) moonlight = platform.newMoonlight();
        return moonlight;
    }

    /** 게임 스트리밍이 켜졌나. 꺼져 있어도 {@link #moonlight} 는 답한다: 쉬고 있고, 시작시키는 길(타일·전환·명령)이 모두 막혀 있다 */
    boolean gameStreaming() { return platform.gameStreaming(); }

    /** 게임 스트리밍을 켜거나 껐다. 껐으면 하던 것을 멈춘다: 붙어 있으면 연결만 끊고(PC 세션은 남는다) 데스크탑으로, 페어링은 그만둔다 */
    void gameStreamingChanged() {
        if (gameStreaming()) return;
        apps.turnedOff();
        if (moonlight != null && moonlight.state() != MoonlightStream.State.IDLE) moonlight.disconnect();
    }

    /** 만들어 둔 문라이트 스트림. 아직 없으면 null (여기서 만들지 않는다: 엔진·박자 재기를 엿보기만 하는 곳이 쓴다) */
    MoonlightStream moonlightIfMade() { return moonlight; }
}
