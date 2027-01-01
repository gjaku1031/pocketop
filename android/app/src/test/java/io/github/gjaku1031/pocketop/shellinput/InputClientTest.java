package io.github.gjaku1031.pocketop.shellinput;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import android.view.KeyEvent;
import android.view.MotionEvent;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/**
 * 입력 문의 앱 쪽 (ADR-0037): 상주에 무엇을 말하고, 받은 것을 어디로 넘기고, 놓은 뒤·끊긴 뒤에 키가 새거나 남지 않는지.
 * 상주와 받는 쪽은 가짜다. 상주가 보낸 것은 진짜 형식({@link InputWire.Out})으로 만들어 넣는다
 */
class InputClientTest {
    private static final int KEY = InputWire.EV_KEY, REL = InputWire.EV_REL, SYN = InputWire.EV_SYN;
    private static final int A = 30, CTRL = 29;
    private static final int KEYS = InputWire.KEYBOARD, MICE = InputWire.MOUSE, BOTH = KEYS | MICE;
    private static final String TAG = "0123456789abcdef0123456789abcdef01234567";

    /** 일어난 일을 순서대로: 상주에 한 말({@code > G3}), 낸 키와 마우스, 듣는 쪽에 알림({@code changed}) */
    private final List<String> log = new ArrayList<>();
    private final InputTally tally = new InputTally();
    private long now = 1_000_000_000L;
    private final ShellKeyboard keyboard = new ShellKeyboard(
            s -> log.add("key " + s.code() + (s.down() ? " down" : " up") + (s.ctrl() ? " ctrl" : "") + " dev" + s.device()),
            new ShellKeyboard.Timer() {
                @Override public void set(long delayMs) { }
                @Override public void cancel() { }
            }, (device, location) -> location, tally, 400, 50);
    private final ShellMouse mouse = new ShellMouse(new ShellMouse.Out() {
        @Override public boolean move(long eventNs, long oldestNs, int samples, float dx, float dy, int buttons) {
            log.add("move " + (int) dx + "," + (int) dy + " b" + buttons + " n" + samples);
            return true;
        }
        @Override public boolean wheel(float vertical, float horizontal) {
            log.add("wheel " + (int) vertical + "," + (int) horizontal);
            return true;
        }
    }, tally, false);
    private final InputClient client = new InputClient(bytes -> {
        StringBuilder b = new StringBuilder("> ");
        for (int i = 0; i < bytes.length; i++) b.append(i == 0 ? String.valueOf((char) bytes[i]) : String.valueOf(bytes[i]));
        log.add(b.toString());
    }, descriptor -> descriptor.equals(TAG) ? 7 : -1, keyboard, mouse, tally, () -> now, chord -> log.add(chord == io.github.gjaku1031.pocketop.input.InputCapture.Chord.NONE ? "changed" : "changed " + chord));

    private List<String> take() {
        List<String> out = new ArrayList<>(log);
        log.clear();
        return out;
    }

    /** 상주가 보낸 덩이 하나: 받아 풀고, 다 풀었다고 알린다 */
    private void got(InputWire.Out out) {
        assertTrue(client.bytes(out.bytes(), out.length(), now));
        client.flush();
    }

    private static InputWire.Out wire() { return new InputWire.Out(); }

    /** 붙어서 둘 다 쥐라고 했고, 상주가 키보드(0)와 마우스(1)를 독점했다 */
    private void held() {
        client.want(BOTH);
        client.attached();
        InputWire.Out o = wire();
        o.state(InputWire.IDLE, 0, 0, 0);
        o.device(0, KEYS, true, TAG);
        o.device(1, MICE, true, "");
        o.state(InputWire.HOLDING, 2, 2, 0);
        got(o);
        assertEquals(List.of("> G3", "changed", "changed"), take());
    }

    private static void event(InputWire.Out o, int device, int type, int code, int value) { o.event(device, type, code, value, 900_000_000L); }

    // ================= 상주에 하는 말 =================
    @Test void 붙기_전에_바란_것은_붙을_때_말한다() {
        client.want(BOTH);
        assertEquals(List.of(), take(), "연결이 없으면 적어만 둔다");
        assertFalse(client.connected());
        client.attached();
        assertEquals(List.of("> G3", "changed"), take());
        assertTrue(client.connected());
    }

    @Test void 바란_것이_없으면_붙어도_쥐라고_하지_않는다() {
        client.attached();
        assertEquals(List.of("changed"), take(), "독점은 부탁한 동안만");
    }

