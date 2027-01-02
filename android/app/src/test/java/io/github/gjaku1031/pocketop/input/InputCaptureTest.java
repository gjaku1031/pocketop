package io.github.gjaku1031.pocketop.input;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import android.view.KeyEvent;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

/** 입력 잡기 module (#352): 사건 열마다 잡기·키 잡기·앱 입력 놓기가 어떻게 되는지 가짜 port 로 본다 (F-19·#85·#101) */
class InputCaptureTest {
    /** 일어난 일을 순서대로 (화면·앱·키 잡기 모두) */
    private final List<String> log = new ArrayList<>();
    /** 모니터 앱: 문라이트인지, 문라이트 PC 커서 모드인지 */
    private boolean moonlight, pcCursor;
    /** 시계 (uptime ms) */
    private long now = 10_000;

    private final InputCapture.Host host = new InputCapture.Host() {
        @Override public void capturePointer() { log.add("pointer"); }
        @Override public void refocus(boolean pointer) { log.add("refocus" + (pointer ? " pointer" : "")); }
        @Override public void releasePointer() { log.add("pointer off"); }
        @Override public void stopCircle(String why) { log.add("circle stop"); }
        @Override public void flushText() { log.add("flush"); }
        @Override public void updateCursor() { mouse.updateCursor(); }
        @Override public void liftMouse() { log.add("lift mouse"); mouse.retarget(); }
    };
    private final InputCapture.Apps apps = new InputCapture.Apps() {
        @Override public void releaseInput() { log.add("release"); }
        @Override public void fillRoute(KeyRoute.Input in) { in.moonlightApp = moonlight; in.guiApp = !moonlight; in.canSwitch = () -> moonlight; }
        @Override public void switchNext() { log.add("disconnect"); moonlight = false; pcCursor = false; }
        @Override public boolean pcCursor() { return pcCursor; }
        @Override public String appId() { return moonlight ? "moonlight" : "desktop"; }
    };
    private final KeyGrab keys = new KeyGrab() {
        @Override public String name() { return "가짜"; }
        @Override public void set(boolean on) { log.add("keys " + (on ? "on" : "off")); }
    };
    private final InputCapture capture = new InputCapture(host, apps, new KeyGrab.Logged(keys), () -> now);

    {
        capture.addObserver(() -> log.add("changed"));   // 잡기가 바뀜을 듣는 쪽 (Activity 의 Pocketop 커서, 폰 화면 상태 모으기)
    }
    /** Pocketop 커서: 보임 규칙은 입력 잡기 module 에 묻는다 (PocketopActivity 와 같이) */
    private final MouseController mouse = new MouseController(new MouseController.Host() {
        @Override public int viewWidth() { return 1920; }
        @Override public int viewHeight() { return 1080; }
        @Override public void cursorMoved() { }
        @Override public boolean pocketopCursor() { return capture.pocketopCursor(); }
        @Override public io.github.gjaku1031.pocketop.gui.GuiClient gui() { return guest == null ? null : desktop; }
    });
    /** 데스크탑이 받은 버튼. null 이면 데스크탑이 없다 */
    private List<String> guest;
    private final io.github.gjaku1031.pocketop.gui.GuiClient desktop = new io.github.gjaku1031.pocketop.gui.GuiClient(null) {
        @Override public boolean button(int btn, boolean down) { return guest.add(down ? "↓" : "↑"); }
    };

    /** 커서가 그 자리로 갔다 (모니터 px) */
    private void point(float x, float y) {
        mouse.x = x;
        mouse.y = y;
        mouse.updateCursor();
    }

    /** 키 누름 하나 (반복 0) */
    private static KeyRoute.Input down(int code) {
        KeyRoute.Input in = new KeyRoute.Input();
        in.key = code;
        in.action = KeyEvent.ACTION_DOWN;
        return in;
    }

    private static KeyRoute.Input ctrlAltShift(KeyRoute.Input in) { in.ctrl = in.alt = in.shift = true; return in; }

    @Test void 쉬었다_오면_다시_잡는다() {
        capture.focus(true);
        log.clear();
        capture.paused();   // am start·알림으로 같은 Activity 가 잠깐 쉼
        assertEquals(List.of("keys off", "lift mouse", "release"), log, "쉬는 동안 다른 앱에 ⌘ 조합을 뺏지 않고, 모니터 앱에 눌러 둔 키를 뗀다");
        log.clear();
        capture.resumed();  // 창 포커스는 그대로라 onWindowFocusChanged 는 오지 않는다 (F-19)
        assertEquals(List.of("keys on", "refocus pointer"), log, "돌아오면 키 잡기와 풀린 포인터 캡처를 다시");
    }

