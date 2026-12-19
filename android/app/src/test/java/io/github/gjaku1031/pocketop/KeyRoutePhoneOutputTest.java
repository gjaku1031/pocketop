package io.github.gjaku1031.pocketop;

import static org.junit.jupiter.api.Assertions.assertEquals;

import android.view.KeyEvent;

import org.junit.jupiter.api.Test;

/** 폰 출력 켜고 끄기 단축키 (Ctrl+Alt+Shift+D): 데스크탑에서만 Pocketop 이 받는다 */
public class KeyRoutePhoneOutputTest {
    private static KeyRoute.Input d(boolean gui, boolean moonlight, int action, int repeat) {
        KeyRoute.Input in = new KeyRoute.Input();
        in.key = KeyEvent.KEYCODE_D;
        in.action = action;
        in.repeat = repeat;
        in.ctrl = in.alt = in.shift = true;
        in.keyboardCapture = true;
        in.guiApp = gui;
        in.moonlightApp = moonlight;
        return in;
    }

    @Test public void 데스크탑에서_처음_누름만_토글() {
        assertEquals(KeyRoute.Kind.TOGGLE_PHONE_OUTPUT, KeyRoute.route(d(true, false, KeyEvent.ACTION_DOWN, 0)).kind);
        assertEquals(KeyRoute.Kind.CONSUME, KeyRoute.route(d(true, false, KeyEvent.ACTION_DOWN, 1)).kind);
        assertEquals(KeyRoute.Kind.CONSUME, KeyRoute.route(d(true, false, KeyEvent.ACTION_UP, 0)).kind);
    }

    @Test public void 문라이트에서는_PC_로_간다() {
        assertEquals(KeyRoute.Kind.STREAM, KeyRoute.route(d(false, true, KeyEvent.ACTION_DOWN, 0)).kind);
    }

    @Test public void 수식키가_모자라면_데스크탑으로() {
        KeyRoute.Input in = d(true, false, KeyEvent.ACTION_DOWN, 0);
        in.shift = false;
        assertEquals(KeyRoute.Kind.GUI, KeyRoute.route(in).kind);
    }
}
