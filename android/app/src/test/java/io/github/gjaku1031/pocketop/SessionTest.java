package io.github.gjaku1031.pocketop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.connect.AgentList;
import io.github.gjaku1031.pocketop.usage.ClaudeUsage;

import io.github.gjaku1031.pocketop.moonlight.FakeStreamEngine;
import io.github.gjaku1031.pocketop.moonlight.MoonlightStream;
import io.github.gjaku1031.pocketop.terminal.TerminalBackend;
import io.github.gjaku1031.pocketop.ui.TopBarMeter;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/**
 * 세션에 Activity 가 붙고 떨어질 때 무엇을 만들고, 다시 쓰고, 누구에게 알리는지 (#48).
 * Activity 자리는 {@link FakeUi}, 터미널은 {@link FakeTerminal}, 기기 쪽(게스트 준비·사용량·진동·타이머)은 {@link FakePlatform}.
 */
class SessionTest {
    private final FakePlatform platform = new FakePlatform();
    private final Session session = new Session(platform);

    /** Activity 자리: 세션이 시킨 일을 순서대로 적어 둔다 */
    static class FakeUi implements Session.Ui {
        final String name;
        final List<String> log;
        final List<FakeTerminal> made = new ArrayList<>();
        final List<String> blocked = new ArrayList<>();

        FakeUi(String name, List<String> log) { this.name = name; this.log = log; }

        final List<String> copied = new ArrayList<>();
        /** BrowserOpen.Port 로 받은 일 */
        final List<String> opened = new ArrayList<>();
        @Override public TerminalBackend newLocalTerminal() { FakeTerminal t = new FakeTerminal(); made.add(t); return t; }
        @Override public boolean moonlightShown() { return false; }
        @Override public void showBrowser(String url) { opened.add("browser " + url); }
        @Override public void showDesktop() { opened.add("desktop"); }
        @Override public void notice(io.github.gjaku1031.pocketop.web.BrowserOpen.Notice kind, String text) { opened.add("notice " + text); }
        @Override public void releasePresentation() { log.add(name + " releasePresentation"); }
        @Override public void onHerdrNotification(String title, String body) { blocked.add(title + " | " + body); }
        @Override public void onSessionEnded() { log.add(name + " onSessionEnded"); }
        @Override public void onCopyRequested(String text) { copied.add(text); }
    }

    /** 기기 쪽: 게스트 준비는 손으로 끝낸다, 타이머도 손으로 넘긴다 */
    static class FakePlatform implements Session.Platform {
        final List<String> alerts = new ArrayList<>();
        /** 게스트 준비를 건 횟수 */
        int prepares;
        final List<Runnable> timers = new ArrayList<>();
        final List<Long> delays = new ArrayList<>();

        @Override public void prepareGuest() { prepares++; }
        /** 사용량을 받는 쪽 (세션이 건 것) */
        final List<java.util.function.Consumer<ClaudeUsage>> usage = new ArrayList<>();
        final List<Boolean> usageWatch = new ArrayList<>();
        @Override public java.util.function.Consumer<Boolean> watchUsage(java.util.function.Consumer<ClaudeUsage> got) {
            usage.add(got);
            return usageWatch::add;
        }
        /** 게스트 herdr 알림 소켓을 듣는 쪽 (세션이 건 것, #412) */
        final List<io.github.gjaku1031.pocketop.herdr.GuestAlerts.Listener> guestAlerts = new ArrayList<>();
        @Override public void listenAlerts(io.github.gjaku1031.pocketop.herdr.GuestAlerts.Listener got) { guestAlerts.add(got); }

