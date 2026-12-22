package io.github.gjaku1031.pocketop.input;

import static org.junit.jupiter.api.Assertions.assertEquals;

import android.view.KeyEvent;

import io.github.gjaku1031.pocketop.shellinput.InputTally;
import io.github.gjaku1031.pocketop.shellinput.ShellKeyboard;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** 안드로이드 설정에서 배열을 바꾼 소식이 데스크탑과 셸 입력 둘 다에 가는지 */
class KeyboardLayoutWatchTest {
    private static final int Q = 16;

    @Test void 배열_소식이_오면_셸_입력이_그_자리를_다시_묻는다() {
        int[] layout = {KeyEvent.KEYCODE_Q};
        List<Integer> got = new ArrayList<>();
        ShellKeyboard keyboard = new ShellKeyboard(s -> { if (s.down()) got.add(s.code()); }, new ShellKeyboard.Timer() {
            @Override public void set(long delayMs) { }
            @Override public void cancel() { }
        }, (device, location) -> layout[0], new InputTally(), 400, 50);
        KeyboardLayoutWatch watch = new KeyboardLayoutWatch(null, () -> List.of(5), xkb -> { }, keyboard::layoutChanged);
        keyboard.attach(0, 5);
        press(keyboard);
        layout[0] = KeyEvent.KEYCODE_A;   // 안드로이드 설정에서 프랑스어 배열을 고름
        press(keyboard);
        watch.look(KeyboardLayoutWatch.Why.DEVICES);
        press(keyboard);
        assertEquals(List.of(KeyEvent.KEYCODE_Q, KeyEvent.KEYCODE_Q, KeyEvent.KEYCODE_A), got);
    }

    @Test void 정한_배열이_앞과_같아도_둘_다에_알린다() {
        List<String> told = new ArrayList<>();
        KeyboardLayoutWatch watch = new KeyboardLayoutWatch(null, List::of, told::add, () -> told.add("forget"));
        watch.look(KeyboardLayoutWatch.Why.START);
        watch.look(KeyboardLayoutWatch.Why.RESUMED);
        assertEquals(List.of("forget", "us", "forget", "us"), told);
    }

    private static void press(ShellKeyboard k) {
        k.key(0, Q, 1, 0);
        k.key(0, Q, 0, 0);
    }
}
