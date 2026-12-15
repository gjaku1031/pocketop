package io.github.gjaku1031.pocketop;

import android.content.Context;
import android.util.Log;

import io.github.gjaku1031.pocketop.connect.AgentList;
import io.github.gjaku1031.pocketop.connect.HerdrAlert;
import io.github.gjaku1031.pocketop.moonlight.MoonlightStream;
import io.github.gjaku1031.pocketop.terminal.TerminalBackend;
import io.github.gjaku1031.pocketop.usage.ClaudeUsage;

/**
 * 세션: 로컬 터미널(폰 터미널의 셸), 위 막대의 Claude 사용량, 모니터 앱, 문라이트 스트림, 게스트 브라우저에 주소 열기를
 * 만들고 붙이고 뗀다 (#48).
 * 프로세스에 하나이고 Activity 보다 오래 산다 ({@link PocketopService} 가 프로세스를 붙잡아 둔다):
 * 화면이 닫히거나 최근 앱에서 지워도 셸이 이어진다. 앱 재설치·강제 종료 때는 끊긴다.
 * <p>
 * 터미널은 데스크탑의 터미널과 폰 터미널이다 (ADR-0031 결정 4). 처음 붙을 때 게스트를 준비한다
 * ({@link Platform#prepareGuest}: herdr 받기·알림 설정 줄·머신 이름 alias 블록, 두 셸이 쓴다).
 * herdr 가 터미널 알림을 내면 진동·폰 알림 (ADR-0031 결정 6). 게스트 pocketop-herdr 의 pty 거르개가 빼내 소켓 {@code @pocketop-alert} 로 보낸다 (#412):
 * 데스크탑 터미널·폰 터미널 어디서 돈 herdr 든 같은 길이다. 거르개를 거치지 않고 폰 터미널에 바로 온 알림(OSC 9)은
 * herdr 의 에이전트 알림만 같은 곳으로 넘긴다 ({@link #phoneTerminalNotification}).
 * Activity 는 {@link #attach} 와 {@link #detach} 만 알린다. 새 Activity 의 onCreate 가 옛 Activity 의 onDestroy 보다
 * 먼저 올 수 있어서, 누가 지금 붙어 있는지는 여기서만 정한다. 메인 스레드 전용.
 */