    @Test void 같은_말은_되풀이하지_않고_바뀐_것만_말한다() {
        held();
        client.want(BOTH);
        assertEquals(List.of(), take());
        client.want(KEYS);
        client.want(KEYS);
        assertEquals(List.of("> G1"), take());
        client.want(0);
        client.want(0);
        assertEquals(List.of("> R"), take());
        client.want(MICE);
        assertEquals(List.of("> G2"), take());
    }

    @Test void 다시_쥐라고_할_때는_놓으라고_한_뒤에_말한다() {
        held();
        InputWire.Out o = wire();
        o.device(0, KEYS, false, "");
        o.state(InputWire.WATCHING, 2, 1, 0);
        got(o);
        take();
        assertEquals(InputWire.WATCHING, client.state());
        client.want(BOTH);
        assertEquals(List.of("> R", "> G3"), take(), "단축키로 놓은 키보드는 놓으라고 한 뒤의 부탁이라야 상주가 다시 쥔다");
        assertEquals(InputWire.IDLE, client.state(), "놓으라고 했으니 쉼으로 본다: 같은 말을 되풀이하지 않게");
    }

    @Test void 살아_있다는_말과_끝내라는_말은_붙어_있을_때만() {
        client.alive();
        client.quit();
        client.askCounts(() -> log.add("counts"));
        assertEquals(List.of(), take());
        client.attached();
        take();
        client.alive();
        client.quit();
        assertEquals(List.of("> A", "> Q"), take());
    }

    // ================= 받은 것 넘기기 =================
    @Test void 키는_키보드로_이동과_버튼과_휠은_마우스로_간다() {
        held();
        InputWire.Out o = wire();
        event(o, 0, KEY, A, 1);
        event(o, 0, SYN, 0, 0);
        event(o, 1, REL, ShellMouse.REL_X, 5);
        event(o, 1, SYN, 0, 0);
        event(o, 1, REL, ShellMouse.REL_Y, -2);
        event(o, 1, SYN, 0, 0);
        event(o, 1, KEY, ShellMouse.BTN_LEFT, 1);
        event(o, 1, SYN, 0, 0);
        event(o, 1, REL, ShellMouse.REL_WHEEL, -1);
        event(o, 1, SYN, 0, 0);
        event(o, 0, KEY, A, 0);
        event(o, 1, REL, ShellMouse.REL_X, 3);
        event(o, 1, SYN, 0, 0);
        got(o);
        assertEquals(List.of("key " + KeyEvent.KEYCODE_A + " down dev7", "move 5,-2 b" + MotionEvent.BUTTON_PRIMARY + " n2", "wheel -1,0",
                "key " + KeyEvent.KEYCODE_A + " up dev7", "move 3,0 b" + MotionEvent.BUTTON_PRIMARY + " n1"), take(),
                "이름표로 찾은 안드로이드 장치 번호(7), 덩이 끝에 남은 이동");
    }

    @Test void 이름표를_모르는_키보드는_음수_번호로_나온다() {
        client.want(KEYS);
        client.attached();
        InputWire.Out o = wire();
        o.device(4, KEYS, true, "");
        o.device(5, KEYS, true, "ffff");
        event(o, 4, KEY, A, 1);
        event(o, 5, KEY, A, 1);
        got(o);
        take().forEach(l -> { if (l.startsWith("key")) log.add(l); });
        assertEquals(List.of("key " + KeyEvent.KEYCODE_A + " down dev-6", "key " + KeyEvent.KEYCODE_A + " down dev-7"), take());
    }

    @Test void 글자판과_마우스가_한_장치면_둘_다_그_장치에서_온다() {
        client.want(BOTH);
        client.attached();
        InputWire.Out o = wire();
        o.device(0, BOTH, true, TAG);
        o.state(InputWire.HOLDING, 1, 1, 0);
        got(o);
        take();
        client.want(KEYS);   // 마우스만 놓는다: 이 장치는 키보드라 쥔 채다
        o = wire();
        event(o, 0, KEY, A, 1);
        event(o, 0, REL, ShellMouse.REL_X, 4);
        event(o, 0, SYN, 0, 0);
        got(o);
        assertEquals(List.of("> G1", "key " + KeyEvent.KEYCODE_A + " down dev7", "move 4,0 b0 n1"), take(),
                "이동은 계속 온다: 받는 쪽이 마우스 잡기를 보고 버린다");
        assertEquals(0, tally.late);
    }

