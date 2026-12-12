package io.github.gjaku1031.pocketop.input;

import static org.junit.jupiter.api.Assertions.assertEquals;

import android.view.MotionEvent;

import io.github.gjaku1031.pocketop.gui.GuiClient;
import io.github.gjaku1031.pocketop.moonlight.StreamInput;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** 우분투 데스크탑으로 가는 마우스 버튼: 옆 버튼(뒤로·앞으로)까지 컴포지터로 (#220) */
class MouseGuiButtonsTest {
    final List<String> sent = new ArrayList<>();

    final GuiClient gui = new GuiClient(null) {
        @Override public boolean move(int x, int y) { return true; }
        @Override public boolean button(int btn, boolean down) { sent.add(Integer.toHexString(btn) + (down ? "↓" : "↑")); return true; }
    };

    final MouseController mouse = new MouseController(new MouseController.Host() {
        @Override public int viewWidth() { return 1920; }
        @Override public int viewHeight() { return 1080; }
        @Override public void cursorMoved() { }
        @Override public GuiClient gui() { return gui; }
        @Override public StreamInput stream() { return null; }
    });

    @Test
    void 뒤로_앞으로_버튼은_BTN_SIDE_BTN_EXTRA() {
        mouse.relative(0, 0, MotionEvent.BUTTON_BACK);
        mouse.relative(0, 0, 0);
        mouse.relative(0, 0, MotionEvent.BUTTON_FORWARD);
        mouse.relative(0, 0, 0);
        assertEquals(List.of("113↓", "113↑", "114↓", "114↑"), sent);
    }

    @Test
    void 왼쪽_버튼은_그대로_BTN_LEFT() {
        mouse.relative(0, 0, MotionEvent.BUTTON_PRIMARY);
        mouse.relative(0, 0, 0);
        assertEquals(List.of("110↓", "110↑"), sent);
    }
}
