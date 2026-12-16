package io.github.gjaku1031.pocketop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.moonlight.FakeStreamEngine;
import io.github.gjaku1031.pocketop.moonlight.MoonlightStream;
import io.github.gjaku1031.pocketop.terminal.TerminalBackend;
import io.github.gjaku1031.pocketop.ui.TopBarMeter;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/**
 * 세션에 Activity 가 붙고 떨어질 때 무엇을 만들고, 다시 쓰고, 누구에게 알리는지 (#48).
 * Activity 자리는 {@link FakeUi}, 터미널은 {@link FakeTerminal}, 기기 쪽(주소 열기·Moonlight·타이머)은 {@link FakePlatform}.
 */
class SessionTest {
    private final FakePlatform platform = new FakePlatform();
    private final Session session = new Session(platform);

    /** Activity 자리: 세션이 시킨 일을 순서대로 적어 둔다 */
    static class FakeUi implements Session.Ui {
        final String name;
        final List<String> log;
        final List<FakeTerminal> made = new ArrayList<>();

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
        @Override public void onSessionEnded() { log.add(name + " onSessionEnded"); }
        @Override public void onCopyRequested(String text) { copied.add(text); }
    }

    /** 기기 쪽: 타이머는 손으로 넘긴다 */
    static class FakePlatform implements Session.Platform {
        final List<Runnable> timers = new ArrayList<>();
        final List<Long> delays = new ArrayList<>();

        /** 게스트 @pocketop-open 을 듣는 쪽 (세션이 건 것, ADR-0031 결정 7) */
        final List<io.github.gjaku1031.pocketop.web.GuestOpen.Opener> opens = new ArrayList<>();
        @Override public void listenOpen(io.github.gjaku1031.pocketop.web.GuestOpen.Opener open) { opens.add(open); }
        final FakeStreamEngine stream = new FakeStreamEngine();
        int moonlightsMade;
        boolean streaming = true;
        @Override public boolean gameStreaming() { return streaming; }
        @Override public MoonlightStream newMoonlight() { moonlightsMade++; return new MoonlightStream(stream, stream, stream.refresh.rate); }
        @Override public void later(long ms, Runnable r) { delays.add(ms); timers.add(r); }
        @Override public void startProgram(io.github.gjaku1031.pocketop.extension.ExtensionRun run, java.util.function.IntConsumer ended) { }
        @Override public void stopProgram(io.github.gjaku1031.pocketop.extension.ExtensionRun run) { }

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

    // ================= 주소 열기 (ADR-0031) =================
    @Test
    void 다시_붙어도_주소_듣기와_폰_터미널은_하나() {
        session.attach(first);
        session.detach(first);
        session.attach(second);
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