    // ================= 놓은 뒤에 새지 않는다 =================
    @Test void 놓으라고_하기_전에_눌러_둔_키와_버튼을_뗀다() {
        held();
        InputWire.Out o = wire();
        event(o, 0, KEY, CTRL, 1);
        event(o, 0, KEY, A, 1);
        event(o, 1, KEY, ShellMouse.BTN_LEFT, 1);
        event(o, 1, SYN, 0, 0);
        got(o);
        take();
        client.want(0);
        assertEquals(List.of("key " + KeyEvent.KEYCODE_A + " up ctrl dev7", "key " + KeyEvent.KEYCODE_CTRL_LEFT + " up dev7", "move 0,0 b0 n0", "> R"), take());
        assertFalse(client.anyDown());
    }

    @Test void 놓으라고_한_뒤_늦게_온_사건은_버린다() {
        held();
        client.want(0);
        take();
        InputWire.Out o = wire();
        event(o, 0, KEY, A, 1);       // 놓으라는 말이 닿기 전에 읽힌 것
        event(o, 1, REL, ShellMouse.REL_X, 9);
        event(o, 1, SYN, 0, 0);
        o.device(0, KEYS, false, "");
        o.device(1, MICE, false, "");
        o.state(InputWire.IDLE, 0, 0, 0);
        got(o);
        assertEquals(List.of("changed"), take(), "폰 터미널을 연 뒤의 키가 모니터 앱에 들어가지 않는다");
        assertEquals(3, tally.late);
        assertEquals(1, tally.rxKeyDown, "받은 수에는 든다: 상주가 보낸 수와 견준다");
    }

    @Test void 다시_쥐면_그_장치의_사건을_다시_받는다() {
        held();
        client.want(0);
        client.want(BOTH);
        InputWire.Out o = wire();
        event(o, 0, KEY, A, 1);       // 옛 독점에서 늦게 온 것
        o.device(0, KEYS, false, "");
        o.device(1, MICE, false, "");
        o.device(0, KEYS, true, TAG);
        event(o, 0, KEY, A, 1);
        got(o);
        assertEquals(List.of("> R", "> G3", "key " + KeyEvent.KEYCODE_A + " down dev7", "changed"), take());
        assertEquals(1, tally.late);
    }

    @Test void 마우스만_놓으면_마우스의_늦은_사건만_버린다() {
        held();
        InputWire.Out o = wire();
        event(o, 1, KEY, ShellMouse.BTN_LEFT, 1);
        event(o, 1, SYN, 0, 0);
        got(o);
        take();
        client.want(KEYS);
        o = wire();
        event(o, 1, REL, ShellMouse.REL_X, 9);
        event(o, 1, SYN, 0, 0);
        event(o, 0, KEY, A, 1);
        got(o);
        assertEquals(List.of("move 0,0 b0 n0", "> G1", "key " + KeyEvent.KEYCODE_A + " down dev7"), take(), "누르고 있던 버튼은 놓으라고 하기 전에 뗀다");
        assertEquals(2, tally.late);
    }

    @Test void 모르는_장치의_사건은_버린다() {
        held();
        InputWire.Out o = wire();
        event(o, 9, KEY, A, 1);
        got(o);
        assertEquals(List.of(), take());
        assertEquals(1, tally.late);
    }

    @Test void 폰의_키는_붙어_있을_때만_상주에_넘긴다() {
        assertFalse(client.phoneKey(KeyEvent.KEYCODE_HOME, true, 0));
        held();
        assertTrue(client.phoneKey(KeyEvent.KEYCODE_HOME, true, 0));
        assertEquals(List.of("> K0310"), take());
    }

    // ================= 상주가 알린 상태 =================
    @Test void 사용자가_단축키로_놓으면_키보드에_눌린_키를_뗀다() {
        held();
        InputWire.Out o = wire();
        event(o, 0, KEY, CTRL, 1);    // 단축키의 수식키: K 는 상주가 삼킨다
        got(o);
        take();
        o = wire();
        o.device(0, KEYS, false, "");
        o.state(InputWire.WATCHING, 2, 1, 1);
        got(o);
        assertEquals(List.of("key " + KeyEvent.KEYCODE_CTRL_LEFT + " up dev7", "changed RELEASED"), take());
        assertEquals(InputWire.WATCHING, client.state());
        assertTrue(client.seesKeyboard(), "독점 없이 열어 같은 단축키를 지켜본다");
        assertFalse(client.holdsKeyboard());
    }

