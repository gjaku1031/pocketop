package io.github.gjaku1031.pocketop.shellinput;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import android.view.KeyEvent;

import io.github.gjaku1031.pocketop.input.KeyStroke;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** 입력 상주가 읽은 키 → 안드로이드가 주던 것과 같은 값 (ADR-0037): 키코드, 수식키, 반복, 뗌이 새지 않는지 */
class ShellKeyboardTest {
    /** evdev 의 키 번호 */
    private static final int A = 30, S = 31, Q = 16, CTRL = 29, RIGHT_SHIFT = 54, ALT = 56, META = 125, BACKSPACE = 14, HANGEUL = 122;
    private static final long TIMEOUT = 400, DELAY = 50;

    private final List<KeyStroke> got = new ArrayList<>();
    /** 반복의 시계에 건 것: 다음에 울릴 때까지의 ms, 안 걸렸으면 -1 */
    private long timer = -1;
    private final InputTally tally = new InputTally();
    /** 받는 쪽이 키를 받다가 할 일 (잡기를 끄며 떼기) */
    private Runnable onKey = () -> { };
    private final ShellKeyboard keyboard = new ShellKeyboard(s -> { got.add(s); onKey.run(); }, new ShellKeyboard.Timer() {
        @Override public void set(long delayMs) { timer = delayMs; }
        @Override public void cancel() { timer = -1; }
    }, (device, location) -> device == 7 && location == KeyEvent.KEYCODE_Q ? KeyEvent.KEYCODE_A : location, tally, TIMEOUT, DELAY);

    /** 낸 키를 한 줄로: 키코드 누름/뗌 [반복] [수식키] */
    private List<String> lines() {
        List<String> out = new ArrayList<>();
        for (KeyStroke s : got) {
            out.add(s.code() + (s.down() ? " down" : " up") + (s.repeat() > 0 ? " x" + s.repeat() : "")
                    + (s.shift() ? " shift" : "") + (s.ctrl() ? " ctrl" : "") + (s.alt() ? " alt" : "") + (s.meta() ? " meta" : ""));
        }
        got.clear();
        return out;
    }

    private static long ns(long ms) { return ms * 1_000_000L; }

    @Test void 키_하나를_누르고_뗀다() {
        keyboard.attach(0, 5);
        keyboard.key(0, A, 1, ns(1000));
        keyboard.key(0, A, 0, ns(1080));
        KeyStroke down = got.get(0), up = got.get(1);
        assertEquals(KeyEvent.KEYCODE_A, down.code());
        assertEquals(A, down.scan(), "스캔코드는 그대로: 데스크탑은 이것만 쓴다");
        assertEquals(5, down.device(), "안드로이드의 장치 번호");
        assertEquals(1000, down.eventTime(), "상주가 읽은 때 (uptime ms 와 같은 시계)");
        assertEquals(1080, up.eventTime());
        assertFalse(down.modifier());
        assertFalse(down.mouseSource());
        assertFalse(down.virtualKeyboard());
        assertEquals(List.of(KeyEvent.KEYCODE_A + " down", KeyEvent.KEYCODE_A + " up"), lines());
        assertFalse(keyboard.anyDown());
    }

    @Test void 수식키는_제_누름에_들고_제_뗌에_빠진다() {
        keyboard.attach(0, 5);
        keyboard.key(0, CTRL, 1, 0);
        keyboard.key(0, A, 1, 0);
        keyboard.key(0, CTRL, 0, 0);
        keyboard.key(0, A, 0, 0);
        assertTrue(got.get(0).modifier());
        assertEquals(List.of(KeyEvent.KEYCODE_CTRL_LEFT + " down ctrl", KeyEvent.KEYCODE_A + " down ctrl",
                KeyEvent.KEYCODE_CTRL_LEFT + " up", KeyEvent.KEYCODE_A + " up"), lines());
    }

    @Test void 수식키는_모든_키보드의_것을_합친다() {
        keyboard.attach(0, 5);
        keyboard.attach(1, 6);
        keyboard.key(0, RIGHT_SHIFT, 1, 0);
        keyboard.key(0, META, 1, 0);
        keyboard.key(1, ALT, 1, 0);
        keyboard.key(1, A, 1, 0);
        got.subList(0, 3).clear();
        assertEquals(6, got.get(0).device());
        assertEquals(List.of(KeyEvent.KEYCODE_A + " down shift alt meta"), lines());
    }

    @Test void 한영_키는_조합기가_아는_키코드로_나온다() {
        keyboard.attach(0, 5);
        keyboard.key(0, HANGEUL, 1, 0);
        assertEquals(List.of(KeyEvent.KEYCODE_KANA + " down"), lines());
    }

    @Test void 키보드_배열을_따른다() {
        keyboard.attach(0, 7);   // 이 장치의 배열에서는 Q 자리가 A 를 낸다 (프랑스어 배열)
        keyboard.key(0, Q, 1, 0);
        keyboard.key(0, Q, 0, 0);
        assertEquals(Q, got.get(0).scan());
        assertEquals(List.of(KeyEvent.KEYCODE_A + " down", KeyEvent.KEYCODE_A + " up"), lines());
    }