    @Test void 키보드_잡기를_끄면_돌아와도_키_잡기를_켜지_않는다() {
        capture.toggleKeyboard(InputCapture.Cause.TILE);
        assertTrue(log.contains("keys off"));
        log.clear();
        capture.paused();
        capture.resumed();
        capture.focus(true);
        assertFalse(log.contains("keys on"));
        capture.toggleKeyboard(InputCapture.Cause.TILE);
        assertEquals("keys on", log.get(log.size() - 2));
    }

    @Test void 폰_터미널을_닫으면_마우스만_되돌린다() {
        capture.phoneTerminal(true);
        assertEquals(List.of("lift mouse", "pointer off", "release"), log, "열면 포인터를 풀고 모니터 앱에 눌러 둔 것을 뗀다");
        log.clear();
        capture.paused();
        capture.resumed();
        assertFalse(log.contains("refocus pointer"), "열려 있는 동안은 포인터를 잡지 않는다 (포커스는 폰 터미널 것)");
        log.clear();
        capture.phoneTerminal(false);
        assertEquals(List.of("pointer", "release"), log, "닫으면 포인터 캡처만 되돌린다: 키 잡기·키보드 잡기는 그대로");
        assertTrue(capture.mouse() && capture.keyboard());
    }

    /** 캡처가 남거나 다시 잡히면 마우스 이동이 셸에 화살표 키로 들어간다 */
    @Test void 폰_터미널이_열려_있는_동안은_무슨_일이_있어도_포인터를_잡지_않는다() {
        capture.phoneTerminal(true);
        log.clear();
        capture.touched();        // 폰 터미널 타일을 누른 뒤
        capture.focus(false);     // 비밀값 창이나 글 창이 위에 떴다 닫힘
        capture.focus(true);
        capture.monitorShown();   // 모니터를 꽂음
        capture.toggleMouse(InputCapture.Cause.SHORTCUT);
        capture.toggleMouse(InputCapture.Cause.SHORTCUT);
        assertFalse(log.contains("pointer") || log.contains("refocus pointer") || log.contains("refocus"), log.toString());
        assertTrue(log.contains("keys on"), "키 잡기는 전처럼 되돌린다");
        log.clear();
        capture.phoneTerminal(false);
        assertEquals(List.of("pointer", "release"), log, "닫으면 마우스가 모니터로 돌아간다");
        log.clear();
        capture.touched();
        assertEquals(List.of("refocus pointer"), log);
    }

    @Test void 마우스를_놓은_채_폰_터미널을_닫으면_포인터를_잡지_않는다() {
        capture.toggleMouse(InputCapture.Cause.TILE);
        capture.phoneTerminal(true);
        log.clear();
        capture.phoneTerminal(false);
        assertEquals(List.of("release"), log);
    }

    /** DeX 를 처음 쓰는 폰의 안내 (F-205): 잡은 채로는 안드로이드의 커서가 없어 단추를 누를 수 없다 */
    @Test void 모니터가_다른_창에_가려지면_마우스를_돌려주고_없어지면_다시_잡는다() {
        capture.monitorCovered(now);
        assertEquals(List.of("lift mouse", "pointer off", "changed"), log);
        assertFalse(capture.pocketopCursor(), "안드로이드의 커서와 둘이 보이지 않게");
        assertEquals(KeyRoute.Kind.GUI, capture.route(down(KeyEvent.KEYCODE_A)).kind, "키보드는 그대로");
        log.clear();
        capture.focus(true);
        capture.monitorShown();
        capture.phoneTerminal(true);
        capture.phoneTerminal(false);
        capture.touched();
        capture.resumed();
        assertFalse(log.contains("pointer") || log.contains("refocus pointer"), log.toString());
        log.clear();
        capture.monitorUncovered();
        assertEquals(List.of("pointer", "changed"), log);
        assertTrue(capture.mouse() && capture.pocketopCursor());
    }

    @Test void 가려져_있어도_사용자가_마우스를_한_번_누르면_잡는다() {
        capture.monitorCovered(now);
        assertFalse(capture.mouse(), "타일과 명령은 놓았다고 말한다");
        log.clear();
        capture.toggleMouse(InputCapture.Cause.TILE);
        assertTrue(log.contains("pointer"), log.toString());
        assertTrue(capture.mouse() && capture.pocketopCursor());
    }

