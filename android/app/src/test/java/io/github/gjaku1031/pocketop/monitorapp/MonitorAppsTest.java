package io.github.gjaku1031.pocketop.monitorapp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.input.KeyRoute;
import io.github.gjaku1031.pocketop.PocketopActivity;
import io.github.gjaku1031.pocketop.input.HangulInput;
import io.github.gjaku1031.pocketop.moonlight.FakeStreamEngine;
import io.github.gjaku1031.pocketop.moonlight.MoonlightStream;
import io.github.gjaku1031.pocketop.text.TestTexts;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** 모니터 앱 module 과 adapter 둘 (#163): 가짜 화면·컴포지터·스트림으로 앱 바꾸기 흐름을 본다 */
class MonitorAppsTest {
    /** 일어난 일을 순서대로 (화면·컴포지터 모두) */
    private final List<String> log = new ArrayList<>();

    /** 모니터 앱이 바뀜을 듣는 쪽 (폰 화면 상태 모으기 자리, #485): 폰 화면이 보이는 동안만 붙는다 */
    private final Runnable tiles = () -> log.add("tiles");

    /** 화면 쪽 (Activity 자리) */
    private final MonitorApps.Screen screen = new MonitorApps.Screen() {
        @Override public void beforeSwitch() { log.add("before"); }
        @Override public void applyFront() { log.add("apply " + apps.front()); }
        @Override public void afterSwitch() { log.add("after"); }
    };

    /** 컴포지터·게스트 (처음엔 우분투·데스크탑이 깔렸고 데스크탑이 떠 있다) */
    private class FakeCompositor implements DesktopApp.Compositor {
        boolean installed = true, interrupted, desktopInstalled = true, up = true, gaveUp;
        long startingMs;
        @Override public void key(int scan, boolean down) { log.add("gui key " + scan + (down ? " ↓" : " ↑")); }
        @Override public void quit() { log.add("gui quit"); }
        @Override public void restart() { log.add("gui restart"); }
        @Override public void desktopWanted(boolean on) { }
        @Override public io.github.gjaku1031.pocketop.gui.GuiClient client() { return null; }
        @Override public void readNotice(MonitorNotice.State st) {
            st.noUbuntu = !installed;
            st.ubuntuInterrupted = interrupted;
            st.desktopInstalled = desktopInstalled;
            st.desktopUp = up;
            st.gaveUp = gaveUp;
            st.startingMs = startingMs;
        }
    }

    private final FakeCompositor compositor = new FakeCompositor();
    private final List<String> committed = new ArrayList<>();
    private final HangulInput hangul = new HangulInput(on -> { });
    private final HangulInput.Composition text = hangul.open(new HangulInput.Output() {
        @Override public void commit(String t) { committed.add(t); }
        @Override public void preedit(String composing) { }
    });
    private final FakeStreamEngine engine = new FakeStreamEngine();
    private MoonlightStream stream;
    private MonitorApps apps;

    @BeforeEach
    void setUp() {
        engine.pc = FakeStreamEngine.pc("집PC", "192.0.2.10");
        apps = new MonitorApps(new MoonlightApp(() -> {
            if (stream == null) stream = new MoonlightStream(engine, engine, engine.refresh.rate);
            return stream;
        }, () -> stream));
        apps.attach(screen, new DesktopApp(compositor, text));
        apps.addObserver(tiles);
    }

    /** 데스크탑 키 하나 (스캔코드) */
    private static MonitorApps.Key guiKey(int scan, boolean down) {
        return new MonitorApps.Key(0, scan, 1, down, !down, 0, 0, 0, 0, HangulInput.Key.OTHER);
    }

    @Test
    void 처음엔_데스크탑이_앞이다() {
        assertEquals(MonitorApp.DESKTOP, apps.app());
        assertEquals(MonitorApps.Front.DESKTOP, apps.front());
        assertTrue(apps.guiSurface());
        assertFalse(apps.streamSurface());
    }

    @Test
    void 문라이트로_가면_스트림이_붙고_마우스는_스트림_PC_로() {
        stream();   // Surface 가 먼저 있어야 붙는다
        apps.open(MonitorApp.MOONLIGHT);

        assertEquals(MonitorApps.Front.MOONLIGHT, apps.front());
        assertEquals(MoonlightStream.State.CONNECTING, stream.state());
        assertSame(stream.input(), apps.stream());
        assertNull(apps.gui());
        assertEquals(List.of("before", "apply MOONLIGHT", "tiles", "after"), log);
    }

    /** Activity 가 잇는 그대로: 바뀌기 직전에 누른 버튼을 뗀다. 그때 마우스가 가는 곳은 아직 떠나는 앱이어야 한다 */
    @Test
    void 버튼을_누른_채_앱을_바꾸면_떠나는_앱에서_떼고_새_앱에는_새로_누른_것부터_간다() {
        List<String> buttons = new ArrayList<>();
        io.github.gjaku1031.pocketop.gui.GuiClient desktop = new io.github.gjaku1031.pocketop.gui.GuiClient(null) {
            @Override public boolean button(int btn, boolean down) { return buttons.add(down ? "↓" : "↑"); }
        };
        io.github.gjaku1031.pocketop.input.MouseController mouse = new io.github.gjaku1031.pocketop.input.MouseController(
                new io.github.gjaku1031.pocketop.input.MouseController.Host() {
                    @Override public int viewWidth() { return 1920; }
                    @Override public int viewHeight() { return 1080; }
                    @Override public void cursorMoved() { }
                    @Override public io.github.gjaku1031.pocketop.gui.GuiClient gui() { return apps.gui(); }
                    @Override public io.github.gjaku1031.pocketop.moonlight.StreamInput stream() { return apps.stream(); }
                });
        apps.attach(new MonitorApps.Screen() {
            @Override public void beforeSwitch() { mouse.retarget(); }
            @Override public void applyFront() { }
            @Override public void afterSwitch() { }
        }, new DesktopApp(new FakeCompositor() {
            @Override public io.github.gjaku1031.pocketop.gui.GuiClient client() { return desktop; }
        }, text));
        stream();
        int left = android.view.MotionEvent.BUTTON_PRIMARY;

        mouse.shellMoved(0, 0, 0, 0, 0, left);
        apps.switchNext();
        assertEquals(MonitorApp.MOONLIGHT, apps.app());
        assertEquals(List.of("↓", "↑"), buttons, "데스크탑에 눌린 채 남지 않는다");

        engine.events.started();
        engine.log.clear();
        mouse.shellMoved(0, 0, 0, 0, 0, left);
        mouse.shellMoved(0, 0, 0, 0, 0, 0);
        assertFalse(engine.log.stream().anyMatch(l -> l.startsWith("button") || l.startsWith("mouse")), engine.log.toString());
        mouse.shellMoved(0, 0, 0, 0, 0, left);
        assertEquals(1, engine.log.size(), engine.log.toString());
        apps.switchNext();
        assertEquals(MonitorApp.DESKTOP, apps.app());
        mouse.shellMoved(0, 0, 0, 0, 0, 0);
        assertEquals(List.of("↓", "↑"), buttons, "문라이트에서 누른 버튼의 뗌은 데스크탑에 가지 않는다");
    }

    @Test
    void 문라이트_Q_는_연결만_끊고_데스크탑으로_간다() {
        stream();
        apps.open(MonitorApp.MOONLIGHT);
        log.clear();

        apps.switchNext();

        assertEquals(MonitorApp.DESKTOP, apps.app());
        assertEquals(MonitorApps.Front.DESKTOP, apps.front());
        assertEquals(MoonlightStream.State.IDLE, stream.state());
        assertEquals("disconnect", engine.log.get(engine.log.size() - 1));
        assertEquals(List.of("before", "apply DESKTOP", "tiles", "after"), log, "입력 다시 잡기는 입력 잡기 module 몫 (InputCaptureTest)");
        assertNull(apps.stream(), "데스크탑에서는 마우스가 스트림 PC 로 가지 않는다");
    }

    @Test
    void 데스크탑의_Q_는_마지막_스트림_PC_로_가고_다시_누르면_돌아온다() {
        stream();
        apps.switchNext();
        assertEquals(MonitorApp.MOONLIGHT, apps.app());
        assertEquals(MoonlightStream.State.CONNECTING, stream.state());
        apps.switchNext();
        assertEquals(MonitorApp.DESKTOP, apps.app());
    }

    @Test
    void 붙을_PC_가_없으면_데스크탑의_Q_는_갈_곳이_없다() {
        stream();
        assertTrue(canSwitch());
        engine.pc = null;
        assertFalse(canSwitch());
        apps.switchNext();
        assertEquals(MonitorApp.DESKTOP, apps.app());
        assertEquals(List.of(), log);
    }

    private boolean canSwitch() {
        KeyRoute.Input in = new KeyRoute.Input();
        apps.fillRoute(in);
        return in.canSwitch.getAsBoolean();
    }

    @Test
    void 문라이트_Q_로_돌아갈_곳은_늘_데스크탑이다() {
        // 옛 beforeMoonlight 없앰 (#412 기술 결정 5): 문라이트를 다시 골라(다시 붙기) 들어와도 돌아갈 곳은 데스크탑
        stream();
        apps.open(MonitorApp.MOONLIGHT);
        apps.open(MonitorApp.MOONLIGHT);
        apps.switchNext();
        assertEquals(MonitorApp.DESKTOP, apps.app());
    }

    @Test
    void 데스크탑으로_갈_때_아직_안_떴으면_앞은_띄우는_중_안내이고_뜨면_데스크탑() {
        stream();
        apps.open(MonitorApp.MOONLIGHT);
        compositor.up = false;
        compositor.startingMs = 2_000;

        apps.open(MonitorApp.DESKTOP);

        assertEquals(MonitorApps.Front.NOTICE, apps.front());
        assertEquals(MonitorNotice.Kind.STARTING, apps.notice().kind);
        assertEquals("데스크톱 시작 중", apps.notice().title);
        assertTrue(apps.guiSurface(), "안내가 덮어도 Surface 는 넘긴다: 그래야 컴포지터가 데스크탑을 띄운다");

        compositor.up = true;
        assertEquals(MonitorApps.Front.DESKTOP, apps.front());
    }

    @Test
    void 데스크탑을_떠날_때_게스트에_눌린_키를_뗀다() {
        apps.key(KeyRoute.Kind.GUI, guiKey(29, true));    // Ctrl
        apps.key(KeyRoute.Kind.GUI, guiKey(30, true));    // A
        apps.key(KeyRoute.Kind.GUI, guiKey(30, false));
        log.clear();

        apps.open(MonitorApp.MOONLIGHT);

        assertTrue(log.contains("gui key 29 ↑"), log.toString());
        assertFalse(log.contains("gui key 30 ↑"), "이미 뗀 키는 다시 떼지 않는다");
        assertTrue(log.indexOf("gui key 29 ↑") < log.indexOf("apply MOONLIGHT"), "떼기는 앱을 바꾸기 전에");
    }

    @Test
    void 데스크탑을_떠난_뒤에_온_뗌은_데스크탑에_보내지_않는다() {
        apps.key(KeyRoute.Kind.GUI, guiKey(16, true));
        apps.open(MonitorApp.MOONLIGHT);
        apps.open(MonitorApp.DESKTOP);
        log.clear();

        apps.key(KeyRoute.Kind.GUI, guiKey(16, false));   // 이미 뗐다
        assertEquals(List.of(), log);
    }

    @Test
    void 잡기를_놓으면_데스크탑에_눌러_둔_키도_떼고_그_뒤에_온_뗌은_보내지_않는다() {
        // Ctrl+Alt+Shift+K 로 키보드 잡기를 끌 때: 수식키 셋은 게스트에 눌려 있고, 그 뗌은 안드로이드로 가서 데스크탑에 오지 않는다 (#98)
        apps.key(KeyRoute.Kind.GUI, guiKey(29, true));    // Ctrl
        apps.key(KeyRoute.Kind.GUI, guiKey(56, true));    // Alt
        apps.key(KeyRoute.Kind.GUI, guiKey(42, true));    // Shift
        log.clear();

        apps.releaseInput();
        assertEquals(Set.of("gui key 29 ↑", "gui key 56 ↑", "gui key 42 ↑"), Set.copyOf(log));
        assertEquals(3, log.size(), log.toString());

        log.clear();
        apps.key(KeyRoute.Kind.GUI, guiKey(29, false));   // 같은 단축키로 다시 잡은 뒤에 온 진짜 뗌
        assertEquals(List.of(), log, "이미 뗐다");
    }

    @Test
    void 잡기를_놓으면_데스크탑으로_조합_중이던_글자를_확정한다() {
        hangul.setHangul(true);
        apps.key(KeyRoute.Kind.GUI, new MonitorApps.Key(0, 19, 1, true, false, 0, 0, 0, 0, HangulInput.Key.letter('r')));
        assertEquals(List.of(), committed, "조합 중");

        apps.releaseInput();
        assertEquals(List.of("ㄱ"), committed);
    }

    @Test
    void 데스크탑에서_데스크탑을_다시_골라도_키를_떼지_않는다() {
        apps.key(KeyRoute.Kind.GUI, guiKey(29, true));
        log.clear();
        apps.open(MonitorApp.DESKTOP);
        assertFalse(log.contains("gui key 29 ↑"));
    }

    @Test
    void 문라이트에서는_키가_스트림_PC_로_가고_놓으면_PC_키를_뗀다() {
        stream();
        apps.open(MonitorApp.MOONLIGHT);
        engine.events.started();
        engine.log.clear();

        apps.key(KeyRoute.Kind.STREAM, new MonitorApps.Key(29, 29, 3, true, false, 0, 0, 0, 0, HangulInput.Key.OTHER));
        apps.key(KeyRoute.Kind.GUI, guiKey(30, true));   // 문라이트 중에 온 데스크탑 갈래는 버린다
        assertEquals(List.of("key 29 ↓"), engine.log);
        assertFalse(log.contains("gui key 30 ↓"));

        engine.log.clear();
        apps.releaseInput();
        assertEquals(List.of("key 29 ↑"), engine.log);
    }

    @Test
    void 스트림을_만든_적_없으면_놓기가_스트림을_만들지_않는다() {
        apps.releaseInput();
        assertNull(stream);
    }

    @Test
    void 깨짐_세_갈래가_각자의_안내_글로_간다() {
        // (a) 우분투 없음·1단계 끊김 → adb
        compositor.installed = false;
        assertNotice(MonitorNotice.Kind.NO_UBUNTU, "우분투 없음", Texts.get(MonitorNotice.UBUNTU_HINT));
        compositor.installed = true;
        compositor.interrupted = true;
        assertNotice(MonitorNotice.Kind.NO_UBUNTU, "우분투 설치 중단됨", Texts.get(MonitorNotice.UBUNTU_HINT));
        // (b) 데스크탑 안 깔림 → 설치 안내
        compositor.interrupted = false;
        compositor.desktopInstalled = false;
        assertNotice(MonitorNotice.Kind.NO_DESKTOP, "데스크톱 미설치", Texts.get(MonitorNotice.DESKTOP_HINT));
        // (c) 깔렸는데 안 뜸: 잇달아 죽음 / 90초 넘김
        compositor.desktopInstalled = true;
        compositor.up = false;
        compositor.gaveUp = true;
        assertNotice(MonitorNotice.Kind.FAILED, "데스크톱이 반복 종료되어 중지됨", Texts.get(MonitorNotice.FAILED_CRASH_HINT));
        compositor.gaveUp = false;
        compositor.startingMs = MonitorNotice.STARTING_LIMIT_MS + 1;
        assertNotice(MonitorNotice.Kind.FAILED, "데스크톱이 시작되지 않음", Texts.get(MonitorNotice.FAILED_SLOW_HINT));
    }

    private void assertNotice(MonitorNotice.Kind kind, String title, String message) {
        assertEquals(MonitorApps.Front.NOTICE, apps.front());
        MonitorNotice n = apps.notice();
        assertEquals(kind, n.kind);
        assertEquals(title, n.title);
        assertEquals(message, n.message);
    }

    @Test
    void 백업_동안_데스크탑을_내리고_끝나면_다시_띄운다() {
        apps.key(KeyRoute.Kind.GUI, guiKey(29, true));
        log.clear();

        apps.hold(io.github.gjaku1031.pocketop.backup.BackupRunner.Kind.EXPORT.hold, null);

        assertEquals(List.of("gui key 29 ↑", "apply NOTICE", "gui quit", "tiles"), log, "키 떼기 → Surface 거두기 → 컴포지터 내리기");
        assertFalse(apps.guiSurface());
        assertEquals(MonitorNotice.Kind.HELD, apps.notice().kind);
        assertEquals(Texts.get(MonitorNotice.HELD_HINT), apps.notice().message);

        apps.release(io.github.gjaku1031.pocketop.backup.BackupRunner.Kind.IMPORT.hold);   // 다른 까닭이면 풀지 않는다
        assertFalse(apps.guiSurface());

        apps.release(io.github.gjaku1031.pocketop.backup.BackupRunner.Kind.EXPORT.hold);
        assertTrue(apps.guiSurface());
        assertEquals(MonitorApps.Front.DESKTOP, apps.front());
    }

    @Test
    void 데스크탑을_띄우기_전에_미뤄_둔_일이_있으면_그쪽이_붙잡는다() {
        int wine = io.github.gjaku1031.pocketop.R.string.notice_wine_preparing;
        apps.quitDesktop();
        apps.beforeDesktop(() -> { apps.hold(wine, io.github.gjaku1031.pocketop.R.string.notice_wine_preparing_hint); return true; });
        apps.open(MonitorApp.DESKTOP);   // 꺼 둔 데스크탑을 다시 고름 → Windows 프로그램 준비가 먼저
        assertEquals(Integer.valueOf(wine), apps.hold());
        assertFalse(apps.guiSurface());
        apps.release(wine);
        assertTrue(apps.guiSurface());
    }

    /** 리뷰 B1 의 재현: 우분투 갱신이 데스크탑을 내린 채 Windows 프로그램 준비가 겹쳐도, 각자 제 까닭만 풀고 갇히지 않는다 */
    @Test
    void 두_주인의_까닭이_겹쳐도_각자_풀면_데스크탑이_돌아온다() {
        int changing = io.github.gjaku1031.pocketop.R.string.notice_changing_ubuntu, wine = io.github.gjaku1031.pocketop.R.string.notice_wine_preparing;
        apps.hold(changing, null);   // 설정 › 우분투 › 갱신 (데스크톱을 닫고)
        apps.hold(wine, null);       // 갱신이 끝나는 순간 미뤄 둔 Windows 프로그램 준비가 시작
        assertEquals(Integer.valueOf(wine), apps.hold());
        apps.release(changing);      // 갱신 명령이 데스크톱을 되돌림: 준비가 아직 쥐고 있다
        assertEquals(Integer.valueOf(wine), apps.hold());
        assertFalse(apps.guiSurface());
        apps.release(wine);          // 준비 끝: 남이 이미 푼 까닭을 되살리지 않는다
        assertNull(apps.hold());
        assertTrue(apps.guiSurface());

        apps.hold(changing, null);   // 차례가 반대여도
        apps.hold(wine, null);
        apps.release(wine);
        assertEquals(Integer.valueOf(changing), apps.hold(), "남은 주인의 안내로 돌아간다");
        apps.release(changing);
        assertTrue(apps.guiSurface());
    }

    /** 리뷰 R4: 주인이 풀지 못하고 남은 까닭이 있어도 사람이 데스크탑을 끄고 타일을 누르면 돌아온다 (전에도 그랬다) */
    @Test
    void 남은_까닭이_있어도_데스크탑을_끄고_다시_고르면_돌아온다() {
        int backup = io.github.gjaku1031.pocketop.backup.BackupRunner.Kind.EXPORT.hold;
        apps.hold(backup, null);   // 백업이 시간을 넘겨 풀지 못한 채 끝났다고 치자
        apps.quitDesktop();
        apps.open(MonitorApp.DESKTOP);
        assertNull(apps.hold());
        assertTrue(apps.guiSurface());
        apps.release(backup);   // 늦게 온 풀기는 아무것도 하지 않는다
        assertTrue(apps.guiSurface());
    }

    @Test
    void 데스크탑을_끈_채_다른_일이_내리면_그_일이_끝날_때_데스크탑이_돌아온다() {
        int wine = io.github.gjaku1031.pocketop.R.string.notice_wine_preparing;
        apps.quitDesktop();
        apps.hold(wine, null);
        apps.release(wine);
        assertNull(apps.hold(), "전처럼: 다른 까닭이 걸리면 데스크탑 끄기는 빠진다");
        apps.hold(wine, null);
        apps.quitDesktop();
        apps.release(wine);
        assertEquals(Integer.valueOf(MonitorNotice.QUIT), apps.hold(), "일 도중에 끈 것은 남는다");
    }

    @Test
    void 데스크탑을_끈_채_언어를_바꾸면_안내도_그_언어이고_고르면_다시_띄운다() {
        apps.quitDesktop();
        assertEquals("데스크톱 꺼짐", apps.notice().title);
        TestTexts.use("en");
        assertEquals("Desktop closed", apps.notice().title);

        apps.open(MonitorApp.DESKTOP);
        assertNull(apps.hold());
    }

    @Test
    void 데스크탑을_끈_뒤_데스크탑을_고르면_다시_띄우고_백업_중이면_그대로() {
        apps.quitDesktop();
        assertEquals(Texts.get(MonitorNotice.QUIT), apps.notice().title);
        assertEquals(Texts.get(MonitorNotice.QUIT_HINT), apps.notice().message);

        apps.open(MonitorApp.DESKTOP);
        assertNull(apps.hold());
        assertTrue(apps.guiSurface());

        apps.hold(PocketopActivity.REINSTALL_HOLD, null);
        apps.open(MonitorApp.DESKTOP);
        assertEquals(PocketopActivity.REINSTALL_HOLD, apps.hold(), "다시 설치가 끝나면 그쪽이 다시 띄운다");
    }

    @Test
    void 멈춘_데스크탑을_고르면_컴포지터째_다시_띄우고_떠_있으면_그대로() {
        apps.open(MonitorApp.DESKTOP);
        assertFalse(log.contains("gui restart"), "떠 있다");

        compositor.up = false;
        apps.open(MonitorApp.DESKTOP);
        assertFalse(log.contains("gui restart"), "띄우는 중이다");

        compositor.gaveUp = true;
        assertTrue(apps.desktopFailed());
        log.clear();
        apps.open(MonitorApp.DESKTOP);
        assertEquals(List.of("before", "gui restart", "apply NOTICE", "tiles", "after"), log);

        log.clear();
        apps.quitDesktop();
        apps.open(MonitorApp.DESKTOP);
        assertFalse(log.contains("gui restart"), "끈 것은 이미 컴포지터가 내려갔다");
    }

    @Test
    void 안내가_바뀌면_폰_화면이_듣는다() {
        apps.noticeChanged();
        assertEquals(List.of("tiles"), log);
    }

    @Test
    void 데스크탑이_아닐_때만_게스트가_연_주소가_데스크탑으로_바꾼다() {
        apps.showDesktop();
        assertEquals(List.of(), log, "이미 데스크탑이면 아무것도");

        stream();
        apps.open(MonitorApp.MOONLIGHT);
        apps.showDesktop();
        assertEquals(MonitorApp.DESKTOP, apps.app());
    }

    @Test
    void 키_갈래_판단에_지금_앱을_적는다() {
        KeyRoute.Input in = new KeyRoute.Input();
        apps.fillRoute(in);
        assertTrue(in.guiApp);
        assertFalse(in.moonlightApp);

        stream();
        apps.open(MonitorApp.MOONLIGHT);
        apps.fillRoute(in);
        assertFalse(in.guiApp);
        assertTrue(in.moonlightApp);
    }

    @Test
    void 화면이_떨어져도_모니터_앱은_남고_다음_화면이_이어_받는다() {
        stream();
        apps.open(MonitorApp.MOONLIGHT);
        apps.detach(screen);
        apps.removeObserver(tiles);   // 화면이 내려가면 폰 화면도 안 보인다
        log.clear();

        apps.open(MonitorApp.MOONLIGHT);   // 화면 없이 (다시 붙기)
        assertEquals(List.of(), log);
        assertEquals(MonitorApp.MOONLIGHT, apps.app());

        apps.attach(screen, new DesktopApp(compositor, text));
        apps.switchNext();
        assertEquals(MonitorApp.DESKTOP, apps.app());
        assertTrue(log.contains("apply DESKTOP"), "다음 화면이 데스크탑을 보인다");
    }

    /** 문라이트 스트림을 만들고 모니터 Surface 를 준다 (Surface 가 있어야 붙는다) */
    private void stream() {
        if (stream == null) stream = new MoonlightStream(engine, engine, engine.refresh.rate);
        stream.surfaceReady("모니터", null, 2560, 1440);
    }

    // ================= 즐겨찾기의 단축키 (#157) =================
    private static final io.github.gjaku1031.pocketop.favourite.Shortcut KEYS = io.github.gjaku1031.pocketop.favourite.Shortcut.parse("Ctrl+Z");

    @Test
    void 단축키는_데스크탑의_배열로_치고_쥐고_있던_키를_먼저_뗀다() {
        apps.key(KeyRoute.Kind.GUI, guiKey(56, true));
        log.clear();

        assertTrue(apps.strike(KEYS, io.github.gjaku1031.pocketop.input.KeyboardLayout.DE));

        assertEquals(List.of("gui key 56 ↑", "gui key 29 ↓", "gui key 21 ↓", "gui key 21 ↑", "gui key 29 ↑"), log);
    }

    @Test
    void 모니터에_안내가_떠_있으면_단축키를_보내지_않는다() {
        compositor.up = false;
        compositor.gaveUp = true;
        assertFalse(apps.strike(KEYS, io.github.gjaku1031.pocketop.input.KeyboardLayout.US));
        assertEquals(List.of(), log);
    }

    @Test
    void 스트리밍이_앞이면_단축키는_PC_로_간다() {
        stream();
        apps.open(MonitorApp.MOONLIGHT);
        assertFalse(apps.strike(KEYS, io.github.gjaku1031.pocketop.input.KeyboardLayout.DE), "아직 영상이 오지 않는다");
        engine.events.started();
        engine.log.clear();
        assertTrue(apps.strike(KEYS, io.github.gjaku1031.pocketop.input.KeyboardLayout.DE));
        // KEYCODE_CTRL_LEFT 113, KEYCODE_Z 54: PC 로는 글자를 보낸다
        assertEquals(List.of("key 113 ↓ mod=2", "key 54 ↓ mod=2", "key 54 ↑ mod=2", "key 113 ↑"), engine.log);
    }
}