        /** 게스트 @pocketop-open 을 듣는 쪽 (세션이 건 것, ADR-0031 결정 7) */
        final List<io.github.gjaku1031.pocketop.web.GuestOpen.Opener> opens = new ArrayList<>();
        @Override public void listenOpen(io.github.gjaku1031.pocketop.web.GuestOpen.Opener open) { opens.add(open); }
        final FakeStreamEngine stream = new FakeStreamEngine();
        int moonlightsMade;
        boolean streaming = true;
        @Override public boolean gameStreaming() { return streaming; }
        @Override public MoonlightStream newMoonlight() { moonlightsMade++; return new MoonlightStream(stream, stream, stream.refresh.rate); }
        @Override public void later(long ms, Runnable r) { delays.add(ms); timers.add(r); }
        /** 알림 id 의 열쇠 (같은 열쇠의 알림은 하나로 묶인다) */
        final List<String> alertKeys = new ArrayList<>();
        @Override public void notify(String title, String body, String key) { alerts.add(title + " | " + body); alertKeys.add(key); }
        /** 붙은 머신의 에이전트 목록을 기다리는 쪽 (세션이 건 것, 답은 손으로) */
        final List<java.util.function.BiConsumer<String, List<AgentList.Agent>>> agentReads = new ArrayList<>();
        /** 읽기를 건 머신 (null = 마지막으로 붙은 머신) */
        final List<String> agentMachines = new ArrayList<>();
        @Override public void herdrAgents(String machine, java.util.function.BiConsumer<String, List<AgentList.Agent>> got) {
            agentMachines.add(machine);
            agentReads.add(got);
        }
        int vibrations;
        @Override public void vibrate() { vibrations++; }
        @Override public void startProgram(io.github.gjaku1031.pocketop.extension.ExtensionRun run, java.util.function.IntConsumer ended) { }
        @Override public void stopProgram(io.github.gjaku1031.pocketop.extension.ExtensionRun run) { }

        /** 붙은 머신 dev 의 목록으로 n 번째 읽기에 답한다 */
        void answer(int n, List<AgentList.Agent> agents) { answer(n, "dev", agents); }
        void answer(int n, String machine, List<AgentList.Agent> agents) { agentReads.get(n).accept(agents == null ? null : machine, agents); }

        void runTimers() { List<Runnable> now = new ArrayList<>(timers); timers.clear(); for (Runnable r : now) r.run(); }
    }

    private final List<String> log = new ArrayList<>();
    private final FakeUi first = new FakeUi("first", log), second = new FakeUi("second", log);

    @Test
    void 처음_붙으면_로컬_터미널을_만들어_시작하고_붙은_쪽이_듣는다() {
        session.attach(first);

        FakeTerminal t = first.made.get(0);
        assertSame(t, session.local());
        assertEquals(1, t.starts);
        assertSame(first, t.listener);
    }

    @Test
    void 다시_설치_전에_멈춘_로컬_셸은_스스로_뜨지_않고_syncGuest_가_한_번_다시_띄운다() {
        session.attach(first);
        FakeTerminal t = first.made.get(0);

        session.stopGuest();   // 설치 화면이 rootfs 를 갈아 끼우기 직전 (#230)
        assertEquals(1, t.finishes);
        assertEquals(0, t.restarts, "갈아 끼우는 동안 옛 rootfs 의 셸을 띄우지 않는다");

        session.syncGuest();   // 끝나면 (바꿔 넣기가 실패해 게스트 세대가 그대로여도)
        assertEquals(1, t.restarts);
        session.syncGuest();
        assertEquals(1, t.restarts, "멈춘 적도 새로 깔린 적도 없으면 그대로");
    }

    @Test
    void 다시_붙으면_살아_있는_로컬_터미널을_그대로_쓰고_새로_붙은_쪽이_듣는다() {
        session.attach(first);
        FakeTerminal t = first.made.get(0);

        session.attach(second);

        assertSame(t, session.local());
        assertEquals(0, second.made.size(), "새 터미널을 만들지 않는다");
        assertEquals(1, t.starts, "셸을 다시 시작하지 않는다");
        assertEquals(0, t.finishes);
        assertSame(second, t.listener);
    }

    @Test
    void 새로_붙기_전에_먼저_붙어_있던_쪽의_모니터_화면을_닫는다() {
        session.attach(first);
        log.clear();

        session.attach(second);

        // 옛 Activity 의 모니터 화면이 먼저 닫혀야 삼성이 미러링으로 되돌리지 않는다
        assertEquals(List.of("first releasePresentation"), log);
    }