    @Test void 안드로이드가_모르는_장치는_자리_값과_음수_번호로_나온다() {
        keyboard.attach(0, -1);
        keyboard.attach(3, -1);
        keyboard.key(0, Q, 1, 0);
        keyboard.key(3, Q, 1, 0);
        assertEquals(-2, got.get(0).device(), "-1 은 가상 키보드라 그 아래부터");
        assertEquals(-5, got.get(1).device(), "장치마다 다른 번호: 스트림 PC 에 눌린 키를 장치별로 뗀다");
        assertFalse(got.get(0).virtualKeyboard());
        assertEquals(List.of(KeyEvent.KEYCODE_Q + " down", KeyEvent.KEYCODE_Q + " down"), lines());
    }

    @Test void 표에_없는_키도_스캔코드와_함께_나온다() {
        keyboard.attach(0, 5);
        keyboard.key(0, 183, 1, 0);   // F13
        assertEquals(183, got.get(0).scan());
        assertEquals(List.of(KeyEvent.KEYCODE_UNKNOWN + " down"), lines());
    }

    @Test void 누르고_있으면_반복을_만든다() {
        keyboard.attach(0, 5);
        keyboard.key(0, BACKSPACE, 1, ns(1000));
        assertEquals(TIMEOUT, timer, "처음 반복까지");
        keyboard.repeat(1400);
        assertEquals(DELAY, timer, "그 뒤로는 반복 사이");
        keyboard.repeat(1450);
        assertEquals(1450, got.get(2).eventTime(), "반복 사건의 시각은 울린 때");
        assertEquals(BACKSPACE, got.get(2).scan());
        keyboard.key(0, BACKSPACE, 0, ns(1460));
        assertEquals(-1, timer, "떼면 멈춘다");
        assertEquals(List.of(KeyEvent.KEYCODE_DEL + " down", KeyEvent.KEYCODE_DEL + " down x1", KeyEvent.KEYCODE_DEL + " down x2",
                KeyEvent.KEYCODE_DEL + " up"), lines());
        keyboard.repeat(1500);   // 멈춘 뒤에 늦게 울려도
        assertEquals(List.of(), lines());
    }

    @Test void 반복은_마지막에_누른_키_하나이고_누른_때의_수식키다() {
        keyboard.attach(0, 5);
        keyboard.key(0, RIGHT_SHIFT, 1, 0);
        keyboard.key(0, A, 1, 0);
        keyboard.key(0, S, 1, 0);
        keyboard.key(0, RIGHT_SHIFT, 0, 0);
        assertEquals(-1, timer, "같은 장치의 어느 키든 떼면 멈춘다 (안드로이드와 같다)");
        keyboard.key(0, A, 0, 0);
        keyboard.key(0, A, 1, 0);
        lines();
        keyboard.key(0, CTRL, 1, 0);
        keyboard.repeat(0);
        assertEquals(List.of(KeyEvent.KEYCODE_CTRL_LEFT + " down ctrl", KeyEvent.KEYCODE_CTRL_LEFT + " down x1 ctrl"), lines(),
                "수식키도 반복한다 (안드로이드와 같다)");
        keyboard.key(0, S, 0, 0);
        keyboard.key(0, S, 1, 0);
        keyboard.key(0, CTRL, 0, 0);
        assertEquals(-1, timer);
    }

    @Test void 반복하는_글자는_누른_때의_수식키를_싣는다() {
        keyboard.attach(0, 5);
        keyboard.attach(1, 6);
        keyboard.key(0, RIGHT_SHIFT, 1, 0);
        keyboard.key(1, A, 1, 0);
        keyboard.key(0, RIGHT_SHIFT, 0, 0);
        assertEquals(TIMEOUT, timer, "다른 장치의 뗌은 반복을 멈추지 않는다");
        lines();
        keyboard.repeat(0);
        assertEquals(List.of(KeyEvent.KEYCODE_A + " down x1 shift"), lines());
    }

    @Test void 커널의_반복은_버린다() {
        keyboard.attach(0, 5);
        keyboard.key(0, A, 1, 0);
        keyboard.key(0, A, 2, 0);
        keyboard.key(0, A, 2, 0);
        assertEquals(List.of(KeyEvent.KEYCODE_A + " down"), lines());
        assertEquals(2, tally.keyDropped);
    }

    @Test void 장치가_빠지면_눌린_키를_나중_누른_것부터_뗀다() {
        keyboard.attach(0, 5);
        keyboard.attach(1, 6);
        keyboard.key(0, CTRL, 1, 0);
        keyboard.key(0, ALT, 1, 0);
        keyboard.key(0, A, 1, 0);
        keyboard.key(1, S, 1, 0);
        lines();
        keyboard.release(0, 777);
        assertEquals(777, got.get(0).eventTime());
        assertEquals(List.of(KeyEvent.KEYCODE_A + " up ctrl alt", KeyEvent.KEYCODE_ALT_LEFT + " up ctrl", KeyEvent.KEYCODE_CTRL_LEFT + " up"), lines(),
                "수식키가 마지막에: 글자의 뗌이 조합으로 읽힌다");
        assertTrue(keyboard.anyDown(), "다른 장치의 키는 그대로");
        assertEquals(TIMEOUT, timer, "다른 장치의 반복도 그대로");
        keyboard.key(0, A, 0, 0);   // 빠진 장치에서 늦게 온 뗌
        assertEquals(List.of(), lines());
        assertEquals(3, tally.keyLifted);
        assertEquals(1, tally.keyDropped);
    }