final class Session {
    static final String TAG = "PocketopSession";
    /** herdr 에이전트 알림의 패인을 찾는 기한 (ms): 넘으면 herdr 글 그대로 알린다 (#388) */
    static final long FIND_PANE_MS = 3_000;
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
        /** herdr 가 알림을 냈다 (진동·시스템 알림은 세션이 이미 했다): 붙은 쪽은 상태 글에 */
        void onHerdrNotification(String title, String body);
    }

    /** 세션이 기기에 시키는 일. 운영은 {@link AndroidSessionPlatform}, 시험은 가짜 */
    interface Platform {
        /**
         * 게스트 준비 (herdr 가 없으면 받기·알림 설정 줄·~/.bashrc 의 alias 블록, {@link io.github.gjaku1031.pocketop.herdr.GuestHerdr}).
         * 메인 스레드 밖에서 하고 결과는 로그로만: 셸은 기다리지 않는다 (herdr 가 없으면 pocketop-herdr 가 셸에 그렇게 말한다)
         */
        void prepareGuest();
        /**
         * 위 막대의 Claude 사용량을 받을 준비를 한다. 세션에 한 번. 돌려준 것에 true 를 주면 바로 한 번과 그 뒤 30초마다 받고, false 면 멈춘다
         * (처음에는 멈춰 있다). got 은 메인 스레드로
         */
        java.util.function.Consumer<Boolean> watchUsage(java.util.function.Consumer<ClaudeUsage> got);
        /** 게스트 herdr 의 알림(소켓 @pocketop-alert, #412)을 받기 시작한다. got(머신, 제목, 본문)은 메인 스레드에서. 세션에 한 번 ({@link #listenAlerts}) */
        void listenAlerts(io.github.gjaku1031.pocketop.herdr.GuestAlerts.Listener got);
        /** 폰 게스트의 xdg-open·BROWSER 가 붙는 소켓 {@code @pocketop-open} 을 연다. 받은 주소는 메인 스레드에서 open 에. 세션에 한 번 */
        void listenOpen(io.github.gjaku1031.pocketop.web.GuestOpen.Opener open);
        /** 문라이트 스트림을 만든다 (아직 아무 데도 붙지 않은 상태로). 세션에 하나 */
        MoonlightStream newMoonlight();
        /** 게임 스트리밍이 켜졌나 ({@code extension.AppFeatures}) */
        boolean gameStreaming();
        /** 메인 스레드에서 ms 뒤에 */
        void later(long ms, Runnable r);
        /** herdr 의 터미널 알림의 진동. 폰에서는 {@link #notify} 의 알림창이 함께 떨어 따로 하지 않는다 (#195) */
        void vibrate();
        /** herdr 의 터미널 알림: 오른쪽 칸의 알림 목록에, 폰 화면이 화면에 없으면 알림창에도 (#195). 같은 key 의 알림은 하나로 묶는다 (새 것이 덮는다) */
        void notify(String title, String body, String key);
        /** 확장의 모니터 앱을 띄운다·내린다 (#40, {@link MonitorPrograms.Port}) */
        void startProgram(io.github.gjaku1031.pocketop.extension.ExtensionRun run, java.util.function.IntConsumer ended);
        void stopProgram(io.github.gjaku1031.pocketop.extension.ExtensionRun run);
        /**
         * 머신의 herdr 에이전트 목록을 한 번 받는다 (#388, 머신 연결 {@link io.github.gjaku1031.pocketop.connect.MachineLink}).
         * machine 이 null 이면 마지막으로 붙은 머신 (알림이 어느 머신 것인지 모를 때: 터미널에 바로 온 OSC).
         * 메인 스레드를 막지 않고, got(머신 이름, 목록)은 메인 스레드에서 부른다. 머신이 없거나(로컬 herdr) 못 읽으면 목록이 null.
         * 답이 늦거나 오지 않을 수 있다 (세션이 {@link #FIND_PANE_MS} 기한을 둔다)
         */
        void herdrAgents(String machine, java.util.function.BiConsumer<String, java.util.List<AgentList.Agent>> got);
    }

    private final Platform platform;
    /** 이미 알린 herdr 에이전트 알림의 (패인, seq) ({@link HerdrAlert#event}, 최근 {@value #TOLD_MAX}개) */
    private final java.util.Set<String> told = new java.util.LinkedHashSet<>();
    private static final int TOLD_MAX = 32;
    private TerminalBackend local;
    /** 폰 터미널에서 도는 확장의 프로그램들 (#40) */
    final CommandTerminals commands = new CommandTerminals(() -> System.nanoTime() / 1_000_000);
    /** 위 막대의 Claude 사용량 (아직 못 받았으면 null) */
    private ClaudeUsage usage;
    /** 사용량 받기를 켜고 끈다 (처음 붙기 전에는 null). 보이는 곳이 있나 ({@link #showUsage}) */
    private java.util.function.Consumer<Boolean> usageWatch;
    private boolean usageShown;
    /** 사용량이 바뀌면 (위 막대, DesktopBarFeed) */
    private Runnable usageChanged;
    /** 게스트 herdr 알림 소켓을 열었다 ({@link #listenAlerts}) */
    private boolean alertsStarted;
    /** 게스트가 연 주소를 브라우저에 (붙은 화면이 port) */
    private final io.github.gjaku1031.pocketop.web.BrowserOpen browser = new io.github.gjaku1031.pocketop.web.BrowserOpen();
    /** 머리줄 module (#461): 화면이 없어도 잠깐 알림을 온 때부터 센다. 단조 시계, 사라질 때 다시 그리기는 메인 스레드 예약 */
    private final PhoneHeadline headline = new PhoneHeadline(() -> System.nanoTime() / 1_000_000, this::headlineLater);
    /** 모니터 앱 module (#163): 지금 모니터 앱·Pocketop 이 데스크탑을 내린 까닭. 문라이트 adapter 는 이 세션의 스트림을 쓴다 */
    private final MonitorApps apps = new MonitorApps(new MoonlightApp(this::gameStreaming, this::moonlight, this::moonlightIfMade), new MonitorPrograms(new MonitorPrograms.Port() {
        @Override public void start(io.github.gjaku1031.pocketop.extension.ExtensionRun run, java.util.function.IntConsumer ended) { platform.startProgram(run, ended); }
        @Override public void stop(io.github.gjaku1031.pocketop.extension.ExtensionRun run) { platform.stopProgram(run); }
    }, () -> System.nanoTime() / 1_000_000));
    /** 게스트를 준비했다 ({@link Platform#prepareGuest}, 세션에 한 번과 새 rootfs 마다) */
    private boolean guestPrepared;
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
        if (!guestPrepared) {
            // 데스크탑 터미널·폰 터미널의 셸이 쓸 것 (herdr·알림 설정 줄·dev 같은 머신 이름 alias, ADR-0031 결정 4)
            guestPrepared = true;
            platform.prepareGuest();
        }
        Log.i(TAG, "붙음: 로컬 터미널 " + (reused ? "재사용" : "새로 만듦"));
        if (attached != null && attached != ui) attached.releasePresentation();
        attached = ui;
        browser.attach(ui);
        if (usageWatch == null) {
            usageWatch = platform.watchUsage(u -> { usage = u; if (usageChanged != null) usageChanged.run(); });
            if (usageShown) usageWatch.accept(true);
            platform.listenOpen(browser::open);
        }
    }

    /**
     * 게스트 herdr 의 알림 소켓(@pocketop-alert, #412)을 연다. 프로세스가 뜰 때 {@link PocketopService} 가 부른다: Activity 가 처음 붙을 때만 열면
     * 메인 프로세스가 다시 뜬 뒤 Activity 를 열지 않은 동안 데스크탑 터미널 안 herdr 의 알림이 게스트 로그로만 갔다 (#412 리뷰).
     * 여러 번 불러도 한 번
     */
    void listenAlerts() {
        if (alertsStarted) return;
        alertsStarted = true;
        platform.listenAlerts(this::herdrNotification);
    }

    /**
     * 폰 터미널(로컬 터미널)에 바로 온 데스크탑 알림 (OSC 9·777, #412): herdr 의 에이전트 알림({@link HerdrAlert#isAgent})만 넘긴다.
     * pocketop-herdr 로 띄운 herdr 의 알림은 거르개가 소켓으로 보내 여기 오지 않는다: 거르개 없이 돈 herdr(ssh 로 머신에 들어가 띄운 것 등)의 길.
     * 폰 터미널의 다른 프로그램이 낸 알림은 진동·알림으로 내지 않는다 (#412 리뷰: 결정은 '폰 터미널 안 herdr 의 알림').
     */
    void phoneTerminalNotification(String title, String body) {
        String[] tb = splitTitle(title, body);
        if (!HerdrAlert.isAgent(tb[0], tb[1])) { Log.i(TAG, "폰 터미널 알림: herdr 에이전트 알림이 아니라 버림: " + tb[0]); return; }
        herdrNotification(null, tb[0], tb[1]);
    }

    /** herdr 의 OSC 9 는 제목 자리가 없어 "제목: 본문" 한 줄로 온다 (herdr src/terminal_notify.rs): herdr 의 split_message 처럼 나눈다 */
    private static String[] splitTitle(String title, String body) {
        int i = body.indexOf(": ");
        if (title.isEmpty() && i > 0 && i + 2 < body.length()) return new String[]{body.substring(0, i), body.substring(i + 2)};
        return new String[]{title, body};
    }

    /**
     * herdr 의 터미널 알림 (ADR-0031 결정 6): {@code [ui.toast] delivery = "terminal"} 이면 herdr 가 바깥 터미널에 OSC 9 를 낸다.
     * 게스트 pocketop-herdr 의 거르개가 빼내 소켓으로 보낸 것(#412, 바깥이 데스크탑 터미널·폰 터미널이어도)과 폰 터미널에 바로 온 에이전트 알림이 여기로 온다.
     * 세션이 받는다: Activity 가 없어도(최근 앱에서 지운 뒤) 진동·알림이 온다. 붙은 쪽의 상태 글에도.
     * 에이전트 알림({@link HerdrAlert#isAgent})이면 그 머신에서 어느 패인인지 찾아 시스템 알림 제목을 패인 이름으로,
     * 알림 id 를 (머신, 패인)마다 따로 (#388). 찾기는 {@link Platform#herdrAgents} 라 메인 스레드를 막지 않는다.
     * 못 찾거나 로컬 herdr 이거나 {@link #FIND_PANE_MS} 안에 답이 없으면 herdr 글 그대로.
     * 머신에서 폰 알림을 끈 패인({@link HerdrAlert#muted})이면 진동도 알림도 내지 않고 로그만: 그래서 진동도 찾은 뒤에 낸다
     * @param machine 그 herdr 가 붙은 머신 (거르개가 실어 보냄, #412 리뷰: 마지막으로 붙은 머신이 아닐 수 있다).
     *                로컬 세션이면 "", 모르면 null (마지막으로 붙은 머신)
     */
    void herdrNotification(String machine, String title, String body) {
        String[] tb = splitTitle(title, body);
        title = tb[0];
        body = tb[1];
        if (!HerdrAlert.isAgent(title, body)) { deliver(title, body, title, "에이전트 알림 아님"); return; }
        if ("".equals(machine)) { deliver(title, body, title, "로컬 herdr"); return; }   // 머신이 없어 찾을 목록이 없다
        String herdrTitle = title, herdrBody = body;
        boolean[] done = {false};
        java.util.function.BiConsumer<String, java.util.List<AgentList.Agent>> finish = (found, agents) -> {
            if (done[0]) return;   // 기한과 답 중 먼저 온 쪽만
            done[0] = true;
            HerdrAlert a = found == null ? null : HerdrAlert.find(herdrTitle, herdrBody, agents, told);
            if (a == null) { deliver(herdrTitle, herdrBody, herdrTitle, agents == null ? "머신 목록 없음" : "패인 못 찾음"); return; }
            if (a.event != null) told.add(a.event);
            if (told.size() > TOLD_MAX) told.remove(told.iterator().next());
            if (a.muted) {
                Log.i(TAG, "herdr 알림 끔: " + (a.paneId == null ? herdrTitle + " — " + herdrBody + " (" + found + " 끈 패인 중 하나)"
                        : a.title + " — " + a.body + " (" + found + " 패인 " + a.paneId + ")"));
                return;
            }
            deliver(a.title, a.body, found + " " + a.paneId, found + " 패인 " + a.paneId);
        };
        platform.herdrAgents(machine, finish);
        platform.later(FIND_PANE_MS, () -> finish.accept(null, null));
    }

    /** 진동·시스템 알림과 붙은 쪽 상태 글. why = 로그에 남길 어떻게 정했나 */
    private void deliver(String title, String body, String key, String why) {
        Log.i(TAG, "herdr 알림: " + title + (body.isEmpty() ? "" : " — " + body) + " (" + why + ")");
        platform.vibrate();
        platform.notify(title, body, key);
        if (attached != null) attached.onHerdrNotification(title, body);
    }

    /** 사용량이 바뀌면 부른다 (위 막대). 하나만 (다시 부르면 바꾼다) */
    void onUsageChanged(Runnable r) { usageChanged = r; }

    /** Claude 사용량을 보이는 곳이 있나 (DesktopBarFeed). 없는 동안은 받지 않고, 생기면 바로 한 번 받는다 (이 저장소 #172) */
    void showUsage(boolean on) {
        if (on == usageShown) return;
        usageShown = on;
        if (usageWatch != null) usageWatch.accept(on);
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
        if (replaced && guestPrepared) platform.prepareGuest();   // 새 홈: herdr·alias 블록을 다시 맞춘다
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

    /** 붙은 쪽이 없을 때 로컬 터미널을 듣는다: 화면 갱신은 버리고, 셸이 끝나면 새 셸. 그 안 herdr 의 에이전트 알림은 폰 알림으로 (#412) */
    private final TerminalBackend.Listener detached = new TerminalBackend.Listener() {
        @Override public void onSessionEnded() { platform.later(RESTART_DELAY_MS, () -> local.restart()); }
        @Override public void onCopyRequested(String text) { }
        @Override public void onNotification(String title, String body) { phoneTerminalNotification(title, body); }
    };

    // ================= 세션이 쥔 것 =================
    /** 로컬 터미널. 한 번도 붙지 않았으면 null */
    TerminalBackend local() { return local; }

    /** 위 막대의 Claude 사용량 (아직 못 받았으면 null) */
    ClaudeUsage claudeUsage() { return usage; }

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