    @Test
    void 떨어져도_로컬_터미널은_끝내지_않고_셸이_끝나면_300ms_뒤_새_셸을_띄운다() {
        session.attach(first);
        FakeTerminal t = first.made.get(0);

        session.detach(first);
        assertEquals(0, t.finishes, "화면이 닫혀도 셸은 산다");
        t.shellExits();

        assertEquals(List.of(), log.stream().filter(l -> l.endsWith("onSessionEnded")).toList(), "떨어진 쪽은 더 듣지 않는다");
        assertEquals(0, t.restarts, "바로가 아니라 조금 뒤에");
        assertEquals(List.of(300L), platform.delays);
        platform.runTimers();
        assertEquals(1, t.restarts);
    }

    @Test
    void 먼저_붙었던_쪽이_늦게_떨어져도_지금_붙은_쪽은_그대로_듣는다() {
        // 새 Activity 의 onCreate 가 옛 Activity 의 onDestroy 보다 먼저 올 수 있다
        session.attach(first);
        session.attach(second);
        FakeTerminal t = first.made.get(0);

        session.detach(first);

        assertSame(second, t.listener);
        log.clear();
        session.attach(first);
        assertEquals("second releasePresentation", log.get(0), "여전히 second 가 붙어 있었다");
    }

    // ================= 게스트 준비 · 사용량 · 주소 열기 (ADR-0031) =================
    @Test
    void 처음_붙으면_게스트를_준비하고_다시_붙어도_다시_준비하지_않는다() {
        session.attach(first);
        assertEquals(1, platform.prepares);
        session.detach(first);
        session.attach(second);
        assertEquals(1, platform.prepares);
        assertEquals(1, platform.usage.size(), "사용량도 세션에 한 번만 건다");
        assertEquals(1, platform.opens.size(), "@pocketop-open 도 한 번");
        assertEquals(1, first.made.size() + second.made.size(), "폰 터미널 셸 하나 (모니터 터미널은 없다, #412 ②)");
    }

    @Test
    void 게스트가_연_주소는_지금_붙은_쪽의_브라우저에_열고_떨어진_뒤에는_부르지_않는다() {
        session.attach(first);
        platform.opens.get(0).open("https://example.com");
        assertEquals(List.of("browser https://example.com", "desktop"), first.opened);
        session.attach(second);
        session.detach(first);   // 늦게 온 옛 쪽의 떨어짐: 새 쪽은 그대로
        platform.opens.get(0).open("https://a.dev");
        assertEquals(List.of("browser https://a.dev", "desktop"), second.opened);
        session.detach(second);
        platform.opens.get(0).open("https://b.dev");
        assertEquals(2, first.opened.size());
        assertEquals(2, second.opened.size(), "떨어진 뒤에는 port 를 부르지 않는다");
    }

    @Test
    void herdr_의_터미널_알림은_진동_알림을_내고_붙은_쪽_상태_글에도() {
        session.attach(first);
        session.herdrNotification(null, "", "claude: 입력 대기");
        assertEquals(List.of("claude | 입력 대기"), platform.alerts, "OSC 9 의 '제목: 본문' 을 나눈다");
        assertEquals(List.of("claude | 입력 대기"), first.blocked);
    }

    @Test
    void 붙은_쪽이_없어도_herdr_알림은_진동_알림을_낸다() {
        session.attach(first);
        session.detach(first);
        session.herdrNotification(null, "pi", "끝남: 1");
        session.herdrNotification(null, "", "제목 없는 한 줄");
        assertEquals(List.of("pi | 끝남: 1", " | 제목 없는 한 줄"), platform.alerts, "제목이 있으면(OSC 777) 그대로");
    }

    @Test
    void 게스트_거르개가_보낸_herdr_알림은_프로세스가_뜰_때_한_번_연_소켓으로_와서_붙은_쪽이_없어도_알린다() {
        session.listenAlerts();   // PocketopService.onCreate: Activity 가 붙기 전 (#412 리뷰)
        assertEquals(1, platform.guestAlerts.size(), "Activity 없이 연다");
        platform.guestAlerts.get(0).onAlert("dev", "", "빌드: 끝남");   // 데스크탑 ghostty 안 herdr (Activity 없음)
        assertEquals(List.of("빌드 | 끝남"), platform.alerts);
        assertEquals(1, platform.vibrations);
        session.attach(first);
        session.attach(second);
        session.listenAlerts();
        assertEquals(1, platform.guestAlerts.size(), "소켓은 세션에 하나: 붙어도, 다시 불러도");
    }