    @Test void 바가_보인_뒤에_사용자가_잡은_마우스는_가려졌다고_해도_놓지_않는다() {
        capture.toggleMouse(InputCapture.Cause.TILE);
        long bars = now;
        now += 1_000;
        capture.toggleMouse(InputCapture.Cause.TILE);
        log.clear();
        now += 500;
        assertFalse(capture.monitorCovered(bars));
        assertEquals(List.of(), log);
        assertTrue(capture.mouse());
        now += 60_000;
        assertTrue(capture.monitorCovered(now), "다음에 가려지면 다시 돌려준다");
    }

    @Test void 마우스를_놓은_채면_가려졌다_없어져도_잡지_않고_알릴_것도_없다() {
        capture.toggleMouse(InputCapture.Cause.TILE);
        log.clear();
        assertFalse(capture.monitorCovered(now), "돌려준 것이 없다");
        capture.monitorUncovered();
        assertFalse(log.contains("pointer"), log.toString());
    }

    @Test void 가려진_동안_끄면_없어져도_잡지_않는다() {
        capture.monitorCovered(now);
        capture.setMouse(false, InputCapture.Cause.COMMAND);
        log.clear();
        capture.monitorUncovered();
        assertFalse(log.contains("pointer") || capture.mouse(), log.toString());
    }

    /** 글자판과 마우스가 한 장치면 상주는 키보드로 쥔다: 키보드도 놓아야 안드로이드의 커서가 움직인다 */
    @Test void 가려지면_셸_길의_키보드도_놓고_다른_앱이_앞이면_쥔_채로_둔다() {
        List<String> told = new ArrayList<>();
        capture.shell(new InputCapture.Shell() {
            @Override public void want(int kinds) { told.add("want " + kinds); }
            @Override public void lift(int kinds) { told.add("lift " + kinds); }
        });
        int both = InputCapture.Shell.KEYBOARD | InputCapture.Shell.MOUSE;
        capture.resumed();
        capture.monitor(true);
        capture.monitorCovered(now);
        assertEquals(List.of("want " + both, "lift " + InputCapture.Shell.KEYBOARD, "lift " + InputCapture.Shell.MOUSE, "want " + InputCapture.Shell.WATCH_KEYBOARD), told);
        told.clear();
        capture.paused();    // 치던 글이 앞에 온 앱으로 가지 않게
        capture.resumed();
        capture.monitorUncovered();
        assertEquals(List.of("want " + InputCapture.Shell.KEYBOARD, "want " + InputCapture.Shell.WATCH_KEYBOARD, "want " + both), told);
    }

    @Test void 폰_터미널이_열려_있으면_키는_폰_터미널로() {
        capture.phoneTerminal(true);
        assertEquals(KeyRoute.Kind.PHONE_TERMINAL, capture.route(down(KeyEvent.KEYCODE_A)).kind);
        capture.phoneTerminal(false);
        assertEquals(KeyRoute.Kind.GUI, capture.route(down(KeyEvent.KEYCODE_A)).kind);
    }

    @Test void 문라이트_Q_뒤_다시_잡는다() {
        moonlight = true;
        assertEquals(KeyRoute.Kind.STREAM_GRAB, capture.route(ctrlAltShift(down(KeyEvent.KEYCODE_K))).kind);
        assertFalse(capture.mouse() || capture.keyboard(), "K 로 키보드·마우스를 놓았다");
        log.clear();

        KeyRoute.Input q = ctrlAltShift(down(KeyEvent.KEYCODE_Q));
        assertEquals(KeyRoute.Kind.SWITCH_APP, capture.route(q).kind);
        assertEquals("disconnect", log.get(0), "먼저 끊고 데스크탑으로");
        assertTrue(capture.mouse() && capture.keyboard(), "데스크탑에서는 둘 다 잡은 채 시작한다");
        assertTrue(log.contains("keys on") && log.contains("pointer"));

        // 누르고 있는 Q 의 반복·뗌은 돌아간 데스크탑에 글자로 가지 않는다 (#85)
        KeyRoute.Input repeat = down(KeyEvent.KEYCODE_Q);
        repeat.repeat = 1;
        assertEquals(KeyRoute.Kind.CONSUME, capture.route(repeat).kind);
        KeyRoute.Input up = down(KeyEvent.KEYCODE_Q);
        up.action = KeyEvent.ACTION_UP;
        assertEquals(KeyRoute.Kind.CONSUME, capture.route(up).kind);
        assertEquals(KeyRoute.Kind.GUI, capture.route(down(KeyEvent.KEYCODE_Q)).kind, "뗀 뒤 다시 누른 Q 는 데스크탑으로");
    }

