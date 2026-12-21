package io.github.gjaku1031.pocketop.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.gui.GuiCommands;
import io.github.gjaku1031.pocketop.monitorapp.MonitorApp;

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
    /** 가짜 종료의 막은 까닭 (null = 끄는 중) */
    String quitBlocked;
    /** 가짜 무선 디버깅 타일이 뒤집은 뒤의 상태 */
    String wirelessAfter = DebugWords.WIRELESS_OFF;
    /** pocketop 명령의 답은 끝난 뒤에 온다: 시험이 불러 준다 */
    final List<java.util.function.Consumer<String>> pocketopAnswers = new ArrayList<>();
    final List<java.util.function.Consumer<String>> raceAnswers = new ArrayList<>();

    final GuiCommands gui = new GuiCommands() {
        @Override public boolean cmd(String c) { did.add("cmd " + c); return guiConnected; }
        @Override public String pace(String setting) { did.add("pace " + setting); return "보냄: " + setting; }
    };

    /** 가짜 startExport 의 거절 까닭 (null = 시작함) */
    boolean wirelessOn = true;

    final DebugCommands debug = new DebugCommands(later::add, replies::add, () -> open);

    {
        debug.attach(DebugCommands.GUICMD, DebugWords.guicmd(gui));
        debug.attach(DebugCommands.MOON, DebugWords.moon(() -> app, this::open, c -> { did.add("moon " + c); return "가짜 답"; }));
        debug.attach(DebugCommands.FONT, c -> { did.add("font " + c); return "가짜 글꼴 답"; });
        debug.pocketop((c, answer) -> { did.add("pocketop " + c); pocketopAnswers.add(answer); });
        debug.attachLater(DebugCommands.RACE, (c, answer) -> { did.add("race " + c); raceAnswers.add(answer); });

        debug.attach("pocketopquit", DebugWords.pocketopQuit(() -> { did.add("pocketopquit"); return quitBlocked; }));
        debug.attach("wireless", DebugWords.wireless(() -> wirelessOn, () -> { did.add("wireless"); return wirelessAfter; }, s -> did.add("back " + s)));
        debug.attach("pace", gui::pace);
        debug.attach("guest", DebugWords.guest(s -> { did.add("guest " + s); return "가짜 설치 답"; }));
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
        debug.attach("page", DebugWords.page(io.github.gjaku1031.pocketop.screen.phone.PhoneScreenTiles.Page.class, p -> { did.add("page " + p); return "가짜 페이지"; }));
        debug.attach("monitor", DebugWords.monitor(() -> { did.add("monitor"); return "앞: 데스크탑"; },
                t -> { did.add("notice " + t); return "가짜 창"; }, () -> { did.add("rates"); return "가짜 목록"; },
                () -> { did.add("help"); return "가짜 안내"; }));
        debug.attach("clip", c -> { did.add("clip " + c); return "표시"; });
        debug.attach("camera", DebugWords.camera(n -> { did.add("camera use" + n); return "카메라: 1"; }, () -> { did.add("camera status"); return "카메라: 꺼짐"; }));
    }

    private void open(MonitorApp a) { app = a; did.add("app " + a); }

    /** 가짜 인텐트 extra: 꺼내면 지운다 */
    static DebugCommands.Extras extras(Map<String, String> m) { return m::remove; }

    /**
     * 옛 키의 꼴로 낱말을 돌린 답 줄 ({@code <옛 키> <첫 낱말> → <답>}): 처리기의 답은 그대로이고 부르는 길만 명령 {@code debug} 로 바뀌었다.
     * gui 의 낱말은 첫 낱말이 낱말이고, 다른 옛 키는 키가 낱말이다
     */
    String run(String key, String command) { return run(debug, key, command); }

    static String run(DebugCommands d, String key, String command) {
        String c = command.trim();
        String word = c.isEmpty() ? "" : c.split("\\s+")[0];
        boolean gui = key.equals("gui");
        return key + " " + word + " → " + d.answer(gui ? word : key, gui ? c.substring(word.length()).trim() : c);
    }

    private void runLater() {
        while (!later.isEmpty()) later.remove(0).run();
    }

    @Test
    void 명령을_꺼내면_extra_를_지우고_실행은_미룬다() {
        Map<String, String> m = new HashMap<>(Map.of("pocketop", "desktop open", "other", "x"));
        assertTrue(debug.take(extras(m)));
        assertEquals(Map.of("other", "x"), m, "처리한 extra 만 지운다: 다시 만들어져도 두 번 돌지 않게");
        assertTrue(did.isEmpty(), "세션·모니터 화면이 준비된 뒤(메인 스레드 다음 차례)에 돈다");
        runLater();
        assertEquals(List.of("pocketop desktop open"), did);
        pocketopAnswers.get(0).accept("Opening the desktop");
        assertEquals(List.of("pocketop desktop → Opening the desktop"), replies);
        assertFalse(debug.take(extras(m)), "한 번 꺼낸 명령은 다시 없다");
    }

    @Test
    void 디버그_명령이_없는_실행은_꺼낼_것이_없다() {
        assertFalse(debug.take(extras(new HashMap<>())));
        assertTrue(later.isEmpty());
    }

    @Test
    void 주인이_없는_낱말은_모르는_명령이_아니라_주인_없음으로_답한다() {
        // #483 T27: 낱말은 늘 등록돼 있다. 폰 화면이 떨어져 있으면 그 낱말들은 '폰 화면 없음'
        DebugCommands bare = new DebugCommands(later::add, replies::add, () -> true);
        assertEquals("gui usage → 폰 화면 없음", run(bare, "gui", "usage"));
        assertEquals("gui headline → 폰 화면 없음", run(bare, "gui", "headline all"));
        assertEquals("gui page → 폰 화면 없음", run(bare, "gui", "page home"));
        assertEquals("gui toast → 폰 화면 없음", run(bare, "gui", "toast info 글"));
        assertEquals("gui monitor → 폰 화면 없음", run(bare, "gui", "monitor rates"));
        assertEquals("moon status → Pocketop 화면 없음", run(bare, "moon", "status"));
        assertEquals("race on → Pocketop 화면 없음", run(bare, "race", "on"), "늦게 답하는 낱말도 주인이 없으면 바로 답한다");
        assertEquals("pocketop settings → Pocketop 화면 없음", bare.run("settings"), "pocketop 키도 받을 곳이 없으면 바로 답한다");
        assertTrue(run(bare, "gui", "hello").startsWith("gui hello → 모르는 명령: hello (guicmd·"));
        assertEquals("pocketop settings → " + DebugCommands.CLOSED,
                new DebugCommands(later::add, replies::add, () -> false).run("settings"), "관문이 주인 없음보다 먼저");
    }

    @Test
    void 붙였던_주인이_떼면_주인_없음으로_다시_붙이면_그_처리기로() {
        debug.detach("usage");
        assertEquals("gui usage → 폰 화면 없음", run("gui", "usage"));
        debug.attach("usage", c -> "새 폰 화면");
        assertEquals("gui usage → 새 폰 화면", run("gui", "usage"));
    }

    @Test
    void 목록에_없는_낱말과_키는_붙일_수_없다() {
        // '모르는 명령' 줄은 tools/debug 가 읽는다: 새 낱말은 목록(순서)에 먼저 넣는다
        assertThrows(IllegalArgumentException.class, () -> debug.attach("nope", c -> ""));
        assertThrows(IllegalArgumentException.class, () -> debug.attach("app", c -> ""), "모니터 앱 열기는 desktop open·stream open 으로 옮겼다");
        assertThrows(IllegalArgumentException.class, () -> debug.attach(DebugCommands.RACE, c -> ""), "늦게 답하는 낱말은 attachLater");
        assertThrows(IllegalArgumentException.class, () -> debug.attachLater(DebugCommands.MOON, (c, a) -> { }));
    }

    @Test
    void pocketopquit_은_종료_타일의_시험용_길_데스크탑_끄기와_다르다() {
        // #496: 무선 디버깅만 빼고 종료 순서를 돈다 (VM 의 adb 가 끊기지 않게). gui quit 은 그대로 데스크탑 끄기
        assertEquals("gui pocketopquit → 끄는 중 (무선 디버깅은 그대로, 진행은 로그 PocketopQuit)", run("gui", "pocketopquit"));
        assertEquals(List.of("pocketopquit"), did);
        quitBlocked = "우분투 설치 중이에요";
        assertEquals("gui pocketopquit → 막음: 우분투 설치 중이에요", run("gui", "pocketopquit"));
    }

    @Test
    void wireless_는_무선_디버깅_타일을_누른_것_초를_주면_그만큼_뒤에_되돌림() {
        // #499: 끄면 VM 의 adb 도 끊긴다. 초를 주면 Pocketop 이 그 뒤에 되돌려 다시 붙을 수 있다 (상한 60초)
        assertEquals("gui wireless → 꺼짐", run("gui", "wireless"));
        assertEquals("gui wireless → 꺼짐 (20초 뒤 다시 켬)", run("gui", "wireless 20"));
        assertEquals("gui wireless → 꺼짐 (60초 뒤 다시 켬)", run("gui", "wireless 60"));
        assertEquals(List.of("wireless", "wireless", "back 20", "wireless", "back 60"), did);
        did.clear();
        // #528: 값이 1~60 정수가 아니면 끄지 않는다 (끄기만 하면 VM adb 가 끊긴 채 남는다)
        for (String bad : List.of("wireless x", "wireless 0", "wireless 99", "wireless -5", "wireless 1.5")) {
            assertEquals("gui wireless → 쓰는 법: wireless [다시 켤 초 1~60]", run("gui", bad), bad);
        }
        assertEquals(List.of(), did, "잘못된 값이면 토글 0번");
        did.clear();
        wirelessAfter = DebugWords.WIRELESS_ON;
        assertEquals("gui wireless → 켜짐", run("gui", "wireless 20"), "켠 것은 되돌리지 않는다");
        assertEquals(List.of("wireless"), did);
    }

    @Test
    void 답_줄은_키_첫_낱말_화살표_답() {
        assertEquals("moon status → 가짜 답", run("moon", "  status "));
        assertEquals("gui pace → 보냄: on 2000", run("gui", "pace  on 2000"));
        assertEquals("guicmd bash → 보냄 (결과는 files/gui/cmd.log)", run("guicmd", "bash /tmp/x.cmd"));
        guiConnected = false;
        assertEquals("guicmd bash → 연결되면 보냄 (결과는 files/gui/cmd.log)", run("guicmd", "bash /tmp/x.cmd"));
        assertTrue(replies.isEmpty(), "낱말의 답은 명령 debug 가 돌려준다: 이 등록표는 줄을 남기지 않는다");
    }

    @Test
    void 처리기가_던지면_실패_줄() {
        debug.attach("mic", c -> { throw new IllegalStateException("가짜"); });
        assertEquals("gui mic → 실패: java.lang.IllegalStateException: 가짜", run("gui", "mic"));
    }

    @Test
    void 박자_값은_GuiClient_에_그대로_넘긴다() {
        run("gui", "pace raw 30 8");
        assertEquals(List.of("pace raw 30 8"), did);
    }

    @Test
    void 모르는_명령은_아는_명령을_알려_준다() {
        String line = run("gui", "hello");
        assertTrue(line.startsWith("gui hello → 모르는 명령: hello"));
        assertTrue(line.contains("pace"));
        // tools/debug 와 docs/DEBUGGING.md 가 읽는 목록: 낱말과 순서를 글자 그대로 (#483 등록표 전후 같음)
        assertEquals("gui hello → 모르는 명령: hello (guicmd·moon·font·race·pocketopquit·wireless·pace·guest·guide"
                + "·mouse·usage·headline·toast·mic·page·monitor·clip·camera·notice·keyboard·files·shellinput·widget·crash)", line);
        for (String gone : List.of("app", "quit", "move", "click", "rclick", "key", "combo", "capture", "web"))
            assertTrue(run("gui", gone + " 1 2").startsWith("gui " + gone + " → 모르는 명령: "), gone + " 는 같은 명령(desktop·capture·input·open)으로 옮겼다");
    }

    @Test
    void monitor_notice_는_모니터_상태_창을_그_글로() {
        assertEquals("gui monitor → 가짜 창", run("gui", "monitor notice 모니터 깨어나는 중"));
        run("gui", "monitor notice");
        assertEquals(List.of("notice 모니터 깨어나는 중", "notice 외부 모니터 없음"), did, "빈 글이면 '외부 모니터 없음'");
        assertEquals("gui monitor → 앞: 데스크탑", run("gui", "monitor"), "인자 없으면 모니터 화면 한 줄 그대로");
    }

    @Test
    void monitor_rates_는_주사율_목록_창() {
        assertEquals("gui monitor → 가짜 목록", run("gui", "monitor rates"));
        assertEquals(List.of("rates"), did);
        assertEquals("gui monitor → 쓰는 법: monitor | monitor notice [글] | monitor rates | monitor help", run("gui", "monitor rates x"),
                "뒤에 글이 더 붙으면 쓰는 법");
        assertEquals("gui monitor → 쓰는 법: monitor | monitor notice [글] | monitor rates | monitor help", run("gui", "monitor what"));
    }

    @Test
    void monitor_help_는_케이블_안내_창() {
        assertEquals("gui monitor → 가짜 안내", run("gui", "monitor help"));
        assertEquals(List.of("help"), did);
    }

    @Test
    void usage_는_사용량_패널의_줄을_답한다() {
        assertEquals("gui usage → 가짜 사용량", run("gui", "usage"));
        run("gui", "usage off");
        assertEquals(List.of("usage ", "usage off"), did, "뒤의 글을 그대로 넘긴다 (빈 값 = 줄들)");
    }

    @Test
    void toast_는_종류와_글을_머리줄_잠깐_알림으로() {
        // #461 실기: 5초 뒤 사라지는지 스크린샷 두 장. 글은 띄어쓰기째 넘긴다
        assertEquals("gui toast → 가짜 알림", run("gui", "toast warn Chrome 실패 — 다시"));
        run("gui", "toast 안내 백업: 저장했어요");
        run("gui", "toast progress 백업: 3/10");
        run("gui", "toast end");
        assertEquals(List.of("toast WARN Chrome 실패 — 다시", "toast INFO 백업: 저장했어요", "progress 백업: 3/10", "progress null"), did,
                "진행 글은 끝낼 때까지: end 로 끝낸다");
        assertEquals("gui toast → 쓰는 법: toast info|warn|progress <글> | toast end", run("gui", "toast 모름 글"));
        assertEquals("gui toast → 쓰는 법: toast info|warn|progress <글> | toast end", run("gui", "toast warn"));
        assertEquals("gui toast → 쓰는 법: toast info|warn|progress <글> | toast end", run("gui", "toast"));
    }


    @Test
    void headline_은_첫_낱말_없으면_off() {
        assertEquals("gui headline → 가짜 머리줄", run("gui", "headline claude"));
        run("gui", "headline");
        assertEquals(List.of("headline claude", "headline off"), did);
    }

    @Test
    void page_는_폰_화면을_그_페이지로_없으면_home() {
        assertEquals("gui page → 폰 페이지 CAMERA: 가짜 페이지", run("gui", "page camera"));
        run("gui", "page");
        assertEquals("gui page → 모르는 페이지: nope", run("gui", "page nope"));
        assertEquals(List.of("page CAMERA", "page HOME"), did);
    }

    @Test
    void 페어링과_연결은_모니터_앱부터_문라이트로() {
        run("moon", "connect");
        assertEquals(List.of("app MOONLIGHT", "moon connect"), did);
        did.clear();
        run("moon", "connect");
        assertEquals(List.of("moon connect"), did, "이미 문라이트면 다시 열지 않는다");
        did.clear();
        app = MonitorApp.DESKTOP;
        run("moon", "status");
        assertEquals(List.of("moon status"), did, "상태 보기는 모니터 앱을 바꾸지 않는다");
    }

    @Test
    void 처음_만들어질_때만_명령을_받는다() {
        Map<String, String> m = new HashMap<>(Map.of("pocketop", "desktop open"));
        debug.created(extras(m), false, false);
        assertEquals(Map.of("pocketop", "desktop open"), m, "복원(b != null)에서는 건드리지 않는다");
        assertTrue(later.isEmpty());
        debug.created(extras(m), true, true);
        assertTrue(later.isEmpty(), "최근 앱 목록에서 다시 연 것은 처음 인텐트가 다시 온 것");
        debug.created(extras(m), false, true);
        runLater();
        assertEquals(List.of("pocketop desktop open"), did);
        assertTrue(m.isEmpty());
    }

    @Test
    void 디버그가_아닌_새_인텐트는_디버그_명령이_아니라고_답한다() {
        // 그때 PocketopActivity 가 폰 화면을 시작 페이지로 (#102)
        assertFalse(debug.newIntent(extras(new HashMap<>()), false));
        Map<String, String> m = new HashMap<>(Map.of("pocketop", "status"));
        assertFalse(debug.newIntent(extras(m), true), "최근 앱 목록에서 다시 연 것은 명령으로 보지 않는다");
        assertTrue(later.isEmpty());
        assertTrue(debug.newIntent(extras(m), false));
        runLater();
        assertEquals(List.of("pocketop status"), did);
    }

    @Test
    void mouse_circle_은_기본값으로_시작하고_stop_으로_멈춘다() {
        assertEquals("gui mouse → 원 그리기 시작: 30초, 반지름 300px, 초당 1바퀴 (진짜 마우스가 움직이면 멈춤)", run("gui", "mouse circle"));
        assertEquals("gui mouse → 원 그리기 시작: 10초, 반지름 200px, 초당 0.5바퀴 (진짜 마우스가 움직이면 멈춤)", run("gui", "mouse circle 10 200 0.5"));
        assertEquals("gui mouse → 멈춤", run("gui", "mouse stop"));
        assertEquals("gui mouse → 돌고 있지 않음", run("gui", "mouse stop"));
        captureOn = false;
        assertEquals("gui mouse → 원 그리기 시작: 30초, 반지름 300px, 초당 1바퀴 (진짜 마우스가 움직이면 멈춤. 마우스 잡기 꺼짐: 커서는 숨은 채)",
                run("gui", "mouse circle"));
    }

    /** gui mouse 의 쓰는 법 (tools/debug 가 읽는 글 그대로) */
    static final String MOUSE_USAGE = "쓰는 법: mouse circle [초] [반지름px] [초당 바퀴] | mouse stop | mouse lag [초] [기다림초]"
            + " | mouse unbuffered on|off | mouse probe stats|sparse|swap";

    @Test
    void mouse_circle_의_틀린_값은_시작하지_않는다() {
        assertEquals("gui mouse → " + MOUSE_USAGE, run("gui", "mouse circle abc"));
        assertTrue(run("gui", "mouse circle 0").startsWith("gui mouse → 모르는 값: 초는"));
        assertTrue(run("gui", "mouse circle 0").endsWith(" (mouse circle [초] [반지름px] [초당 바퀴] | mouse stop | mouse lag [초] [기다림초]"
                + " | mouse unbuffered on|off | mouse probe stats|sparse|swap)"));
        assertEquals("gui mouse → " + MOUSE_USAGE, run("gui", "mouse"));
        assertTrue(did.isEmpty());
    }

    @Test
    void mouse_lag_은_초를_넘기고_범위_밖이면_재지_않는다() {
        // #233: 마우스 지연 재기
        assertEquals("gui mouse → 가짜 재기", run("gui", "mouse lag"));
        assertEquals("gui mouse → 가짜 재기", run("gui", "mouse lag 30 8"));
        assertEquals(List.of("lag " + DebugWords.LAG_SECONDS + " 0", "lag 30 8"), did);
        did.clear();

        assertTrue(run("gui", "mouse lag 0").startsWith("gui mouse → 모르는 값: 0초 — 1~120 (mouse circle"));
        assertTrue(run("gui", "mouse lag 121").startsWith("gui mouse → 모르는 값: 121초"));
        assertTrue(run("gui", "mouse lag 10 61").startsWith("gui mouse → 모르는 값: 기다림 61초 — 0~60 (mouse circle"));
        assertEquals("gui mouse → " + MOUSE_USAGE, run("gui", "mouse lag abc"));
        assertTrue(did.isEmpty());
    }

    @Test
    void mouse_unbuffered_는_on_off_만_받는다() {
        // #233: 견줘 볼 두 스위치
        assertEquals("gui mouse → 가짜 받기", run("gui", "mouse unbuffered off"));
        assertEquals(List.of("unbuffered false"), did);
        did.clear();

        assertEquals("gui mouse → " + MOUSE_USAGE, run("gui", "mouse layer on"), "터미널 커서 레이어는 #412 ② 에서 없앴다");
        assertEquals("gui mouse → " + MOUSE_USAGE, run("gui", "mouse unbuffered maybe"));
        assertTrue(did.isEmpty());
    }

    @Test
    void mouse_predict_는_없는_명령이다() {
        // #256: 커서 예측을 뺐다. 옛 측정 스크립트가 보내도 아무것도 바꾸지 않고 쓰는 법을 답한다
        assertTrue(run("gui", "mouse predict off").startsWith("gui mouse → 쓰는 법: mouse circle"));
        assertFalse(run("gui", "mouse").contains("predict"));
        assertTrue(did.isEmpty());
    }

    @Test
    void mouse_probe_는_표시_시각을_받는_길을_고른다() {
        // #256: 트랜잭션 완료 소식(stats 자리마다 · sparse 8.4ms 에 하나, 안드로이드 15)과 커서 레이어 버퍼 갈아 끼우기(swap, #233 의 길)
        assertEquals("gui mouse → 가짜 탐침", run("gui", "mouse probe swap"));
        assertEquals("gui mouse → 가짜 탐침", run("gui", "mouse probe stats"));
        assertEquals("gui mouse → 가짜 탐침", run("gui", "mouse probe sparse"));
        assertEquals(List.of("probe swap", "probe stats", "probe sparse"), did);
        assertTrue(run("gui", "mouse probe").startsWith("gui mouse → 쓰는 법: mouse circle"));
        assertTrue(run("gui", "mouse probe dense").startsWith("gui mouse → 쓰는 법: mouse circle"));
        assertTrue(run("gui", "mouse").contains("mouse probe stats|sparse|swap"));
    }

    @Test
    void release_빌드는_어떤_키의_명령도_돌리지_않는다() {
        // PocketopActivity 는 런처라 exported: 폰의 다른 앱도 이 extra 를 실어 띄울 수 있다 (#231)
        open = false;
        Map<String, String> m = new HashMap<>(Map.of("pocketop", "settings reset-all"));
        debug.take(extras(m));
        runLater();
        assertTrue(m.isEmpty(), "extra 는 지운다 (다시 만들어져도 다시 오지 않게)");
        assertTrue(did.isEmpty(), "아무것도 돌지 않는다: " + did);
        assertEquals(List.of("pocketop settings → " + DebugCommands.CLOSED), replies);
    }

    @Test
    void 우분투_일과_백업은_gui_에서_명령_코어로_옮겼다() {
        // 폰 허용을 건너뛰던 길 (ADR-0070): 다시 설치·지우기·백업 내보내기는 pocketop 키(명령 코어)로만
        assertEquals("gui guest → 실패: pocketop \"ubuntu …\" 로 옮김 (pocketop \"help ubuntu\"). 여기는 base·free 만", run("gui", "guest reinstall wipe"));
        assertEquals("gui guest → 실패: pocketop \"ubuntu …\" 로 옮김 (pocketop \"help ubuntu\"). 여기는 base·free 만", run("gui", "guest"));
        assertEquals("gui guest → 가짜 설치 답", run("gui", "guest free 100"));
        assertEquals(List.of("guest free 100"), did);
        assertTrue(run("gui", "export my secret pw").startsWith("gui export → 모르는 명령: export"));
        assertTrue(run("gui", "restoretest my secret pw").startsWith("gui restoretest → 모르는 명령: restoretest"));
    }

    @Test
    void 꺼진_무선_디버깅을_gui_wireless_로_켜지_못한다() {
        wirelessOn = false;
        assertEquals("gui wireless → 실패: 무선 디버깅이 꺼져 있거나 켜졌는지 모름 (켜기는 폰 화면에서만)", run("gui", "wireless 10"));
        assertTrue(did.isEmpty(), did.toString());
    }

    @Test
    void font_는_낱말_뒤를_그대로_넘긴다() {
        assertEquals("font hangul → 가짜 글꼴 답", run("font", "hangul pretendard"));
        assertEquals(List.of("font hangul pretendard"), did);
    }

    @Test
    void 옛_키는_돌리지_않고_옮긴_곳을_답한다() {
        // 결정 110: adb 입구는 pocketop 하나. 옛 키 일곱은 명령 코어 밖에서 개발자 옵션만 보고 돌았다 (등급·관문 없음)
        Map<String, String> m = new HashMap<>(Map.of("gui", "app ubuntu", "guicmd", "rm -rf ~", "moon", "pair", "web", "open https://example.com",
                "font", "thicken 1", "mouse", "move 1 2", "race", "on"));
        assertTrue(debug.take(extras(m)));
        runLater();
        assertTrue(m.isEmpty(), "extra 는 지운다");
        assertTrue(did.isEmpty(), "아무것도 돌지 않는다: " + did);
        assertEquals(7, replies.size());
        for (String r : replies) assertTrue(r.contains("→ 실패: 0.6.0 에서 없앤 키 (돌리지 않음). 옮긴 곳: pocketop \""), r);
        assertTrue(replies.contains("web open → 실패: 0.6.0 에서 없앤 키 (돌리지 않음). 옮긴 곳: pocketop \"open <주소>\""), replies.toString());
        assertTrue(replies.contains("mouse move → 실패: 0.6.0 에서 없앤 키 (돌리지 않음). 옮긴 곳: pocketop \"input move <x> <y>\""), replies.toString());
    }

    @Test
    void 명령_debug_의_낱말은_메인_스레드에서_돌고_답을_돌려준다() {
        List<String> got = new ArrayList<>();
        debug.ask("pace", "raw 30 8", got::add);
        assertTrue(did.isEmpty(), "메인 스레드 다음 차례에 돈다");
        runLater();
        assertEquals(List.of("pace raw 30 8"), did);
        assertEquals(List.of("보냄: raw 30 8"), got);
        debug.ask(DebugCommands.RACE, "on 120", got::add);
        runLater();
        assertEquals("race on 120", did.get(1));
        raceAnswers.get(0).accept("켬");
        assertEquals("켬", got.get(1), "늦게 답하는 낱말은 끝난 뒤에 답한다");
        assertTrue(replies.isEmpty(), "답 줄은 명령 코어의 adb 입구가 남긴다");
    }

    @Test
    void 등급_없이_도는_길이_없다() throws Exception {
        // 결정 110·ADR-0070: 진단 낱말은 명령 debug(개발자 옵션, adb 에서만)로만 닿는다. 인텐트가 직접 낱말을 돌리는 길이 다시 생기지 않게
        assertEquals(java.util.Set.of("gui", "guicmd", "moon", "web", "font", "mouse", "race"), DebugCommands.RETIRED.keySet());
        Command c = new TestCatalog().commands.find("debug");
        assertTrue(c != null && c.grade() == Grade.DEVELOPER && c.isAdbOnly() && !c.isFromServer());
        // 등록표에서 낱말을 돌리는 길은 ask(명령 debug 의 몸통)와 answer(그 안)뿐이다: 운영 코드에서 answer·ask 를 부르는 곳을 센다
        java.nio.file.Path src = java.nio.file.Path.of("src/main/java/io/github/gjaku1031/pocketop");
        List<String> callers = new ArrayList<>();
        try (java.util.stream.Stream<java.nio.file.Path> files = java.nio.file.Files.walk(src)) {
            for (java.nio.file.Path f : (Iterable<java.nio.file.Path>) files.filter(x -> x.toString().endsWith(".java"))::iterator) {
                String t = java.nio.file.Files.readString(f);
                if (t.contains("debug.ask(") || t.contains(".debugAsk(") || t.contains("debug.answer(")) callers.add(src.relativize(f).toString());
            }
        }
        assertEquals(java.util.Set.of("PocketopActivity.java", "screen/ScreenFeatures.java"), new java.util.HashSet<>(callers),
                "낱말을 돌리는 길은 명령 debug 의 포트(ScreenFeatures.ask → PocketopActivity.debugAsk) 하나");
    }

    @Test
    void guest_는_낱말_뒤를_모두_넘긴다() {
        assertEquals("gui guest → 가짜 설치 답", run("gui", "guest free 100"));
        assertEquals(List.of("guest free 100"), did);
    }

    @Test void pocketop_명령은_명령_코어로_가고_답_줄은_끝난_뒤에_남는다() {
        assertEquals(null, debug.run("settings set phoneTextSize 28"));
        assertTrue(did.contains("pocketop settings set phoneTextSize 28"));
        assertTrue(replies.isEmpty(), "끝나기 전에는 답 줄이 없다");
        pocketopAnswers.get(0).accept("폰 터미널 글자 크기 (phoneTextSize): 30 → 28");
        assertEquals("pocketop settings → 폰 터미널 글자 크기 (phoneTextSize): 30 → 28", replies.get(0));
    }

    @Test void pocketop_명령도_개발자_옵션이_꺼져_있으면_돌지_않는다() {
        open = false;
        assertEquals("pocketop settings → " + DebugCommands.CLOSED, debug.run("settings reset"));
        assertFalse(did.contains("pocketop settings reset"));
    }

    @Test
    void camera_는_상태_또는_use_로_고르기() {
        // #420 T12: 프레임을 꺼내는 명령은 두지 않는다
        assertEquals("gui camera → 카메라: 꺼짐", run("gui", "camera"));
        assertEquals("gui camera → 카메라: 꺼짐", run("gui", "camera status"));
        assertEquals("gui camera → 카메라: 1", run("gui", "camera use 1"));
        assertEquals("gui camera → 쓰는 법: camera [status] | camera use <번호|off>", run("gui", "camera frame"));
        assertEquals(List.of("camera status", "camera status", "camera use 1"), did);
    }

    @Test
    void 클립_명령은_나머지를_그대로_넘긴다() {
        // #407: 데스크탑 복사 없이 시험 글을 같은 길로 넣어 '복사했어요' 팝업을 센다
        assertEquals("gui clip → 표시", run("gui", "clip put"));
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
        for (String owner : new String[]{"screen/phone/PhoneScreen.java", "PocketopDebugWords.java"}) {
            int before = attached.size();
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\bd\\.attach\\(\"([^\"]+)\"").matcher(java.nio.file.Files.readString(src.resolve(owner)));
            while (m.find()) attached.add(m.group(1));
            assertTrue(attached.size() > before, owner + " 에서 붙이는 낱말을 찾지 못함 (꼴이 바뀌었으면 이 시험도)");
        }
        DebugCommands bare = new DebugCommands(later::add, replies::add, () -> true);
        for (String w : attached) bare.attach(w, c -> "");
    }

    @Test
    void 디버그_명령은_DUMP_권한을_단_입구로_온_인텐트만_읽는다() throws java.io.IOException {
        assertTrue(DebugCommands.door("io.github.gjaku1031.pocketop.PocketopDebug"));
        assertFalse(DebugCommands.door("io.github.gjaku1031.pocketop.PocketopActivity"), "런처 화면은 폰의 다른 앱도 부른다");
        assertFalse(DebugCommands.door(null));
        String m = java.nio.file.Files.readString(java.nio.file.Path.of("src/main/AndroidManifest.xml"));
        int at = m.indexOf("android:name=\".PocketopDebug\"");
        assertTrue(at > 0, "매니페스트에 디버그 입구가 있다");
        String alias = m.substring(m.lastIndexOf("<activity-alias", at), m.indexOf("/>", at));
        assertTrue(alias.contains("android:permission=\"android.permission.DUMP\""), alias);
        assertTrue(alias.contains("android:targetActivity=\".PocketopActivity\""), alias);
        assertTrue(DebugCommands.DOOR.endsWith(".PocketopDebug"));
    }
}