    @Test
    void 거르개가_실은_머신에서_패인을_찾는다_마지막으로_붙은_머신이_아니어도() {
        session.attach(first);
        session.listenAlerts();
        platform.guestAlerts.get(0).onAlert("arch", "", "claude finished: Pocketop · 1");
        assertEquals(java.util.Arrays.asList("arch"), platform.agentMachines, "알림이 온 창의 머신 (#412 리뷰)");
        platform.answer(0, "arch", List.of(pane("wT:p2", "idle", "ui", 250)));
        assertEquals(List.of("arch wT:p2"), platform.alertKeys);
        session.herdrNotification(null, "", "claude finished: Pocketop · 1");
        assertEquals(java.util.Arrays.asList("arch", null), platform.agentMachines, "터미널에 바로 온 알림은 머신을 몰라 마지막으로 붙은 머신 (null)");
    }

    @Test
    void 로컬_세션_herdr_의_에이전트_알림은_찾지_않고_바로() {
        session.attach(first);
        session.listenAlerts();
        platform.guestAlerts.get(0).onAlert("", "", "claude finished: Pocketop · 1");
        assertEquals(List.of("claude finished | Pocketop · 1"), platform.alerts);
        assertEquals(0, platform.agentReads.size(), "머신이 없다: 마지막으로 붙은 머신에서 찾지 않는다");
    }

    @Test
    void 폰_터미널에_바로_온_알림은_herdr_에이전트_알림만_붙은_쪽이_없어도() {
        session.attach(first);
        FakeTerminal local = first.made.get(0);
        session.detach(first);
        local.listener.onNotification("", "빌드: 끝남");   // 폰 터미널의 다른 프로그램 (#412 리뷰)
        local.listener.onNotification("빌드", "끝남");     // OSC 777
        assertEquals(List.of(), platform.alerts);
        assertEquals(0, platform.vibrations, "진동도 내지 않는다");
        local.listener.onNotification("", "claude finished: Pocketop · 1");   // 거르개 없이 돈 herdr 의 OSC 9 (#412)
        assertEquals(java.util.Arrays.asList((String) null), platform.agentMachines, "머신을 몰라 마지막으로 붙은 머신에서 찾는다");
        platform.runTimers();
        assertEquals(List.of("claude finished | Pocketop · 1"), platform.alerts);
        assertEquals(1, platform.vibrations);
    }

    /** dev 의 같은 탭 두 패인 ui·arch (#388) */
    static AgentList.Agent pane(String id, String status, String name, long seq) { return pane(id, status, name, seq, false); }

    static AgentList.Agent pane(String id, String status, String name, long seq, boolean muted) {
        return new AgentList.Agent(id, "claude", status, "wT", "Pocketop", 1, name, "터미널 제목", false, seq, "", muted, "");
    }

    @Test
    void 폰_알림을_끈_패인은_진동도_알림도_상태_글도_없다() {
        session.attach(first);
        session.herdrNotification("dev", "", "claude finished: Pocketop · 1");
        platform.answer(0, List.of(pane("wT:p1", "working", "lead", 250), pane("wT:p2", "done", "helper-1", 260, true)));
        platform.runTimers();
        assertEquals(0, platform.vibrations);
        assertEquals(List.of(), platform.alerts);
        assertEquals(List.of(), first.blocked);
    }

    /** 한 탭에서 안 끈 패인이 끝나고, 목록을 읽기 전에 끈 패인도 끝났다가 곧 다시 일해 herdr 가 둘째 알림을 버렸다: 온 알림은 하나뿐이다 */
    @Test
    void 끈_패인이_바로_뒤에_끝나도_안_끈_패인의_알림을_잃지_않는다() {
        session.attach(first);
        session.herdrNotification("dev", "", "claude finished: Pocketop · 1");
        platform.answer(0, List.of(pane("wT:p1", "idle", "lead", 250), pane("wT:p2", "done", "helper-1", 260, true)));
        platform.runTimers();
        assertEquals(1, platform.vibrations);
        assertEquals(List.of("claude finished | Pocketop · 1"), platform.alerts, "누구 것인지 모르니 herdr 글 그대로");
    }