    @Test void 잡기를_끄면_스트림_입력을_놓는다() {
        moonlight = true;
        capture.toggleMouse(InputCapture.Cause.SHORTCUT);
        assertEquals(List.of("lift mouse", "circle stop", "pointer off", "release", "changed"), log);
        log.clear();
        capture.toggleKeyboard(InputCapture.Cause.SHORTCUT);
        assertEquals(List.of("flush", "release", "keys off", "changed"), log);
        log.clear();
        capture.toggleKeyboard(InputCapture.Cause.SHORTCUT);
        capture.toggleMouse(InputCapture.Cause.SHORTCUT);
        assertFalse(log.contains("release") || log.contains("lift mouse"), "다시 잡을 때는 뗄 것이 없다");
    }

    @Test void 데스크탑의_잡기_토글_단축키() {
        assertEquals(KeyRoute.Kind.TOGGLE_MOUSE, capture.route(ctrlAltShift(down(KeyEvent.KEYCODE_M))).kind);
        assertFalse(capture.mouse());
        assertEquals(KeyRoute.Kind.TOGGLE_KEYBOARD, capture.route(ctrlAltShift(down(KeyEvent.KEYCODE_K))).kind);
        assertFalse(capture.keyboard());
        assertEquals(KeyRoute.Kind.SYSTEM, capture.route(down(KeyEvent.KEYCODE_A)).kind, "키보드를 놓으면 안드로이드로");
        assertEquals(KeyRoute.Kind.TOGGLE_KEYBOARD, capture.route(ctrlAltShift(down(KeyEvent.KEYCODE_K))).kind, "놓은 채로도 단축키는 듣는다");
        assertTrue(capture.keyboard());
    }

    @Test void 포커스를_잃으면_앱_입력을_놓고_원_그리기를_멈춘다() {
        capture.focus(false);
        assertEquals(List.of("lift mouse", "release", "circle stop"), log);
        log.clear();
        capture.focus(true);
        assertEquals(List.of("pointer", "keys on"), log);
    }

    @Test void 문라이트_PC_커서_모드에서_커서를_옮겨도_Pocketop_커서가_안_보인다() {
        moonlight = true;
        pcCursor = true;
        point(100, 200);
        assertFalse(mouse.visible(), "보이는 커서는 영상 속 PC 커서 하나 (#400)");
        assertEquals(100, mouse.x, 0);

        moonlight = false;
        pcCursor = false;
        point(300, 400);
        assertTrue(mouse.visible(), "데스크탑에서는 보인다");
    }

    @Test void 마우스_잡기를_끄면_Pocketop_커서가_숨고_다시_잡으면_보인다() {
        point(10, 10);
        assertTrue(mouse.visible());
        capture.toggleMouse(InputCapture.Cause.TILE);
        assertFalse(mouse.visible());
        point(20, 20);
        assertFalse(mouse.visible(), "마우스를 놓았으면 옮겨도 커서를 켜지 않는다");
        capture.toggleMouse(InputCapture.Cause.TILE);
        assertTrue(mouse.visible());
    }

    @Test void 모니터_화면을_띄우면_마우스를_잡고_있을_때만_포인터를_잡는다() {
        capture.monitorShown();
        assertEquals(List.of("pointer"), log);
        capture.toggleMouse(InputCapture.Cause.TILE);
        log.clear();
        capture.monitorShown();
        capture.touched();
        assertEquals(List.of("refocus"), log, "만진 뒤 포커스만 되돌린다");
    }

    // ================= 키 잡기 감싸개 =================
    /** 가짜 adapter: fail 이면 던진다 */
    private final class FakeGrab implements KeyGrab {
        final String name;
        boolean fail;
        FakeGrab(String name) { this.name = name; }
        @Override public String name() { return name; }
        @Override public void set(boolean on) {
            if (fail) throw new UnsupportedOperationException("안 됨");
            log.add(name + " " + (on ? "on" : "off"));
        }
    }

    @Test void 감싼_adapter_로_켜고_끈다() {
        FakeGrab samsung = new FakeGrab("삼성");
        KeyGrab.Logged grab = new KeyGrab.Logged(samsung);
        grab.set(true);
        grab.set(false);
        grab.set(true);
        assertEquals(List.of("삼성 on", "삼성 off", "삼성 on"), log);
        assertEquals("삼성", grab.name());
    }

    @Test void adapter_가_안_되는_폰에서도_던지지_않고_다음에_다시_해_본다() {
        FakeGrab samsung = new FakeGrab("삼성");
        samsung.fail = true;
        KeyGrab.Logged grab = new KeyGrab.Logged(samsung);
        grab.set(true);
        grab.set(false);
        assertTrue(log.isEmpty());
        samsung.fail = false;
        grab.set(true);
        assertEquals(List.of("삼성 on"), log);
    }