    @Test void 단축키_횟수가_바뀐_때만_사용자가_누른_것으로_알린다() {
        held();
        client.want(InputWire.WATCH_KEYBOARD | MICE);   // 타일로 키보드를 놓음
        assertEquals(List.of("> G6"), take());
        assertEquals(InputWire.WATCHING, client.state());
        InputWire.Out o = wire();
        o.device(0, KEYS, false, "");
        o.state(InputWire.WATCHING, 2, 1, 0);
        got(o);
        assertEquals(List.of("changed"), take(), "내 말로 바뀐 것이다");
        assertTrue(client.seesKeyboard());
        o = wire();
        o.state(InputWire.HOLDING, 2, 1, 1);
        o.device(0, KEYS, true, TAG);
        o.state(InputWire.HOLDING, 2, 2, 1);
        got(o);
        assertEquals(List.of("changed GRABBED"), take());
        client.want(BOTH);
        assertEquals(List.of("> G3"), take(), "상주가 이미 쥐었으니 놓았다 쥐라고 하지 않는다");
    }

    @Test void 지켜보라고_한_키보드를_단축키로_쥐어도_받는_쪽이_지켜보라면_다시_놓게_한다() {
        held();
        client.want(InputWire.WATCH_KEYBOARD);
        InputWire.Out o = wire();
        o.device(0, KEYS, false, "");
        o.device(1, MICE, false, "");
        o.state(InputWire.WATCHING, 1, 0, 0);
        o.state(InputWire.HOLDING, 1, 0, 1);
        o.device(0, KEYS, true, TAG);
        o.state(InputWire.HOLDING, 1, 1, 1);
        got(o);
        take();
        client.want(InputWire.WATCH_KEYBOARD);
        assertEquals(List.of("> G4"), take());
        assertFalse(client.holdsKeyboard());
        client.want(InputWire.WATCH_KEYBOARD);
        assertEquals(List.of(), take(), "놓게 한 뒤에는 되풀이하지 않는다");
    }

    @Test void 키보드를_놓은_채_상주가_끊겼다_붙어도_놓은_채다() {
        held();
        InputWire.Out o = wire();
        o.device(0, KEYS, false, "");
        o.state(InputWire.WATCHING, 2, 1, 1);
        got(o);
        client.want(InputWire.WATCH_KEYBOARD | MICE);   // 듣는 쪽이 키보드 잡기를 끄고 하는 말
        client.detached();
        take();
        client.attached();
        assertEquals(List.of("> G6", "changed"), take(), "키보드를 쥐라고 하면 받는 쪽이 놓은 줄 아는 키보드의 키가 모두 사라진다");
        o = wire();
        o.state(InputWire.IDLE, 0, 0, 0);   // 새로 뜬 상주: 횟수가 다르지만 단축키를 누른 것이 아니다
        o.state(InputWire.WATCHING, 2, 1, 0);
        got(o);
        assertEquals(List.of("changed"), take());
    }

    @Test void 상주가_키보드를_보는지와_쥐었는지를_안다() {
        client.want(BOTH);
        client.attached();
        assertFalse(client.seesKeyboard());
        InputWire.Out o = wire();
        o.device(1, MICE, true, "");
        o.state(InputWire.HOLDING, 1, 1, 0);
        got(o);
        assertTrue(client.holdsMouse());
        assertFalse(client.seesKeyboard(), "열린 것이 마우스뿐이다: 키보드를 열지 못했으면 단축키를 볼 것이 없다");
        assertFalse(client.holdsKeyboard());
        o = wire();
        o.state(InputWire.HOLDING, 2, 1, 0);
        got(o);
        assertTrue(client.seesKeyboard(), "키보드를 열었다 (눌린 키가 있어 독점은 아직)");
        assertFalse(client.holdsKeyboard());
        o = wire();
        o.device(0, KEYS, true, TAG);
        o.state(InputWire.HOLDING, 2, 2, 0);
        got(o);
        assertTrue(client.holdsKeyboard());
        client.want(MICE);
        assertFalse(client.seesKeyboard(), "키보드를 쥐라고 하지 않았으면 상주는 단축키를 보지 않는다");
        assertFalse(client.holdsKeyboard(), "놓으라고 한 키보드");
        assertTrue(client.holdsMouse(), "마우스는 그대로 쥔다");
        client.want(InputWire.WATCH_KEYBOARD | MICE);
        assertTrue(client.holdsMouse(), "키보드를 놓고 지켜보는 동안에도");
        client.want(InputWire.WATCH_KEYBOARD);
        assertFalse(client.holdsMouse(), "놓으라고 한 마우스");
    }