    @Test
    void herdr_에이전트_알림은_머신에서_패인을_찾아_패인_이름으로_패인마다_따로_알린다() {
        session.attach(first);
        session.herdrNotification(null, "", "claude needs attention: Pocketop · 1");
        assertEquals(List.of(), platform.alerts, "알림 글은 패인을 찾을 때까지 기다린다");
        assertEquals(0, platform.vibrations, "진동도: 끈 패인인지 찾아야 안다");
        assertEquals(1, platform.agentReads.size(), "머신 목록은 뒷 스레드에서 (Platform)");
        platform.answer(0, List.of(pane("wT:p2", "idle", "ui", 250), pane("wT:p1", "blocked", "arch", 244)));
        session.herdrNotification(null, "", "claude finished: Pocketop · 1");
        platform.answer(1, List.of(pane("wT:p2", "idle", "ui", 250), pane("wT:p1", "blocked", "arch", 244)));

        assertEquals(List.of("arch | 확인 필요 · Pocketop", "ui | 끝남 · Pocketop"), platform.alerts);
        assertEquals(List.of("dev wT:p1", "dev wT:p2"), platform.alertKeys, "같은 탭 두 패인도 알림 id 가 따로 (머신 이름 붙여)");
        assertEquals(2, platform.vibrations);
        assertEquals(List.of("arch | 확인 필요 · Pocketop", "ui | 끝남 · Pocketop"), first.blocked);
        platform.runTimers();
        assertEquals(2, platform.alerts.size(), "기한이 지나도 다시 알리지 않는다");
    }

    @Test
    void 같은_스페이스에서_연달아_끝난_두_패인은_둘_다_알린다() {
        session.attach(first);
        List<AgentList.Agent> both = List.of(pane("wT:p2", "idle", "ui", 250), pane("wT:p1", "done", "arch", 260));
        session.herdrNotification(null, "", "claude finished: Pocketop · 1");
        session.herdrNotification(null, "", "claude finished: Pocketop · 1");
        platform.answer(0, both);
        platform.answer(1, both);
        assertEquals(List.of("arch | 끝남 · Pocketop", "ui | 끝남 · Pocketop"), platform.alerts, "이미 알린 (패인, seq) 는 건너뛴다");
    }

    @Test
    void 패인을_못_찾거나_머신이_없으면_herdr_글_그대로() {
        session.attach(first);
        session.herdrNotification(null, "", "claude finished: Pocketop · 1 · 작업");
        platform.answer(0, null);   // 로컬 herdr·못 읽음
        session.herdrNotification(null, "", "claude needs attention: Pocketop · 1");
        platform.answer(1, List.of(pane("wT:p2", "working", "ui", 250)));
        assertEquals(List.of("claude finished | Pocketop · 1 · 작업", "claude needs attention | Pocketop · 1"), platform.alerts);
        assertEquals(List.of("claude finished", "claude needs attention"), platform.alertKeys, "지금처럼 제목이 열쇠");
    }

    @Test
    void 머신이_답하지_않으면_기한에_herdr_글_그대로_늦은_답은_버린다() {
        session.attach(first);
        session.herdrNotification(null, "", "claude finished: Pocketop · 1");
        assertTrue(platform.delays.contains(Session.FIND_PANE_MS));
        assertTrue(Session.FIND_PANE_MS <= 3_000, "알림이 몇 초 넘게 늦지 않게");
        platform.runTimers();
        platform.answer(0, List.of(pane("wT:p2", "idle", "ui", 250)));
        assertEquals(List.of("claude finished | Pocketop · 1"), platform.alerts);
    }

    @Test
    void 에이전트_알림이_아니면_찾지_않고_바로() {
        session.attach(first);
        session.herdrNotification(null, "", "빌드: 끝남");
        assertEquals(List.of("빌드 | 끝남"), platform.alerts);
        assertEquals(0, platform.agentReads.size());
    }