    // ================= 모니터 모달 (#19) =================
    private static KeyRoute.Input up(int code) {
        KeyRoute.Input in = down(code);
        in.action = KeyEvent.ACTION_UP;
        return in;
    }

    private static KeyRoute.Input repeat(int code) {
        KeyRoute.Input in = down(code);
        in.repeat = 1;
        return in;
    }

    @Test void 모니터_모달이_뜨면_앱에_눌러_둔_것을_떼고_키는_모달로_간다() {
        capture.monitorModal(true);
        assertEquals(List.of("lift mouse", "release", "changed"), log, "마우스 버튼은 갈 곳이 바뀌기 전에, 키는 게스트가 되풀이하지 않게");
        assertEquals(KeyRoute.Kind.MONITOR_MODAL, capture.route(down(KeyEvent.KEYCODE_A)).kind);
        assertEquals(KeyRoute.Kind.MONITOR_MODAL, capture.route(up(KeyEvent.KEYCODE_A)).kind);
        log.clear();
        capture.monitorModal(true);
        assertEquals(List.of(), log, "이미 떠 있으면 아무 일 없다");
        capture.monitorModal(false);
        assertEquals(List.of("lift mouse", "changed"), log, "닫힐 때는 모달에서 누른 버튼만 없던 일로");
        assertEquals(KeyRoute.Kind.GUI, capture.route(down(KeyEvent.KEYCODE_A)).kind);
    }

    @Test void 모달에_답한_키를_누르고_있으면_닫힌_뒤에도_뗄_때까지_먹는다() {
        capture.monitorModal(true);
        assertEquals(KeyRoute.Kind.MONITOR_MODAL, capture.route(down(KeyEvent.KEYCODE_ENTER)).kind);
        capture.monitorModal(false);   // 그 Enter 로 답해 닫혔다
        assertEquals(KeyRoute.Kind.CONSUME, capture.route(repeat(KeyEvent.KEYCODE_ENTER)).kind, "반복이 데스크탑에 Enter 로 가지 않는다");
        assertEquals(KeyRoute.Kind.GUI, capture.route(down(KeyEvent.KEYCODE_A)).kind, "다른 키는 전처럼");
        assertEquals(KeyRoute.Kind.CONSUME, capture.route(up(KeyEvent.KEYCODE_ENTER)).kind);
        assertEquals(KeyRoute.Kind.GUI, capture.route(down(KeyEvent.KEYCODE_ENTER)).kind, "뗀 뒤 다시 누른 Enter 는 데스크탑으로");
    }

    @Test void 모달에서_누르고_뗀_키는_닫힌_뒤에_남지_않는다() {
        capture.monitorModal(true);
        capture.route(down(KeyEvent.KEYCODE_J));
        capture.route(up(KeyEvent.KEYCODE_J));
        capture.monitorModal(false);
        assertEquals(KeyRoute.Kind.GUI, capture.route(repeat(KeyEvent.KEYCODE_J)).kind);
    }

    @Test void 뗌을_놓친_키는_새로_누르면_잊는다() {
        capture.monitorModal(true);
        capture.route(down(KeyEvent.KEYCODE_ENTER));
        capture.monitorModal(false);   // 뗌이 오지 않았다 (키보드가 그새 떨어졌다)
        assertEquals(KeyRoute.Kind.GUI, capture.route(down(KeyEvent.KEYCODE_ENTER)).kind);
        assertEquals(KeyRoute.Kind.GUI, capture.route(up(KeyEvent.KEYCODE_ENTER)).kind);
    }

    @Test void 모달이_떠_있어도_잡기_단축키는_듣고_키보드를_놓으면_키는_폰으로() {
        capture.monitorModal(true);
        assertEquals(KeyRoute.Kind.TOGGLE_KEYBOARD, capture.route(ctrlAltShift(down(KeyEvent.KEYCODE_K))).kind);
        assertFalse(capture.keyboard());
        assertEquals(KeyRoute.Kind.SYSTEM, capture.route(down(KeyEvent.KEYCODE_ENTER)).kind, "키보드를 놓았으면 모달도 받지 않는다");
    }

    @Test void 문라이트에서도_모달이_떠_있으면_Pocketop_커서가_보이고_키는_PC_로_가지_않는다() {
        moonlight = true;
        pcCursor = true;
        mouse.updateCursor();
        assertFalse(mouse.visible());
        capture.monitorModal(true);
        assertTrue(mouse.visible(), "모달의 버튼을 가리킬 커서");
        assertEquals(KeyRoute.Kind.MONITOR_MODAL, capture.route(down(KeyEvent.KEYCODE_W)).kind);
        capture.monitorModal(false);
        assertFalse(mouse.visible(), "닫히면 다시 PC 커서 하나");
    }