    @Test void 모두_떼면_진짜_뗌은_버린다() {
        keyboard.attach(0, 5);
        keyboard.key(0, CTRL, 1, 0);
        keyboard.key(0, A, 1, 0);
        lines();
        keyboard.releaseAll(9);
        assertEquals(-1, timer);
        assertEquals(List.of(KeyEvent.KEYCODE_A + " up ctrl", KeyEvent.KEYCODE_CTRL_LEFT + " up"), lines());
        assertFalse(keyboard.anyDown());
        keyboard.key(0, A, 0, 0);
        keyboard.key(0, CTRL, 0, 0);
        assertEquals(List.of(), lines(), "뗌이 두 번 가지 않는다");
        keyboard.key(0, A, 1, 0);
        assertEquals(List.of(KeyEvent.KEYCODE_A + " down"), lines(), "장치는 그대로 안다: 다시 누르면 간다");
    }

    @Test void 뗌의_키코드는_누를_때_낸_것이다() {
        int[] layout = {KeyEvent.KEYCODE_A};
        ShellKeyboard k = new ShellKeyboard(got::add, new ShellKeyboard.Timer() {
            @Override public void set(long delayMs) { }
            @Override public void cancel() { }
        }, (device, location) -> layout[0], tally, TIMEOUT, DELAY);
        k.attach(0, 5);
        k.key(0, Q, 1, 0);
        layout[0] = KeyEvent.KEYCODE_Z;   // 누른 사이에 배열이 바뀜
        k.key(0, Q, 0, 0);
        assertEquals(List.of(KeyEvent.KEYCODE_A + " down", KeyEvent.KEYCODE_A + " up"), lines());
    }

    @Test void 배열은_자리마다_한_번만_묻고_바뀌면_다시_묻는다() {
        int[] asked = {0};
        int[] answer = {KeyEvent.KEYCODE_A};
        ShellKeyboard k = new ShellKeyboard(got::add, new ShellKeyboard.Timer() {
            @Override public void set(long delayMs) { }
            @Override public void cancel() { }
        }, (device, location) -> { asked[0]++; return answer[0]; }, tally, TIMEOUT, DELAY);
        k.attach(0, 5);
        for (int i = 0; i < 3; i++) { k.key(0, Q, 1, 0); k.key(0, Q, 0, 0); }
        assertEquals(1, asked[0], "물을 때마다 시스템 서버를 다녀온다: 키마다 묻지 않는다");
        answer[0] = KeyEvent.KEYCODE_Z;
        k.layoutChanged();
        got.clear();
        k.key(0, Q, 1, 0);
        assertEquals(2, asked[0]);
        assertEquals(List.of(KeyEvent.KEYCODE_Z + " down"), lines());
    }

    @Test void 뗌을_놓친_키를_다시_누르면_새_누름이다() {
        keyboard.attach(0, 5);
        keyboard.key(0, A, 1, 0);
        keyboard.key(0, A, 1, 0);
        keyboard.key(0, A, 0, 0);
        assertEquals(List.of(KeyEvent.KEYCODE_A + " down", KeyEvent.KEYCODE_A + " down", KeyEvent.KEYCODE_A + " up"), lines());
        assertFalse(keyboard.anyDown());
    }

    @Test void 받는_쪽이_누름을_받다가_모두_떼면_반복이_남지_않는다() {
        keyboard.attach(0, 5);
        keyboard.key(0, CTRL, 1, 0);
        lines();
        onKey = () -> { onKey = () -> { }; keyboard.releaseAll(5); };   // 그 누름이 잡기를 끈다
        keyboard.key(0, A, 1, 0);
        assertEquals(List.of(KeyEvent.KEYCODE_A + " down ctrl", KeyEvent.KEYCODE_A + " up ctrl", KeyEvent.KEYCODE_CTRL_LEFT + " up"), lines());
        assertEquals(-1, timer, "뗀 키의 반복을 걸지 않는다");
        assertFalse(keyboard.anyDown());
    }

    @Test void 모르는_장치의_키는_버린다() {
        keyboard.key(9, A, 1, 0);
        assertEquals(List.of(), lines());
        assertEquals(1, tally.keyDropped);
    }

    @Test void 낸_것을_센다() {
        keyboard.attach(0, 5);
        keyboard.key(0, A, 1, 0);
        keyboard.repeat(0);
        keyboard.repeat(0);
        keyboard.key(0, A, 0, 0);
        keyboard.key(0, S, 1, 0);
        keyboard.releaseAll(0);
        assertEquals(2, tally.keyDown);
        assertEquals(1, tally.keyUp);
        assertEquals(2, tally.keyRepeat);
        assertEquals(1, tally.keyLifted);
        assertEquals(0, tally.keyDropped);
    }
}
