package io.github.gjaku1031.pocketop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.extension.ExtensionSetting;
import io.github.gjaku1031.pocketop.extension.ExtensionSettings.Shown;
import io.github.gjaku1031.pocketop.gui.GuiClient;
import io.github.gjaku1031.pocketop.gui.GuiCommands;
import io.github.gjaku1031.pocketop.ui.TileGrid;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 디버그 명령: 꺼내기·미뤄 실행·답 한 줄 (#158), 낱말 → 처리기 등록표 (#483).
 * 처리기는 운영(PocketopDebugWords·PhoneScreen)이 붙이는 것과 같은 {@link DebugWords} 것이고, 끝(Pocketop 의 일)만 가짜다
 */
class DebugCommandsTest {
    final List<String> did = new ArrayList<>();
    final List<String> replies = new ArrayList<>();
    final List<Runnable> later = new ArrayList<>();
    MonitorApp app = MonitorApp.DESKTOP;
    boolean guiConnected = true;
    boolean circling, captureOn = true;
    boolean open = true;
    /** 게임 스트리밍이 켜졌다 (#41) */
    boolean streaming = true;
    String mouseBlocked;
    /** 가짜 종료의 막은 까닭 (null = 끄는 중) */
    String quitBlocked;
    /** 가짜 무선 디버깅 타일이 뒤집은 뒤의 상태 */
    String wirelessAfter = PocketopActivity.WIRELESS_OFF;
    /** pocketop 명령의 답은 끝난 뒤에 온다: 시험이 불러 준다 */
    final List<java.util.function.Consumer<String>> pocketopAnswers = new ArrayList<>();
    final List<java.util.function.Consumer<String>> raceAnswers = new ArrayList<>();

    final GuiCommands gui = new GuiCommands() {
        @Override public boolean move(int x, int y) { did.add("move " + x + " " + y); return guiConnected; }
        @Override public boolean button(int btn, boolean down) { did.add("button " + btn + " " + down); return guiConnected; }
        @Override public boolean key(int evdev, boolean down) { did.add("key " + evdev + " " + down); return guiConnected; }
        @Override public boolean cmd(String c) { did.add("cmd " + c); return guiConnected; }
        @Override public String pace(String setting) { did.add("pace " + setting); return "보냄: " + setting; }
    };

    /** 가짜 startExport 의 거절 까닭 (null = 시작함) */
    String exportRefused;

    final DebugCommands debug = new DebugCommands(later::add, replies::add, () -> open);
    final DebugWords.Delay delay = (r, ms) -> later.add(r);

    {
        debug.key(DebugCommands.GUICMD, DebugWords.guicmd(gui));
        debug.key(DebugCommands.MOON, DebugWords.moon(() -> streaming, () -> app, this::open, c -> { did.add("moon " + c); return "가짜 답"; }));
        debug.key(DebugCommands.WEB, c -> { did.add("web " + c); return "가짜 웹 답"; });
        debug.key(DebugCommands.FONT, c -> { did.add("font " + c); return "가짜 글꼴 답"; });
        debug.key(DebugCommands.MOUSE, DebugWords.mouseInput(() -> app, new DebugWords.MouseEntry() {
            @Override public String blocked() { return mouseBlocked; }
            @Override public void move(int x, int y) { did.add("mouse move " + x + "," + y); }
        }));
        debug.keyLater(DebugCommands.POCKETOP, (c, answer) -> { did.add("pocketop " + c); pocketopAnswers.add(answer); });
        debug.keyLater(DebugCommands.RACE, (c, answer) -> { did.add("race " + c); raceAnswers.add(answer); });

        debug.attach("app", DebugWords.app(this::open));
        debug.attach("quit", DebugWords.quit(() -> did.add("quit")));
        debug.attach("pocketopquit", DebugWords.pocketopQuit(() -> { did.add("pocketopquit"); return quitBlocked; }));
        debug.attach("wireless", DebugWords.wireless(() -> { did.add("wireless"); return wirelessAfter; }, s -> did.add("back " + s)));
        debug.attach("pace", gui::pace);
        debug.attach("export", DebugWords.export(pw -> { did.add("export " + new String(pw)); return exportRefused; }));
        debug.attach("restoretest", DebugWords.restoreTest(pw -> { did.add("restoretest " + new String(pw)); return "시작"; }));
        debug.attach("guest", DebugWords.guest(s -> { did.add("guest " + s); return "가짜 설치 답"; }));
        debug.attach("move", DebugWords.move(gui));
        debug.attach("click", DebugWords.click(false, gui, (x, y) -> did.add("point " + x + " " + y), delay));
        debug.attach("rclick", DebugWords.click(true, gui, (x, y) -> did.add("point " + x + " " + y), delay));
        debug.attach("key", DebugWords.key(gui, delay));
        debug.attach("combo", DebugWords.combo(gui, delay));
        debug.attach("mouse", DebugWords.mouse(new DebugWords.MouseMeasure() {
            @Override public boolean circle(io.github.gjaku1031.pocketop.input.MouseCircle c) { circling = true; did.add("circle " + c.describe()); return captureOn; }
            @Override public boolean stop() { boolean was = circling; circling = false; did.add("stop"); return was; }
            @Override public String lag(int seconds, int waitSeconds) { did.add("lag " + seconds + " " + waitSeconds); return "가짜 재기"; }
            @Override public String unbuffered(boolean on) { did.add("unbuffered " + on); return "가짜 받기"; }
            @Override public String probe(String way) { did.add("probe " + way); return "가짜 탐침"; }
        }));
        debug.attach("usage", c -> { did.add("usage " + c); return "가짜 사용량"; });
        debug.attach("headline", DebugWords.headline(w -> { did.add("headline " + w); return "가짜 머리줄"; }));
        debug.attach("toast", DebugWords.toast((kind, text) -> { did.add("toast " + kind + " " + text); return "가짜 알림"; },
                text -> { did.add("progress " + text); return "가짜 진행"; }));
        debug.attach("mic", c -> { did.add("mic " + c); return "마이크 OFF"; });
        debug.attach("page", DebugWords.page(p -> { did.add("page " + p); return "가짜 페이지"; }));
        debug.attach("capture", DebugWords.capture(() -> did.add("capture keyboard"), () -> did.add("capture mouse"), () -> "가짜 잡기"));
        debug.attach("monitor", DebugWords.monitor(() -> { did.add("monitor"); return "앞: 데스크탑"; },
                t -> { did.add("notice " + t); return "가짜 창"; }, () -> { did.add("rates"); return "가짜 목록"; },
                () -> { did.add("help"); return "가짜 안내"; }));
        debug.attach("desktop-bar", c -> { did.add("desktop-bar " + c); return "데스크탑 막대"; });
        debug.attach("clip", c -> { did.add("clip " + c); return "표시"; });
        debug.attach("camera", DebugWords.camera(n -> { did.add("camera use" + n); return "카메라: 1"; }, () -> { did.add("camera status"); return "카메라: 꺼짐"; }));
    }

    private void open(MonitorApp a) { app = a; did.add("app " + a); }

    /** 가짜 인텐트 extra: 꺼내면 지운다 */
    static DebugCommands.Extras extras(Map<String, String> m) { return m::remove; }

    private void runLater() {
        while (!later.isEmpty()) later.remove(0).run();
    }

    @Test
    void 명령을_꺼내면_extra_를_지우고_실행은_미룬다() {
        Map<String, String> m = new HashMap<>(Map.of("gui", "app ubuntu", "other", "x"));
        assertTrue(debug.take(extras(m)));
        assertEquals(Map.of("other", "x"), m, "처리한 extra 만 지운다: 다시 만들어져도 두 번 돌지 않게");
        assertTrue(did.isEmpty(), "세션·모니터 화면이 준비된 뒤(메인 스레드 다음 차례)에 돈다");
        runLater();
        assertEquals(List.of("app DESKTOP"), did);
        assertEquals(List.of("gui app → 모니터 앱 ubuntu"), replies);
        assertFalse(debug.take(extras(m)), "한 번 꺼낸 명령은 다시 없다");
    }

    @Test
    void 디버그_명령이_없는_실행은_꺼낼_것이_없다() {
        assertFalse(debug.take(extras(new HashMap<>())));
        assertTrue(later.isEmpty());
    }

    @Test
    void 한_인텐트에_여럿이면_guicmd_moon_gui_순서로_모두() {
        Map<String, String> m = new HashMap<>(Map.of("gui", "quit", "moon", "status", "guicmd", "true"));
        debug.take(extras(m));
        runLater();
        assertEquals(List.of("cmd true", "moon status", "quit"), did);
        assertEquals(List.of("guicmd true → 보냄 (결과는 files/gui/cmd.log)", "moon status → 가짜 답", "gui quit → 데스크탑 끔"), replies);
        assertTrue(m.isEmpty());
    }

    @Test
    void 주인이_없는_낱말은_모르는_명령이_아니라_주인_없음으로_답한다() {
        // #483 T27: 낱말은 늘 등록돼 있다. 폰 화면이 떨어져 있으면 그 낱말들은 '폰 화면 없음'
        DebugCommands bare = new DebugCommands(later::add, replies::add, () -> true);
        assertEquals("gui usage → 폰 화면 없음", bare.run("gui", "usage"));
        assertEquals("gui headline → 폰 화면 없음", bare.run("gui", "headline all"));
        assertEquals("gui page → 폰 화면 없음", bare.run("gui", "page home"));
        assertEquals("gui toast → 폰 화면 없음", bare.run("gui", "toast info 글"));
        assertEquals("gui monitor → 폰 화면 없음", bare.run("gui", "monitor rates"));
        assertEquals("gui app → Pocketop 화면 없음", bare.run("gui", "app ubuntu"));
        assertEquals("moon status → Pocketop 화면 없음", bare.run("moon", "status"));
        assertEquals("pocketop settings → Pocketop 화면 없음", bare.run("pocketop", "settings"), "늦게 답하는 키도 주인이 없으면 바로 답한다");
        assertTrue(bare.run("gui", "hello").startsWith("gui hello → 모르는 명령: hello (app·"));
        assertEquals("gui usage → " + DebugCommands.CLOSED,
                new DebugCommands(later::add, replies::add, () -> false).run("gui", "usage"), "관문이 주인 없음보다 먼저");
    }

    @Test
    void 붙였던_주인이_떼면_주인_없음으로_다시_붙이면_그_처리기로() {
        debug.detach("usage");
        assertEquals("gui usage → 폰 화면 없음", debug.run("gui", "usage"));
        debug.attach("usage", c -> "새 폰 화면");
        assertEquals("gui usage → 새 폰 화면", debug.run("gui", "usage"));
    }

    @Test
    void 목록에_없는_낱말과_키는_붙일_수_없다() {
        // '모르는 명령' 줄은 tools/debug 가 읽는다: 새 낱말은 목록(순서)에 먼저 넣는다
        assertThrows(IllegalArgumentException.class, () -> debug.attach("nope", c -> ""));
        assertThrows(IllegalArgumentException.class, () -> debug.key("nope", c -> ""));
        assertThrows(IllegalArgumentException.class, () -> debug.key(DebugCommands.GUI, c -> ""), "gui 는 낱말마다 붙인다");
        assertThrows(IllegalArgumentException.class, () -> debug.keyLater(DebugCommands.MOON, (c, a) -> { }));
    }

    @Test
    void pocketopquit_은_종료_타일의_시험용_길_데스크탑_끄기와_다르다() {
        // #496: 무선 디버깅만 빼고 종료 순서를 돈다 (VM 의 adb 가 끊기지 않게). gui quit 은 그대로 데스크탑 끄기
        assertEquals("gui pocketopquit → 끄는 중 (무선 디버깅은 그대로, 진행은 로그 PocketopQuit)", debug.run("gui", "pocketopquit"));
        assertEquals(List.of("pocketopquit"), did);
        quitBlocked = "우분투 설치 중이에요";
        assertEquals("gui pocketopquit → 막음: 우분투 설치 중이에요", debug.run("gui", "pocketopquit"));
        assertEquals("gui quit → 데스크탑 끔", debug.run("gui", "quit"));
    }

    @Test
    void wireless_는_무선_디버깅_타일을_누른_것_초를_주면_그만큼_뒤에_되돌림() {
        // #499: 끄면 VM 의 adb 도 끊긴다. 초를 주면 Pocketop 이 그 뒤에 되돌려 다시 붙을 수 있다 (상한 60초)
        assertEquals("gui wireless → 꺼짐", debug.run("gui", "wireless"));
        assertEquals("gui wireless → 꺼짐 (20초 뒤 다시 켬)", debug.run("gui", "wireless 20"));
        assertEquals("gui wireless → 꺼짐 (60초 뒤 다시 켬)", debug.run("gui", "wireless 60"));
        assertEquals(List.of("wireless", "wireless", "back 20", "wireless", "back 60"), did);
        did.clear();
        // #528: 값이 1~60 정수가 아니면 끄지 않는다 (끄기만 하면 VM adb 가 끊긴 채 남는다)
        for (String bad : List.of("wireless x", "wireless 0", "wireless 99", "wireless -5", "wireless 1.5")) {
            assertEquals("gui wireless → 쓰는 법: wireless [다시 켤 초 1~60]", debug.run("gui", bad), bad);
        }
        assertEquals(List.of(), did, "잘못된 값이면 토글 0번");
        did.clear();
        wirelessAfter = PocketopActivity.WIRELESS_ON;
        assertEquals("gui wireless → 켜짐", debug.run("gui", "wireless 20"), "켠 것은 되돌리지 않는다");
        assertEquals(List.of("wireless"), did);
    }

    @Test
    void 답_줄은_키_첫_낱말_화살표_답() {
        assertEquals("moon status → 가짜 답", debug.run("moon", "  status "));
        assertEquals("gui pace → 보냄: on 2000", debug.run("gui", "pace  on 2000"));
        assertEquals("guicmd bash → 보냄 (결과는 files/gui/cmd.log)", debug.run("guicmd", "bash /tmp/x.cmd"));
        guiConnected = false;
        assertEquals("guicmd bash → 연결되면 보냄 (결과는 files/gui/cmd.log)", debug.run("guicmd", "bash /tmp/x.cmd"));
        assertEquals(replies.get(replies.size() - 1), "guicmd bash → 연결되면 보냄 (결과는 files/gui/cmd.log)");
    }

    @Test
    void 처리기가_던지면_실패_줄() {
        debug.attach("mic", c -> { throw new IllegalStateException("가짜"); });
        assertEquals("gui mic → 실패: java.lang.IllegalStateException: 가짜", debug.run("gui", "mic"));
    }

    @Test
    void 박자_값은_GuiClient_에_그대로_넘긴다() {
        debug.run("gui", "pace raw 30 8");
        assertEquals(List.of("pace raw 30 8"), did);
    }

    @Test
    void 옛_이름_terminal_browser_는_데스크탑_모르는_이름은_열지_않는다() {
        // #412 ②: 모니터 터미널을 없앴다. 옛 도구가 app terminal 을 보내도 데스크탑을 연다 (ADR-0031 결정 1)
        app = MonitorApp.MOONLIGHT;
        assertEquals("gui app → 모니터 앱 ubuntu", debug.run("gui", "app terminal"));
        assertEquals(MonitorApp.DESKTOP, app);
        app = MonitorApp.MOONLIGHT;
        assertEquals("gui app → 모니터 앱 ubuntu", debug.run("gui", "app browser"));
        did.clear();
        app = MonitorApp.MOONLIGHT;
        assertEquals("gui app → 모르는 값: nope — ubuntu|moonlight (열지 않음)", debug.run("gui", "app nope"));
        assertEquals("gui app → 모르는 값: (이름 없음) — ubuntu|moonlight (열지 않음)", debug.run("gui", "app"));
        assertEquals(MonitorApp.MOONLIGHT, app, "모르는 이름이면 그대로");
        assertTrue(did.isEmpty());
    }

    @Test
    void 연결이_없으면_입력은_버렸다고_답한다() {
        guiConnected = false;
        assertEquals("gui move → 버림: 컴포지터에 연결 안 됨 (데스크탑을 띄운 뒤 다시)", debug.run("gui", "move 1 2"));
        assertTrue(debug.run("gui", "key 30").startsWith("gui key → 버림"));
    }

    @Test
    void click_은_커서를_옮기고_누르고_뗀다() {
        assertEquals("gui rclick → 보냄", debug.run("gui", "rclick 100 200"));
        runLater();
        assertEquals(List.of("point 100 200", "move 100 200",
                "button " + GuiClient.BTN_RIGHT + " true", "button " + GuiClient.BTN_RIGHT + " false"), did);
        did.clear();
        assertEquals("gui click → 보냄", debug.run("gui", "click 1 2"));
        runLater();
        assertEquals(List.of("point 1 2", "move 1 2", "button " + GuiClient.BTN_LEFT + " true", "button " + GuiClient.BTN_LEFT + " false"), did);
        did.clear();
        assertEquals("gui key → 보냄", debug.run("gui", "key 30"));
        runLater();
        assertEquals(List.of("key 30 true", "key 30 false"), did);
    }

    @Test
    void combo_는_누르고_거꾸로_뗀다() {
        assertEquals("gui combo → 보냄", debug.run("gui", "combo 29 57"));
        runLater();
        assertEquals(List.of("key 29 true", "key 57 true", "key 57 false", "key 29 false"), did);
    }

    @Test
    void 숫자가_틀리거나_없으면_쓰는_법() {
        assertEquals("gui move → 쓰는 법: move X Y", debug.run("gui", "move 1"));
        assertEquals("gui click → 쓰는 법: click X Y", debug.run("gui", "click a b"));
        assertEquals("gui rclick → 쓰는 법: rclick X Y", debug.run("gui", "rclick"));
        assertEquals("gui key → 쓰는 법: key <evdev>", debug.run("gui", "key"));
        assertEquals("gui combo → 쓰는 법: combo <evdev> <evdev> …", debug.run("gui", "combo"));
        assertEquals("gui combo → 쓰는 법: combo <evdev> <evdev> …", debug.run("gui", "combo 29 x"));
        assertTrue(did.isEmpty());
    }

    @Test
    void 모르는_명령은_아는_명령을_알려_준다() {
        String line = debug.run("gui", "hello");
        assertTrue(line.startsWith("gui hello → 모르는 명령: hello"));
        assertTrue(line.contains("pace"));
        // tools/debug 와 docs/DEBUGGING.md 가 읽는 목록: 낱말과 순서를 글자 그대로 (#483 등록표 전후 같음)
        assertEquals("gui hello → 모르는 명령: hello (app·quit·pocketopquit·wireless·pace·export·restoretest·guest·guide·move·click·rclick·key·combo"
                + "·mouse·usage·headline·toast·mic·page·capture·monitor·desktop-bar·clip·camera·notice·keyboard·files·shellinput·widget·feature·extension·crash)", line);
        assertEquals("gui  → 모르는 명령:  (app·quit·pocketopquit·wireless·pace·export·restoretest·guest·guide·move·click·rclick·key·combo"
                + "·mouse·usage·headline·toast·mic·page·capture·monitor·desktop-bar·clip·camera·notice·keyboard·files·shellinput·widget·feature·extension·crash)", debug.run("gui", " "));
        assertEquals("mouse click → 모르는 명령: click (move X Y)", debug.run("mouse", "click 1 2"));
    }

    @Test
    void monitor_notice_는_모니터_상태_창을_그_글로() {
        assertEquals("gui monitor → 가짜 창", debug.run("gui", "monitor notice 모니터 깨어나는 중"));
        debug.run("gui", "monitor notice");
        assertEquals(List.of("notice 모니터 깨어나는 중", "notice 외부 모니터 없음"), did, "빈 글이면 '외부 모니터 없음'");
        assertEquals("gui monitor → 앞: 데스크탑", debug.run("gui", "monitor"), "인자 없으면 모니터 화면 한 줄 그대로");
    }

    @Test
    void monitor_rates_는_주사율_목록_창() {
        assertEquals("gui monitor → 가짜 목록", debug.run("gui", "monitor rates"));
        assertEquals(List.of("rates"), did);
        assertEquals("gui monitor → 쓰는 법: monitor | monitor notice [글] | monitor rates | monitor help", debug.run("gui", "monitor rates x"),
                "뒤에 글이 더 붙으면 쓰는 법");
        assertEquals("gui monitor → 쓰는 법: monitor | monitor notice [글] | monitor rates | monitor help", debug.run("gui", "monitor what"));
    }

    @Test
    void monitor_help_는_케이블_안내_창() {
        assertEquals("gui monitor → 가짜 안내", debug.run("gui", "monitor help"));
        assertEquals(List.of("help"), did);
    }

    @Test
    void usage_는_사용량_패널의_줄을_답한다() {
        assertEquals("gui usage → 가짜 사용량", debug.run("gui", "usage"));
        debug.run("gui", "usage off");
        assertEquals(List.of("usage ", "usage off"), did, "뒤의 글을 그대로 넘긴다 (빈 값 = 줄들)");
    }

    @Test
    void toast_는_종류와_글을_머리줄_잠깐_알림으로() {
        // #461 실기: 5초 뒤 사라지는지 스크린샷 두 장. 글은 띄어쓰기째 넘긴다
        assertEquals("gui toast → 가짜 알림", debug.run("gui", "toast warn Chrome 실패 — 다시"));
        debug.run("gui", "toast 안내 백업: 저장했어요");
        debug.run("gui", "toast progress 백업: 3/10");
        debug.run("gui", "toast end");
        assertEquals(List.of("toast WARN Chrome 실패 — 다시", "toast INFO 백업: 저장했어요", "progress 백업: 3/10", "progress null"), did,
                "진행 글은 끝낼 때까지: end 로 끝낸다");
        assertEquals("gui toast → 쓰는 법: toast info|warn|progress <글> | toast end", debug.run("gui", "toast 모름 글"));
        assertEquals("gui toast → 쓰는 법: toast info|warn|progress <글> | toast end", debug.run("gui", "toast warn"));
        assertEquals("gui toast → 쓰는 법: toast info|warn|progress <글> | toast end", debug.run("gui", "toast"));
    }


    @Test
    void headline_은_첫_낱말_없으면_off() {
        assertEquals("gui headline → 가짜 머리줄", debug.run("gui", "headline claude"));
        debug.run("gui", "headline");
        assertEquals(List.of("headline claude", "headline off"), did);
    }

    @Test
    void page_는_폰_화면을_그_페이지로_없으면_home() {
        assertEquals("gui page → 폰 페이지 CAMERA: 가짜 페이지", debug.run("gui", "page camera"));
        debug.run("gui", "page");
        assertEquals("gui page → 모르는 페이지: nope", debug.run("gui", "page nope"));
        assertEquals(List.of("page CAMERA", "page HOME"), did);
    }

    @Test
    void 페어링과_연결은_모니터_앱부터_문라이트로() {
        debug.run("moon", "connect");
        assertEquals(List.of("app MOONLIGHT", "moon connect"), did);
        did.clear();
        debug.run("moon", "connect");
        assertEquals(List.of("moon connect"), did, "이미 문라이트면 다시 열지 않는다");
        did.clear();
        app = MonitorApp.DESKTOP;
        debug.run("moon", "status");
        assertEquals(List.of("moon status"), did, "상태 보기는 모니터 앱을 바꾸지 않는다");
        did.clear();
        streaming = false;
        assertTrue(debug.run("moon", "connect").contains("꺼져 있다"));
        assertEquals(List.of(), did, "꺼진 게임 스트리밍은 디버그로도 시작하지 않는다");
    }

    @Test
    void 연결이_없으면_click_은_누르기와_떼기를_잡지_않는다() {
        guiConnected = false;
        assertTrue(debug.run("gui", "click 5 6").startsWith("gui click → 버림"));
        assertTrue(later.isEmpty(), "그새 연결되면 엉뚱한 자리를 누른다");
        assertTrue(debug.run("gui", "key 30").startsWith("gui key → 버림"));
        assertTrue(debug.run("gui", "combo 29 57").startsWith("gui combo → 버림"));
        assertTrue(later.isEmpty());
        assertEquals(List.of("point 5 6", "move 5 6", "key 30 true", "key 29 true"), did);
    }

    @Test
    void combo_가_중간에_끊기면_눌린_데까지만_뗀다() {
        GuiCommands half = new GuiCommands() {
            int n;
            @Override public boolean move(int x, int y) { return true; }
            @Override public boolean button(int btn, boolean down) { return true; }
            @Override public boolean key(int evdev, boolean down) { did.add("key " + evdev + " " + down); return !down || ++n < 2; }
            @Override public boolean cmd(String c) { return true; }
            @Override public String pace(String setting) { return ""; }
        };
        debug.attach("combo", DebugWords.combo(half, delay));
        assertEquals("gui combo → 실패: 1/3 개만 누름 (컴포지터 연결이 끊김)", debug.run("gui", "combo 29 42 57"));
        runLater();
        assertEquals(List.of("key 29 true", "key 42 true", "key 29 false"), did);
    }

    @Test
    void 처음_만들어질_때만_명령을_받는다() {
        Map<String, String> m = new HashMap<>(Map.of("gui", "app ubuntu"));
        debug.created(extras(m), false, false);
        assertEquals(Map.of("gui", "app ubuntu"), m, "복원(b != null)에서는 건드리지 않는다");
        assertTrue(later.isEmpty());
        debug.created(extras(m), true, true);
        assertTrue(later.isEmpty(), "최근 앱 목록에서 다시 연 것은 처음 인텐트가 다시 온 것");
        debug.created(extras(m), false, true);
        runLater();
        assertEquals(List.of("app DESKTOP"), did);
        assertTrue(m.isEmpty());
    }

    @Test
    void 디버그가_아닌_새_인텐트는_디버그_명령이_아니라고_답한다() {
        // 그때 PocketopActivity 가 폰 화면을 시작 페이지로 (#102)
        assertFalse(debug.newIntent(extras(new HashMap<>()), false));
        Map<String, String> m = new HashMap<>(Map.of("moon", "status"));
        assertFalse(debug.newIntent(extras(m), true), "최근 앱 목록에서 다시 연 것은 명령으로 보지 않는다");
        assertTrue(later.isEmpty());
        assertTrue(debug.newIntent(extras(m), false));
        runLater();
        assertEquals(List.of("moon status"), did);
    }

    @Test
    void mouse_circle_은_기본값으로_시작하고_stop_으로_멈춘다() {
        assertEquals("gui mouse → 원 그리기 시작: 30초, 반지름 300px, 초당 1바퀴 (진짜 마우스가 움직이면 멈춤)", debug.run("gui", "mouse circle"));
        assertEquals("gui mouse → 원 그리기 시작: 10초, 반지름 200px, 초당 0.5바퀴 (진짜 마우스가 움직이면 멈춤)", debug.run("gui", "mouse circle 10 200 0.5"));
        assertEquals("gui mouse → 멈춤", debug.run("gui", "mouse stop"));
        assertEquals("gui mouse → 돌고 있지 않음", debug.run("gui", "mouse stop"));
        captureOn = false;
        assertEquals("gui mouse → 원 그리기 시작: 30초, 반지름 300px, 초당 1바퀴 (진짜 마우스가 움직이면 멈춤. 마우스 잡기 꺼짐: 커서는 숨은 채)",
                debug.run("gui", "mouse circle"));
    }

    /** gui mouse 의 쓰는 법 (tools/debug 가 읽는 글 그대로) */
    static final String MOUSE_USAGE = "쓰는 법: mouse circle [초] [반지름px] [초당 바퀴] | mouse stop | mouse lag [초] [기다림초]"
            + " | mouse unbuffered on|off | mouse probe stats|sparse|swap";

    @Test
    void mouse_circle_의_틀린_값은_시작하지_않는다() {
        assertEquals("gui mouse → " + MOUSE_USAGE, debug.run("gui", "mouse circle abc"));
        assertTrue(debug.run("gui", "mouse circle 0").startsWith("gui mouse → 모르는 값: 초는"));
        assertTrue(debug.run("gui", "mouse circle 0").endsWith(" (mouse circle [초] [반지름px] [초당 바퀴] | mouse stop | mouse lag [초] [기다림초]"
                + " | mouse unbuffered on|off | mouse probe stats|sparse|swap)"));
        assertEquals("gui mouse → " + MOUSE_USAGE, debug.run("gui", "mouse"));
        assertTrue(did.isEmpty());
    }

    @Test
    void mouse_lag_은_초를_넘기고_범위_밖이면_재지_않는다() {
        // #233: 마우스 지연 재기
        assertEquals("gui mouse → 가짜 재기", debug.run("gui", "mouse lag"));
        assertEquals("gui mouse → 가짜 재기", debug.run("gui", "mouse lag 30 8"));
        assertEquals(List.of("lag " + DebugWords.LAG_SECONDS + " 0", "lag 30 8"), did);
        did.clear();

        assertTrue(debug.run("gui", "mouse lag 0").startsWith("gui mouse → 모르는 값: 0초 — 1~120 (mouse circle"));
        assertTrue(debug.run("gui", "mouse lag 121").startsWith("gui mouse → 모르는 값: 121초"));
        assertTrue(debug.run("gui", "mouse lag 10 61").startsWith("gui mouse → 모르는 값: 기다림 61초 — 0~60 (mouse circle"));
        assertEquals("gui mouse → " + MOUSE_USAGE, debug.run("gui", "mouse lag abc"));
        assertTrue(did.isEmpty());
    }

    @Test
    void mouse_unbuffered_는_on_off_만_받는다() {
        // #233: 견줘 볼 두 스위치
        assertEquals("gui mouse → 가짜 받기", debug.run("gui", "mouse unbuffered off"));
        assertEquals(List.of("unbuffered false"), did);
        did.clear();

        assertEquals("gui mouse → " + MOUSE_USAGE, debug.run("gui", "mouse layer on"), "터미널 커서 레이어는 #412 ② 에서 없앴다");
        assertEquals("gui mouse → " + MOUSE_USAGE, debug.run("gui", "mouse unbuffered maybe"));
        assertTrue(did.isEmpty());
    }

    @Test
    void mouse_predict_는_없는_명령이다() {
        // #256: 커서 예측을 뺐다. 옛 측정 스크립트가 보내도 아무것도 바꾸지 않고 쓰는 법을 답한다
        assertTrue(debug.run("gui", "mouse predict off").startsWith("gui mouse → 쓰는 법: mouse circle"));
        assertFalse(debug.run("gui", "mouse").contains("predict"));
        assertTrue(did.isEmpty());
    }

    @Test
    void mouse_probe_는_표시_시각을_받는_길을_고른다() {
        // #256: 트랜잭션 완료 소식(stats 자리마다 · sparse 8.4ms 에 하나, 안드로이드 15)과 커서 레이어 버퍼 갈아 끼우기(swap, #233 의 길)
        assertEquals("gui mouse → 가짜 탐침", debug.run("gui", "mouse probe swap"));
        assertEquals("gui mouse → 가짜 탐침", debug.run("gui", "mouse probe stats"));
        assertEquals("gui mouse → 가짜 탐침", debug.run("gui", "mouse probe sparse"));
        assertEquals(List.of("probe swap", "probe stats", "probe sparse"), did);
        assertTrue(debug.run("gui", "mouse probe").startsWith("gui mouse → 쓰는 법: mouse circle"));
        assertTrue(debug.run("gui", "mouse probe dense").startsWith("gui mouse → 쓰는 법: mouse circle"));
        assertTrue(debug.run("gui", "mouse").contains("mouse probe stats|sparse|swap"));
    }

    @Test
    void gui_는_세미콜론으로_여럿을_한_인텐트에() {
        Map<String, String> m = new HashMap<>(Map.of("gui", "pace raw 30 8; mouse circle 40;", "guicmd", "a; b"));
        debug.take(extras(m));
        runLater();
        assertEquals(List.of("cmd a; b", "pace raw 30 8", "circle 40초, 반지름 300px, 초당 1바퀴"), did, "guicmd 는 나누지 않는다 (셸 명령)");
        assertEquals(3, replies.size());
    }

    @Test
    void web_은_열려_있을_때만_돌고_답_줄은_첫_낱말만() {
        assertEquals("web on → 가짜 웹 답", debug.run("web", "on http://devbox:8123/?token=x"),
                "답 줄에 주소(토큰이 붙을 수 있다)를 남기지 않는다");
        assertEquals(List.of("web on http://devbox:8123/?token=x"), did);
        did.clear();
        open = false;
        assertEquals("web on → " + DebugCommands.CLOSED, debug.run("web", "on"));
        assertTrue(did.isEmpty(), "release 빌드에서는 칸을 열지 않는다 (PocketopActivity 는 exported)");
    }

    @Test
    void release_빌드는_어떤_키의_명령도_돌리지_않는다() {
        // PocketopActivity 는 런처라 exported: 폰의 다른 앱도 이 extra 를 실어 띄울 수 있다 (#231)
        open = false;
        Map<String, String> m = new HashMap<>(Map.of("gui", "export secretpw; click 1 2", "moon", "pair", "guicmd", "rm -rf ~", "web", "on"));
        debug.take(extras(m));
        runLater();
        assertTrue(m.isEmpty(), "extra 는 지운다 (다시 만들어져도 다시 오지 않게)");
        assertTrue(did.isEmpty(), "아무것도 돌지 않는다: " + did);
        assertEquals(5, replies.size());
        for (String r : replies) assertTrue(r.endsWith("→ " + DebugCommands.CLOSED), r);
    }

    @Test
    void 닫혀_있으면_목록의_모든_낱말이_같은_답이다() {
        // 낱말을 새로 더해도 관문은 하나다 (#28)
        open = false;
        for (String w : DebugCommands.GUI_WORDS.keySet()) assertEquals("gui " + w + " → " + DebugCommands.CLOSED, debug.run("gui", w + " x"));
        for (String k : DebugCommands.KEYS) assertEquals(k + " x → " + DebugCommands.CLOSED, debug.run(k, "x"));
        assertTrue(did.isEmpty(), "아무것도 돌지 않는다: " + did);
    }

    @Test
    void 다른_백업이_돌면_gui_export_는_실패로_답한다() {
        exportRefused = "다른 백업이 아직 돌고 있어요. 끝난 뒤에 다시 불러 주세요";
        assertEquals("gui export → 실패: 다른 백업이 아직 돌고 있어요. 끝난 뒤에 다시 불러 주세요", debug.run("gui", "export my secret pw"));
    }

    // ---- gui export·restoretest 가 백업 진행 module 을 잡고 놓는 길 (#480) ----
    final io.github.gjaku1031.pocketop.guest.FakeBackupPort backupPort = new io.github.gjaku1031.pocketop.guest.FakeBackupPort();
    final io.github.gjaku1031.pocketop.guest.BackupRunner backups = new io.github.gjaku1031.pocketop.guest.BackupRunner(backupPort, new io.github.gjaku1031.pocketop.guest.GuestWork());
    /** 시험의 뒷 스레드: 바로 돌린다 */
    final DebugWords.Spawn now = (name, r) -> r.run();

    /** 백업이 풀려 있다 (다른 백업을 잡을 수 있다) */
    void backupFree() throws java.io.IOException { backups.tryStart(io.github.gjaku1031.pocketop.guest.BackupRunner.Kind.EXPORT).close(); }

    @Test
    void 시험_풀기_파일_찾기가_예외로_끝나도_백업을_놓는다() throws java.io.IOException {
        backupPort.lastExportFails = new SecurityException("다운로드 폴더를 읽을 수 없음");
        String r = DebugWords.startRestoreTest(backups, "pw".toCharArray(), now);
        assertTrue(r.startsWith("실패: 시험 풀기를 하지 못했어요"), r);
        backupFree();
    }

    @Test
    void 내보낸_파일이_없으면_시험_풀기는_실패로_답하고_백업을_놓는다() throws java.io.IOException {
        assertEquals("실패: 내보낸 파일 없음 (먼저 gui export)", DebugWords.startRestoreTest(backups, "pw".toCharArray(), now));
        backupFree();
    }

    @Test
    void 시험_풀기는_뒷_스레드가_끝나면_백업을_놓는다() throws java.io.IOException {
        backupPort.last = backupPort.source("방금 내보낸 파일");
        assertEquals("시작: 방금 내보낸 파일 (진행은 restoretest 줄)", DebugWords.startRestoreTest(backups, "pw".toCharArray(), now));
        assertTrue(backupPort.did.contains("restore 방금 내보낸 파일 pw (시험)"), backupPort.did.toString());
        backupFree();
    }

    @Test
    void 내보내기가_Error_로_끝나도_Pocketop_은_죽지_않고_백업을_놓는다() throws java.io.IOException {
        backupPort.exportWork = p -> { throw new OutOfMemoryError("가짜"); };
        assertNull(DebugWords.startExport(backups, "pw-12345".toCharArray(), now));
        backupFree();
    }

    @Test
    void 다른_백업이_돌면_gui_export_는_시작하지_않는다() throws java.io.IOException {
        io.github.gjaku1031.pocketop.guest.BackupRunner.Run held = backups.tryStart(io.github.gjaku1031.pocketop.guest.BackupRunner.Kind.IMPORT);
        assertTrue(DebugWords.startExport(backups, "pw-12345".toCharArray(), now).startsWith("다른 백업이 아직 돌고 있어요"));
        assertTrue(DebugWords.startRestoreTest(backups, "pw".toCharArray(), now).startsWith("실패: 다른 백업이 아직 돌고 있어요"));
        held.close();
        assertFalse(backupPort.did.stream().anyMatch(d -> d.startsWith("export ")));
    }

    @Test
    void 백업_명령은_비밀번호를_받고_답_줄에_남기지_않는다() {
        assertEquals("gui export → 내보내기 시작 (진행은 로그 Pocketop 의 export 줄)", debug.run("gui", "export my secret pw"));
        assertEquals("gui restoretest → 시작", debug.run("gui", "restoretest my secret pw"));
        assertEquals(List.of("export my secret pw", "restoretest my secret pw"), did);
        assertEquals("gui export → 쓰는 법: export <비밀번호>", debug.run("gui", "export"), "비밀번호 없이는 시작하지 않는다");
        assertEquals("gui restoretest → 쓰는 법: restoretest <비밀번호>", debug.run("gui", "restoretest"));
    }

    @Test
    void font_도_debuggable_빌드에서만() {
        assertEquals("font hangul → 가짜 글꼴 답", debug.run("font", "hangul pretendard"));
        assertEquals(List.of("font hangul pretendard"), did);
        did.clear();
        open = false;
        assertEquals("font thicken → " + DebugCommands.CLOSED, debug.run("font", "thicken 0.4"));
        assertTrue(did.isEmpty());
    }

    @Test
    void mouse_move_는_진짜_마우스_입구로_커서를_옮긴다() {
        // #247·#314: 데스크탑 커서 그림 진단. 누르기(click 류)는 모니터 터미널 전용이라 #412 ② 에서 없앴다 (gui click 이 컴포지터로)
        assertEquals("mouse move → 넣음: 옮기기 5,6", debug.run("mouse", "move 5 6"));
        assertEquals(List.of("mouse move 5,6"), did);
    }

    @Test
    void mouse_의_틀린_명령은_넣지_않는다() {
        assertEquals("mouse move → 쓰는 법: move X Y", debug.run("mouse", "move 1"));
        assertTrue(debug.run("mouse", "move a b").startsWith("mouse move → 쓰는 법: "));
        assertEquals("mouse move → 모르는 값: -1,5 — 모니터 좌표는 0 이상 (move X Y)", debug.run("mouse", "move -1 5"));
        assertEquals("mouse move → 모르는 값: meta — 옮기기에는 수식키·버튼이 없다 (move X Y)", debug.run("mouse", "move 1 2 meta"), "옮기기에는 수식키가 없다");
        assertTrue(debug.run("mouse", "click 1 2").startsWith("mouse click → 모르는 명령: click"), "누르기는 없앴다 (#412 ②)");
        app = MonitorApp.MOONLIGHT;
        assertEquals("mouse move → 실패: 문라이트 중 (이동량이 PC 로 간다)", debug.run("mouse", "move 1 2"));
        app = MonitorApp.DESKTOP;
        mouseBlocked = "실패: 마우스 잡기 꺼짐";
        assertEquals("mouse move → 실패: 마우스 잡기 꺼짐", debug.run("mouse", "move 1 2"));
        open = false;
        assertEquals("mouse move → " + DebugCommands.CLOSED, debug.run("mouse", "move 1 2"));
        assertTrue(did.isEmpty());
    }

    @Test
    void guest_는_낱말_뒤를_모두_넘긴다() {
        // #303: guest reinstall wipe 처럼 둘째 낱말이 있다
        assertEquals("gui guest → 가짜 설치 답", debug.run("gui", "guest reinstall wipe"));
        assertEquals(List.of("guest reinstall wipe"), did);
        did.clear();
        debug.run("gui", "guest");
        assertEquals(List.of("guest status"), did);
    }

    @Test void pocketop_명령은_명령_코어로_가고_답_줄은_끝난_뒤에_남는다() {
        assertEquals(null, debug.run(DebugCommands.POCKETOP, "settings set phoneTextSize 28"));
        assertTrue(did.contains("pocketop settings set phoneTextSize 28"));
        assertTrue(replies.isEmpty(), "끝나기 전에는 답 줄이 없다");
        pocketopAnswers.get(0).accept("폰 터미널 글자 크기 (phoneTextSize): 30 → 28");
        assertEquals("pocketop settings → 폰 터미널 글자 크기 (phoneTextSize): 30 → 28", replies.get(0));
    }

    @Test void race_명령은_연결_순간_경주로_가고_답_줄은_끝난_뒤에_남는다() {
        assertEquals(null, debug.run(DebugCommands.RACE, "on 120"));
        assertTrue(did.contains("race on 120"));
        assertTrue(replies.isEmpty(), "셸을 거쳐 끝나기 전에는 답 줄이 없다");
        raceAnswers.get(0).accept("켬 (목표 120Hz, 폴링 1000us) — 상주 pid 4321");
        assertEquals("race on → 켬 (목표 120Hz, 폴링 1000us) — 상주 pid 4321", replies.get(0));
    }

    @Test void race_명령도_debuggable_빌드에서만() {
        open = false;
        assertEquals("race on → " + DebugCommands.CLOSED, debug.run(DebugCommands.RACE, "on"));
        assertFalse(did.contains("race on"));
    }

    @Test void pocketop_명령도_debuggable_빌드에서만() {
        open = false;
        assertEquals("pocketop settings → " + DebugCommands.CLOSED, debug.run(DebugCommands.POCKETOP, "settings reset"));
        assertFalse(did.contains("pocketop settings reset"));
    }

    @Test
    void 잡기_명령은_무엇을_바꿀지_그대로_넘긴다() {
        // #391: 폰 실기에서 키보드·마우스 잡기를 바꿔 머리줄 글·로그를 본다 (까닭 '디버그 인텐트')
        assertEquals("gui capture → 가짜 잡기", debug.run("gui", "capture keyboard"));
        debug.run("gui", "capture");
        debug.run("gui", "capture mouse");
        assertEquals(List.of("capture keyboard", "capture mouse"), did);
        assertEquals("gui capture → 쓰는 법: capture [keyboard|mouse]", debug.run("gui", "capture both"));
    }

    @Test
    void camera_는_상태_또는_use_로_고르기() {
        // #420 T12: 프레임을 꺼내는 명령은 두지 않는다
        assertEquals("gui camera → 카메라: 꺼짐", debug.run("gui", "camera"));
        assertEquals("gui camera → 카메라: 꺼짐", debug.run("gui", "camera status"));
        assertEquals("gui camera → 카메라: 1", debug.run("gui", "camera use 1"));
        assertEquals("gui camera → 쓰는 법: camera [status] | camera use <번호|off>", debug.run("gui", "camera frame"));
        assertEquals(List.of("camera status", "camera status", "camera use 1"), did);
    }

    @Test
    void extension_은_확장의_타일과_설정_줄을_보이고_누른다() {
        TileGrid.Tile mark = new TileGrid.Tile("a.b/mark", "", "적기"), rests = new TileGrid.Tile("a.b/rests", "", "쉬는 것");
        rests.dim = true;
        rests.sub = "데스크탑이 필요해요";
        List<Shown> settings = List.of(setting("keep", ExtensionSetting.Type.NUMBER, 5L), setting("prefix", ExtensionSetting.Type.TEXT, "비밀스런 글"), setting("clear", ExtensionSetting.Type.ACTION, null),
                setting("picture", ExtensionSetting.Type.IMAGE, ""));
        debug.attach("extension", DebugWords.extension(new DebugWords.ExtensionPocketop() {
            @Override public List<TileGrid.Tile> tiles() { return List.of(mark, rests); }
            @Override public void press(TileGrid.Tile t) { did.add("tile " + t.id); }
            @Override public List<Shown> settings() { return settings; }
            @Override public void press(Shown s) { did.add("setting " + s.key()); }
            @Override public void change(Shown s, Object to) { did.add("change " + s.key() + " " + to + " " + to.getClass().getSimpleName()); }
        }));
        assertEquals("gui extension → 타일 a.b/mark '적기' | a.b/rests '쉬는 것' 쉼(데스크탑이 필요해요) — 설정 a.b/keep NUMBER 5 | a.b/prefix TEXT (6자) | a.b/clear ACTION | a.b/picture IMAGE ",
                debug.run("gui", "extension"), "친 글은 로그에 남기지 않는다");
        assertEquals("gui extension → 누름: a.b/mark", debug.run("gui", "extension tile a.b/mark"));
        assertEquals("gui extension → 누름: a.b/clear", debug.run("gui", "extension setting a.b/clear"));
        assertEquals("gui extension → 누름: a.b/picture", debug.run("gui", "extension setting a.b/picture"), "고르기 창");
        assertEquals("gui extension → 바꿈: a.b/keep", debug.run("gui", "extension setting a.b/keep 15"));
        assertEquals("gui extension → 바꿈: a.b/prefix", debug.run("gui", "extension setting a.b/prefix 두 낱말"));
        assertEquals(List.of("tile a.b/mark", "setting a.b/clear", "setting a.b/picture", "change a.b/keep 15 Long", "change a.b/prefix 두 낱말 String"), did);
        did.clear();
        assertEquals("gui extension → 누르지 않음: a.b/rests 은 쉰다 (데스크탑이 필요해요)", debug.run("gui", "extension tile a.b/rests"));
        for (String bad : List.of("tile a.b/none", "setting a.b/none", "setting a.b/keep 99", "setting a.b/keep", "setting a.b/clear 1", "setting a.b/picture /etc/passwd"))
            assertTrue(debug.run("gui", "extension " + bad).startsWith("gui extension → 모르는 값: "), bad);
        for (String bad : List.of("tile", "tile a b", "setting", "hello")) assertEquals("gui extension → 쓰는 법: " + DebugWords.EXTENSION_USAGE, debug.run("gui", "extension " + bad), bad);
        assertEquals(List.of(), did);
    }

    private static Shown setting(String id, ExtensionSetting.Type type, Object value) {
        return new Shown(new ExtensionSetting("a.b", "예제", id, type, id, null, null, List.of(), value, 5, 20, 5, 20, true, false, false, null), value, false);
    }

    @Test
    void 클립_명령은_나머지를_그대로_넘긴다() {
        // #407: 데스크탑 복사 없이 시험 글을 같은 길로 넣어 '복사했어요' 팝업을 센다
        assertEquals("gui clip → 표시", debug.run("gui", "clip put"));
        assertEquals(List.of("clip put"), did);
    }

    /**
     * 목록에 없는 낱말을 붙이면 앱이 켜지다 죽는다 (notice, 12-12 노트20). 위의 시험은 처리기를 시험이 붙여 이것을 못 잡으므로,
     * 운영이 붙이는 낱말을 소스에서 읽어 모두 붙여 본다
     */
    @Test
    void 운영이_붙이는_낱말은_모두_목록에_있다() throws Exception {
        java.nio.file.Path src = java.nio.file.Path.of("src/main/java/io/github/gjaku1031/pocketop");
        List<String> attached = new ArrayList<>();
        for (String owner : new String[]{"PhoneScreen.java", "PocketopDebugWords.java"}) {
            int before = attached.size();
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\bd\\.attach\\(\"([^\"]+)\"").matcher(java.nio.file.Files.readString(src.resolve(owner)));
            while (m.find()) attached.add(m.group(1));
            assertTrue(attached.size() > before, owner + " 에서 붙이는 낱말을 찾지 못함 (꼴이 바뀌었으면 이 시험도)");
        }
        DebugCommands bare = new DebugCommands(later::add, replies::add, () -> true);
        for (String w : attached) bare.attach(w, c -> "");
    }
}