    // ================= 입력을 셸에서 읽는 길 (ADR-0037) =================
    private static final int KEYBOARD = io.github.gjaku1031.pocketop.shellinput.InputWire.KEYBOARD, MOUSE = io.github.gjaku1031.pocketop.shellinput.InputWire.MOUSE;
    private static final int WATCH = io.github.gjaku1031.pocketop.shellinput.InputWire.WATCH_KEYBOARD;

    /** 상주가 알리는 것들: 키보드를 쥠(앱의 말로) · 사용자가 단축키로 놓음 · 사용자가 단축키로 다시 쥠 · 쉬거나 끊김 */
    private void relayHolds() { capture.shellState(true, true, true, io.github.gjaku1031.pocketop.input.InputCapture.Chord.NONE); }
    private void userReleased() { capture.shellState(true, false, true, io.github.gjaku1031.pocketop.input.InputCapture.Chord.RELEASED); }
    private void userGrabbed() { capture.shellState(true, true, true, io.github.gjaku1031.pocketop.input.InputCapture.Chord.GRABBED); }
    private void relayBlind() { capture.shellState(false, false, false, io.github.gjaku1031.pocketop.input.InputCapture.Chord.NONE); }

    /** 셸 길을 잇고 모니터 화면을 띄운다: 상주에 한 말이 다른 일과 같은 줄에 차례대로 남는다 */
    private void shellOn() {
        capture.shell(new InputCapture.Shell() {
            @Override public void want(int kinds) { log.add("want " + kinds); }
            @Override public void lift(int kinds) { log.add("lift " + kinds); }
        });
        capture.monitor(true);
    }

    @Test void 셸_길은_모니터_화면이_떠_있을_때만_잡고_있는_종류를_쥔다() {
        shellOn();
        assertEquals(List.of("want " + (KEYBOARD | MOUSE)), log);
        log.clear();
        capture.monitor(true);
        assertEquals(List.of(), log, "같은 말은 다시 하지 않는다");
        capture.monitor(false);
        assertEquals(List.of("want 0"), log, "모니터 화면이 없으면 놓는다: 폰만 쓸 때 키보드는 앞의 앱 것");
    }

    @Test void 셸_길이_없으면_지금과_같다() {
        capture.monitor(true);
        capture.toggleKeyboard(InputCapture.Cause.TILE);
        assertEquals(List.of("flush", "release", "keys off", "changed"), log);
    }

    @Test void 잡기를_끄기_전에_셸_길로_눌러_둔_것을_뗀다() {
        shellOn();
        log.clear();
        capture.toggleKeyboard(InputCapture.Cause.TILE);
        assertEquals(List.of("lift " + KEYBOARD, "flush", "release", "keys off", "want " + (WATCH | MOUSE), "changed"), log,
                "뗌이 아직 켜진 잡기를 지나 모니터 앱에 닿은 뒤에 끈다");
        log.clear();
        capture.toggleMouse(InputCapture.Cause.TILE);
        assertEquals("lift " + MOUSE, log.get(0));
        assertTrue(log.contains("want " + WATCH), "둘 다 놓아도 단축키는 지켜본다: 다른 앱이 앞일 때 다시 쥘 길");
        log.clear();
        capture.toggleKeyboard(InputCapture.Cause.TILE);
        assertFalse(log.contains("lift " + KEYBOARD), "켤 때는 뗄 것이 없다");
        assertTrue(log.contains("want " + KEYBOARD));
    }

    @Test void 가려진_동안_상주가_알린_K_는_안드로이드_길처럼_뒤집는다() {
        shellOn();
        capture.resumed();
        relayHolds();
        capture.monitorCovered(now);
        log.clear();
        userGrabbed();   // 상주는 놓인 줄 알던 키보드를 쥐었지만, 사용자는 잡고 있던 것을 놓으려 했다
        assertFalse(capture.keyboard());
        assertEquals("want " + WATCH, log.get(log.size() - 1), "상주가 쥔 것도 놓게 한다: 한 장치면 커서가 멎는다");
        userGrabbed();
        assertTrue(capture.keyboard(), "다시 누르면 잡는다");
        assertEquals("want " + WATCH, log.get(log.size() - 1), "잡아도 가려진 동안은 안드로이드로 받는다");
        capture.monitorUncovered();
        assertEquals("want " + (KEYBOARD | MOUSE), log.stream().filter(l -> l.startsWith("want")).reduce((x, y) -> y).get());
    }