    @Test void 같은_번호의_장치가_다시_오면_앞의_것에_눌린_키를_뗀다() {
        held();
        InputWire.Out o = wire();
        event(o, 0, KEY, A, 1);
        o.device(0, KEYS, true, "");   // 커널이 사건을 버려 상주가 닫았다 열었다
        got(o);
        assertEquals(List.of("key " + KeyEvent.KEYCODE_A + " down dev7", "key " + KeyEvent.KEYCODE_A + " up dev7", "changed"), take());
    }

    // ================= 끊김 =================
    @Test void 연결이_끊기면_눌러_둔_것을_모두_떼고_잊는다() {
        held();
        InputWire.Out o = wire();
        event(o, 0, KEY, A, 1);
        event(o, 1, KEY, ShellMouse.BTN_RIGHT, 1);
        event(o, 1, SYN, 0, 0);
        got(o);
        take();
        client.detached();
        assertEquals(List.of("key " + KeyEvent.KEYCODE_A + " up dev7", "move 0,0 b0 n0", "changed"), take());
        assertFalse(client.connected());
        assertEquals(InputWire.IDLE, client.state());
        assertFalse(client.seesKeyboard());
        client.detached();
        assertEquals(List.of(), take(), "두 번 알려도 한 번만");
        client.want(KEYS);
        assertEquals(List.of(), take(), "끊긴 동안에는 말하지 않는다");
        client.attached();
        assertEquals(List.of("> G1", "changed"), take(), "다시 붙으면 지금 바라는 것을 말한다");
    }

    @Test void 형식이_어긋난_덩이는_받지_않는다() {
        held();
        byte[] bad = {'x', 1, 2, 3};
        assertFalse(client.bytes(bad, bad.length, now), "부른 쪽이 연결을 끊는다");
    }

    // ================= 수와 시간 =================
    @Test void 받은_사건을_상주와_같은_갈래로_센다() {
        held();
        InputWire.Out o = wire();
        event(o, 0, KEY, A, 1);
        event(o, 0, KEY, A, 2);
        event(o, 0, KEY, A, 0);
        event(o, 0, SYN, 0, 0);
        event(o, 1, KEY, ShellMouse.BTN_LEFT, 1);
        event(o, 1, REL, ShellMouse.REL_X, 1);
        event(o, 1, REL, ShellMouse.REL_WHEEL, 1);
        event(o, 1, SYN, 0, 0);
        got(o);
        assertEquals(3, tally.rxKeyDown, "키·버튼의 누름과 커널 반복");
        assertEquals(1, tally.rxKeyUp);
        assertEquals(2, tally.rxRel);
        assertEquals(2, tally.rxSyn);
    }

    @Test void 걸린_시간을_키와_이동_따로_센다() {
        held();
        InputWire.Out o = wire();
        o.event(0, KEY, A, 1, now - 3_000_000);
        o.event(1, REL, ShellMouse.REL_X, 1, now - 3_000_000);
        o.event(1, REL, ShellMouse.REL_Y, 1, now - 3_000_000);
        o.event(1, SYN, 0, 0, now - 3_000_000);
        o.event(1, KEY, ShellMouse.BTN_LEFT, 1, now - 3_000_000);
        o.event(1, SYN, 0, 0, now - 3_000_000);
        long rx = now - 1_000_000;    // 상주가 읽고 2ms 뒤에 연결이 받고, 1ms 뒤에 메인이 푼다
        assertTrue(client.bytes(o.bytes(), o.length(), rx));
        client.flush();
        assertEquals(1, tally.keyToLink.count());
        assertEquals(2.048, tally.keyToLink.atMost(1), 1e-9);
        assertEquals(1.024, tally.keyToMain.atMost(1), 1e-9);
        assertEquals(1, tally.moveToLink.count(), "이동이 든 보고마다 한 번 (X·Y 가 같이 와도, 버튼만 든 보고는 빼고)");
        assertEquals(2.048, tally.moveToLink.atMost(1), 1e-9);
    }

    @Test void 상주의_누적_수를_물어_받는다() {
        held();
        client.askCounts(() -> log.add("counts"));
        InputWire.Out o = wire();
        o.counts(new int[]{5, 5, 40, 20, 0, 0, 0, 0});
        got(o);
        assertEquals(List.of("> T", "counts"), take());
        assertTrue(tally.text().startsWith("상주가 보냄 키 누름 5 · 키 뗌 5 · 이동·휠 40 · 묶음 끝 20 "), tally.text());
        got(o);
        assertEquals(List.of(), take(), "묻지 않은 답에는 부르지 않는다");
    }
}