    @Test
    void 사용량을_받으면_위_막대에_알린다() {
        int[] changes = {0};
        session.onUsageChanged(() -> changes[0]++);
        session.attach(first);
        ClaudeUsage u = new ClaudeUsage(List.of(), 0, 0, "ok", 0, false);
        platform.usage.get(0).accept(u);
        assertSame(u, session.claudeUsage());
        assertEquals(1, changes[0]);
    }

    @Test
    void 사용량은_보이는_곳이_있는_동안만_받는다() {
        session.attach(first);
        assertEquals(List.of(), platform.usageWatch, "보이는 곳이 없으면 시작하지 않는다");
        for (boolean on : new boolean[]{true, true, false, false, true}) session.showUsage(on);
        assertEquals(List.of(true, false, true), platform.usageWatch);
        session.detach(first);
        session.attach(second);
        assertEquals(List.of(true, false, true), platform.usageWatch, "다시 붙어도 두 번 시작하지 않는다");
    }

    @Test
    void 붙기_전에_보이는_곳이_생겼으면_붙을_때_사용량을_받는다() {
        session.showUsage(true);
        session.attach(first);
        assertEquals(List.of(true), platform.usageWatch);
    }

    @Test
    void 사용량을_보이는_곳은_앞에_있는_데스크탑의_칩과_창이다() {
        List<String> on = List.of("pocketop/bar-usage", "pocketop/bar-clock"), off = List.of("pocketop/bar-clock");
        assertTrue(DesktopBarFeed.usageShown(true, MonitorApp.DESKTOP, on, null));
        assertTrue(DesktopBarFeed.usageShown(true, MonitorApp.DESKTOP, off, "usage"), "칩을 껐어도 열려 있는 창");
        assertFalse(DesktopBarFeed.usageShown(true, MonitorApp.DESKTOP, off, "machine"));
        assertFalse(DesktopBarFeed.usageShown(false, MonitorApp.DESKTOP, on, null), "모니터가 없다");
        assertFalse(DesktopBarFeed.usageShown(true, MonitorApp.MOONLIGHT, on, null), "데스크탑이 뒤에 있다");
    }

    @Test
    void 에이전트는_마스코트가_막대에_보이는_동안만_본다() {
        List<String> on = List.of("pocketop/bar-usage", "pocketop/bar-clock"), off = List.of("pocketop/bar-clock");
        TopBarMeter chip = new TopBarMeter(null, new TopBarMeter.Gauge("5h", 10));
        assertTrue(DesktopBarFeed.agentsShown(true, on, chip));
        assertFalse(DesktopBarFeed.agentsShown(false, on, chip), "데스크탑이 뒤에 있거나 막대 위젯이 없다");
        assertFalse(DesktopBarFeed.agentsShown(true, off, chip), "칩을 껐다");
        assertFalse(DesktopBarFeed.agentsShown(true, on, null), "보일 사용량이 없어 칩이 없다");
    }

    @Test
    void 패널을_못_읽은_서버에는_갈수록_드물게_묻는다() {
        assertEquals(List.of(20_000L, 40_000L, 80_000L, 600_000L, 600_000L), java.util.stream.Stream.of(1, 2, 3, 6, 1000).map(PaneSource::pause).toList());
    }

    @Test
    void 모니터_앱은_처음엔_데스크탑이고_고른_것이_Activity_가_바뀌어도_남는다() {
        assertEquals(MonitorApp.DESKTOP, session.monitorApp(), "모니터를 꽂으면 데스크탑 (ADR-0031 결정 1)");
        session.attach(first);

        session.apps().open(MonitorApp.MOONLIGHT);
        session.detach(first);
        session.attach(second);

        assertEquals(MonitorApp.MOONLIGHT, session.monitorApp());
    }