    @Test void 가려진_동안_문라이트의_K_는_둘_다_잡는다() {
        moonlight = true;
        shellOn();
        capture.resumed();
        relayHolds();
        capture.monitorCovered(now);
        userGrabbed();
        assertTrue(capture.keyboard() && capture.mouse(), "마우스가 놓여 있으므로 안드로이드 길의 K 도 둘 다 잡는다");
    }

    @Test void 마우스_잡기를_꺼_두었어도_가려지면_셸_길의_키보드를_놓는다() {
        shellOn();
        capture.resumed();
        capture.setMouse(false, InputCapture.Cause.TILE);
        log.clear();
        assertFalse(capture.monitorCovered(now), "돌려준 마우스는 없다");
        assertEquals(List.of("lift " + KEYBOARD, "want " + WATCH, "changed"), log);
        log.clear();
        capture.monitorUncovered();
        assertEquals(List.of("want " + KEYBOARD, "changed"), log);
    }

    @Test void 폰_터미널을_열면_먼저_떼고_놓으라_하고_닫으면_다시_쥔다() {
        shellOn();
        log.clear();
        capture.phoneTerminal(true);
        assertEquals(List.of("lift " + (KEYBOARD | MOUSE), "lift mouse", "pointer off", "release", "want 0"), log);
        log.clear();
        capture.phoneTerminal(false);
        assertEquals(List.of("pointer", "release", "want " + (KEYBOARD | MOUSE)), log);
    }

    @Test void 상주가_단축키로_놓았다고_알리면_데스크탑은_키보드만_놓고_계속_지켜보게_한다() {
        shellOn();
        relayHolds();
        log.clear();
        userReleased();
        assertFalse(capture.keyboard());
        assertTrue(capture.mouse(), "데스크탑의 K 는 키보드만 놓는다");
        assertEquals("want " + (WATCH | MOUSE), log.get(log.size() - 1), "상주가 끊겼다 붙어도 키보드는 놓은 채고 단축키는 지켜본다");
        assertEquals(1, log.stream().filter(l -> l.startsWith("want")).count(), "맞추는 동안에는 말하지 않고 끝난 뒤 한 번");
        userReleased();
        assertFalse(capture.keyboard(), "같은 말이 두 번 와도 그대로다");

        log.clear();
        userGrabbed();   // 사용자가 K 를 다시 눌러 상주가 다시 쥐었다
        assertTrue(capture.keyboard());
        assertTrue(log.contains("keys on"));
    }

    @Test void 상주가_단축키로_놓았다고_알리면_문라이트는_키보드와_마우스를_함께_놓는다() {
        moonlight = true;
        shellOn();
        relayHolds();
        log.clear();
        userReleased();
        assertFalse(capture.keyboard() || capture.mouse());
        assertEquals("want " + WATCH, log.get(log.size() - 1), "마우스는 놓고 키보드는 지켜보게");
        userGrabbed();
        assertTrue(capture.keyboard() && capture.mouse(), "K 를 다시 누르면 둘 다 잡는다");
    }

    @Test void 상주가_키보드를_보고_있으면_K_는_먹기만_한다() {
        shellOn();
        relayHolds();
        assertEquals(KeyRoute.Kind.TOGGLE_KEYBOARD, capture.route(ctrlAltShift(down(KeyEvent.KEYCODE_K))).kind);
        assertTrue(capture.keyboard(), "상주가 같은 K 를 보고 알린다: 여기서도 뒤집으면 제자리다");
        assertEquals(KeyRoute.Kind.TOGGLE_MOUSE, capture.route(ctrlAltShift(down(KeyEvent.KEYCODE_M))).kind);
        assertFalse(capture.mouse(), "M 은 상주가 다루지 않는다: 지금처럼 여기서 뒤집는다");

        relayBlind();   // 상주가 키보드를 하나도 열지 못했다
        capture.route(ctrlAltShift(down(KeyEvent.KEYCODE_K)));
        assertFalse(capture.keyboard(), "상주가 보지 못하는 K 는 지금처럼 여기서 뒤집는다");
    }

    @Test void 문라이트의_K_도_상주가_보고_있으면_먹기만_한다() {
        moonlight = true;
        shellOn();
        relayHolds();
        assertEquals(KeyRoute.Kind.STREAM_GRAB, capture.route(ctrlAltShift(down(KeyEvent.KEYCODE_K))).kind);
        assertTrue(capture.keyboard() && capture.mouse());
        KeyRoute.Input screenKey = ctrlAltShift(down(KeyEvent.KEYCODE_K));
        screenKey.virtualKeyboard = true;   // 화면 키보드의 키는 상주가 보지 못한다
        capture.route(screenKey);
        assertFalse(capture.keyboard() || capture.mouse());
    }

    @Test void 단축키로_놓은_키보드를_타일로_다시_켜면_쥐라고_한다() {
        shellOn();
        relayHolds();
        userReleased();
        log.clear();
        capture.toggleKeyboard(InputCapture.Cause.TILE);
        assertTrue(log.contains("want " + (KEYBOARD | MOUSE)));
        log.clear();
        relayHolds();   // 그 말로 상주가 다시 쥐었다
        assertTrue(capture.keyboard());
        assertFalse(log.contains("keys on") || log.contains("keys off"), "내 말로 쥔 것을 사용자의 K 로 읽지 않는다");
        capture.toggleKeyboard(InputCapture.Cause.TILE);
        assertEquals("want " + (WATCH | MOUSE), log.get(log.size() - 2));
    }

    @Test void 문라이트를_K_로_놓은_채_Q_로_나오면_다시_쥐라고_한다() {
        moonlight = true;
        shellOn();
        relayHolds();
        userReleased();
        log.clear();
        assertEquals(KeyRoute.Kind.SWITCH_APP, capture.route(ctrlAltShift(down(KeyEvent.KEYCODE_Q))).kind);
        assertTrue(capture.keyboard() && capture.mouse());
        assertEquals("want " + (KEYBOARD | MOUSE), log.stream().filter(l -> l.startsWith("want")).reduce((a, b) -> b).get());
    }

    @Test void 상주가_키보드를_쥐고_있으면_쉬어_가도_포커스를_잃어도_눌러_둔_키를_떼지_않는다() {
        shellOn();
        relayHolds();
        log.clear();
        capture.paused();
        capture.focus(false);
        assertEquals(List.of("keys off", "circle stop"), log, "다른 앱을 열어도 모니터에 치던 키가 이어진다");

        relayBlind();   // 연결이 끊겼다: 키는 다시 안드로이드가 주는 길로
        assertTrue(capture.keyboard() && capture.mouse(), "끊겨도 잡기는 그대로다");
        log.clear();
        capture.paused();
        assertEquals(List.of("keys off", "lift mouse", "release"), log);
    }

    @Test void 상주가_쥔_종류만_두고_안드로이드가_주던_것은_뗀다() {
        shellOn();
        capture.shellState(true, true, false, InputCapture.Chord.NONE);   // 키보드만 쥐었다 (마우스는 안드로이드가 준다)
        log.clear();
        capture.focus(false);
        assertEquals(List.of("lift mouse", "circle stop"), log, "마우스 버튼의 뗌은 오지 않는다");
        capture.shellState(true, false, true, InputCapture.Chord.NONE);   // 마우스만 쥐었다
        log.clear();
        capture.focus(false);
        assertEquals(List.of("release", "circle stop"), log, "끌던 창은 그대로 이어진다");
    }

    /** 진짜 마우스 module 을 물려, 누른 버튼이 데스크탑에서 떼어지는지 끝까지 본다 */
    @Test void 버튼을_누른_채_마우스를_놓거나_포커스를_잃거나_폰_터미널을_열면_데스크탑에서_뗀다() {
        List<Runnable> ways = List.of(() -> capture.toggleMouse(InputCapture.Cause.TILE), () -> capture.focus(false), capture::paused,
                () -> capture.phoneTerminal(true));
        for (Runnable way : ways) {
            guest = new ArrayList<>();
            mouse.captured(false, 0, 0, android.view.MotionEvent.BUTTON_PRIMARY, 0, 0);
            way.run();
            assertEquals(List.of("↓", "↑"), guest);
            guest = null;
            if (!capture.mouse()) capture.toggleMouse(InputCapture.Cause.TILE);
            capture.phoneTerminal(false);
            mouse.captured(false, 0, 0, 0, 0, 0);   // 손을 뗐다
        }
    }

    @Test void 단축키_없이_바뀐_상태에는_잡기가_그대로다() {
        moonlight = true;
        shellOn();
        relayHolds();
        capture.toggleKeyboard(InputCapture.Cause.TILE);
        log.clear();
        capture.shellState(true, false, true, io.github.gjaku1031.pocketop.input.InputCapture.Chord.NONE);   // 그 말로 상주가 지켜보게 됐다
        assertTrue(capture.mouse(), "타일로 키보드만 놓은 것을 문라이트의 K(둘 다 놓기)로 읽지 않는다");
        assertEquals(List.of(), log);
    }
}