    @Test
    void 모니터_앱이_문라이트가_되면_스트림이_붙고_다른_앱으로_가면_연결만_끊는다() {
        // 스트림은 세션이 갖는다 (#84): Activity 없이도 모니터 앱을 따라간다
        platform.stream.pc = FakeStreamEngine.pc("집PC", "192.0.2.10");
        session.moonlight().surfaceReady("모니터", null, 2560, 1440);

        session.apps().open(MonitorApp.MOONLIGHT);
        assertEquals(MoonlightStream.State.CONNECTING, session.moonlight().state());

        session.apps().open(MonitorApp.MOONLIGHT);
        assertEquals(1, platform.stream.log.stream().filter("connect 집PC"::equals).count(), "같은 앱을 또 골라도 다시 붙지 않는다");

        session.apps().open(MonitorApp.DESKTOP);
        assertEquals(MoonlightStream.State.IDLE, session.moonlight().state());
        assertEquals("disconnect", platform.stream.log.get(platform.stream.log.size() - 1));
    }

    @Test
    void 연결이_끊긴_뒤_문라이트_타일을_다시_누르면_다시_붙는다() {
        platform.stream.pc = FakeStreamEngine.pc("집PC", "192.0.2.10");
        session.moonlight().surfaceReady("모니터", null, 2560, 1440);
        session.apps().open(MonitorApp.MOONLIGHT);
        platform.stream.events.ended("연결이 끊겼어요 (코드 -1)");
        assertEquals(MoonlightStream.State.IDLE, session.moonlight().state());

        session.apps().open(MonitorApp.MOONLIGHT);   // 모니터 앱은 그대로 문라이트

        assertEquals(MoonlightStream.State.CONNECTING, session.moonlight().state());
        assertEquals(2, platform.stream.log.stream().filter("connect 집PC"::equals).count());
    }

    @Test
    void 스트림_PC_에_눌린_키를_떼는_일은_스트림이_있을_때만_하고_스트림을_만들지는_않는다() {
        // Activity 가 쉬어 갈 때(onPause)마다 부른다: 문라이트를 쓴 적 없는 세션에 스트림(엔진·키 표)을 만들면 안 된다
        session.apps().releaseInput();
        assertEquals(0, platform.moonlightsMade);

        platform.stream.pc = FakeStreamEngine.pc("집PC", "192.0.2.10");
        session.moonlight().surfaceReady("모니터", null, 2560, 1440);
        session.apps().open(MonitorApp.MOONLIGHT);
        platform.stream.events.started();
        session.moonlight().input().key(29, 30, 3, true, 0, 0);
        platform.stream.log.clear();

        session.apps().releaseInput();
        assertEquals(List.of("key 29 ↑"), platform.stream.log);
    }

    @Test
    void 문라이트_스트림은_Activity_가_바뀌어도_같은_것이다() {
        session.attach(first);
        MoonlightStream stream = session.moonlight();

        session.detach(first);
        session.attach(second);

        assertSame(stream, session.moonlight());
    }

    @Test
    void 붙은_적_없는_쪽이_떨어져도_아무_일도_일어나지_않는다() {
        session.detach(first);

        assertNull(session.local());
        assertEquals(List.of(), log);
    }

    // ================= 게임 스트리밍 끄기 (#41) =================
    @Test
    void 게임_스트리밍을_끄면_붙은_연결과_하던_페어링을_멈춘다() {
        platform.stream.pc = FakeStreamEngine.pc("집PC", "192.0.2.10");
        session.moonlight().surfaceReady(new Object(), null, 2560, 1440);
        session.apps().open(MonitorApp.MOONLIGHT);
        session.gameStreamingChanged();
        assertEquals(MonitorApp.MOONLIGHT, session.monitorApp(), "켜져 있다");

        platform.streaming = false;
        session.gameStreamingChanged();
        assertEquals(MonitorApp.DESKTOP, session.monitorApp());
        assertEquals(MoonlightStream.State.IDLE, session.moonlight().state());
        assertEquals(1, session.moonlight().pcs().size(), "PC 목록은 남는다");

        platform.streaming = true;
        session.moonlight().pair("192.0.2.10", "1234");   // 페어링은 모니터 앱이 데스크탑이어도 돈다
        platform.streaming = false;
        session.gameStreamingChanged();
        assertEquals(MoonlightStream.State.IDLE, session.moonlight().state());
    }

    @Test
    void 만든_적_없는_스트림은_끌_때도_만들지_않는다() {
        platform.streaming = false;
        session.gameStreamingChanged();
        assertEquals(0, platform.moonlightsMade);
    }
}
