package io.github.gjaku1031.pocketop.input;

import static org.junit.jupiter.api.Assertions.assertEquals;

import android.view.MotionEvent;

import io.github.gjaku1031.pocketop.gui.GuiClient;
import io.github.gjaku1031.pocketop.moonlight.StreamInput;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** 모니터 모달이 떠 있는 동안의 마우스 (#19): 데스크탑으로 가지 않고, 뜨고 닫히는 사이에 누르고 있던 버튼이 어느 쪽에도 새지 않는다 */
class MouseModalTest {
    /** 데스크탑(컴포지터)이 받은 것 */
    final List<String> guest = new ArrayList<>();
    /** 모달이 받은 것 */
    final List<String> modal = new ArrayList<>();
    boolean modalUp;

    final GuiClient gui = new GuiClient(null) {
        /** 마지막으로 받은 자리. 처음 커서 자리는 이미 받은 것으로 친다 (누르는 자리는 MouseSpotTest) */
        int atX = 200, atY = 200;
        @Override public boolean move(int x, int y) { atX = x; atY = y; guest.add("move"); return true; }
        @Override public boolean pointerAt(boolean phone, int x, int y) { return !phone && x == atX && y == atY; }
        @Override public boolean button(int btn, boolean down) { guest.add(Integer.toHexString(btn) + (down ? "↓" : "↑")); return true; }
        @Override public boolean axis(int v, int h) { guest.add("wheel"); return true; }
    };

    final MouseController mouse = new MouseController(new MouseController.Host() {
        @Override public int viewWidth() { return 1920; }
        @Override public int viewHeight() { return 1080; }
        @Override public void cursorMoved() { }
        @Override public GuiClient gui() { return gui; }
        @Override public StreamInput stream() { return null; }
        @Override public MouseController.Modal modal() {
            return modalUp ? (x, y, down) -> modal.add((down ? "↓" : "↑") + (int) x + "," + (int) y) : null;
        }
    });

    /** 모달이 뜨거나 닫힌다: 입력 잡기 module 이 하는 차례 그대로 (바뀌기 전에 버튼을 뗀다) */
    private void modal(boolean up) {
        mouse.retarget();
        modalUp = up;
    }

    @Test void 떠_있는_동안_이동과_버튼과_휠은_데스크탑으로_가지_않는다() {
        mouse.sensitivity = 1;
        modal(true);
        mouse.captured(false, 10, 5, 0, 0, 0);
        mouse.captured(false, 0, 0, MotionEvent.BUTTON_PRIMARY, 0, 0);
        mouse.captured(false, 0, 0, 0, 0, 0);
        mouse.captured(false, 0, 0, MotionEvent.BUTTON_SECONDARY, 0, 0);
        mouse.captured(false, 0, 0, 0, 0, 0);
        mouse.captured(true, 0, 0, 0, 1, 0);
        assertEquals(List.of(), guest);
        assertEquals(List.of("↓210,205", "↑210,205"), modal, "Pocketop 커서는 움직이고, 왼쪽 버튼만 그 자리와 함께 모달에");
    }

    @Test void 셸에서_읽은_마우스도_같은_입구를_지난다() {
        mouse.sensitivity = 1;
        mouse.shellMoved(2_000, 1_000, 3, 10, 5, MotionEvent.BUTTON_PRIMARY);
        mouse.shellWheel(1, 0);
        assertEquals(List.of("move", "110↓", "wheel"), guest, "데스크탑으로: 이동 뒤 그 자리에서 버튼, 휠");
        modal(true);
        assertEquals("110↑", guest.get(guest.size() - 1), "모달이 뜨면 누르고 있던 버튼을 뗀다");
        guest.clear();
        mouse.shellMoved(3_000, 3_000, 0, 0, 0, 0);
        mouse.shellMoved(4_000, 4_000, 0, 0, 0, MotionEvent.BUTTON_PRIMARY);
        mouse.shellWheel(1, 0);
        assertEquals(List.of(), guest, "모달이 떠 있는 동안은 이 길의 마우스도 데스크탑으로 가지 않는다");
        assertEquals(List.of("↓210,205"), modal);
    }

    @Test void 끌던_버튼은_모달이_뜰_때_데스크탑에서_떼고_모달의_누름으로_치지_않는다() {
        mouse.captured(false, 0, 0, MotionEvent.BUTTON_PRIMARY, 0, 0);
        assertEquals(List.of("110↓"), guest);
        modal(true);
        assertEquals(List.of("110↓", "110↑"), guest, "뗌이 오지 않을 것이라 먼저 뗀다");
        mouse.captured(false, 3, 0, MotionEvent.BUTTON_PRIMARY, 0, 0);   // 아직 누른 채 움직인다
        assertEquals(List.of(), modal, "모달이 뜨기 전에 누른 버튼이다");
        mouse.captured(false, 0, 0, 0, 0, 0);
        assertEquals(List.of(), modal, "그 버튼의 뗌도 모달의 것이 아니다");
        mouse.captured(false, 0, 0, MotionEvent.BUTTON_PRIMARY, 0, 0);
        assertEquals(1, modal.size(), "뗀 뒤 새로 누른 것부터 받는다");
    }

    @Test void 모달에서_누른_버튼은_닫힌_뒤_데스크탑에_누름으로도_뗌으로도_가지_않는다() {
        modal(true);
        mouse.captured(false, 0, 0, MotionEvent.BUTTON_PRIMARY, 0, 0);
        modal(false);   // 누른 채 닫혔다 (폰에서 답했다)
        mouse.captured(false, 4, 0, MotionEvent.BUTTON_PRIMARY, 0, 0);
        mouse.captured(false, 0, 0, 0, 0, 0);
        assertEquals(List.of("move"), guest, "이동만 간다");
        mouse.captured(false, 0, 0, MotionEvent.BUTTON_PRIMARY, 0, 0);
        mouse.captured(false, 0, 0, 0, 0, 0);
        assertEquals(List.of("move", "110↓", "110↑"), guest, "뗀 뒤의 누름은 전처럼");
    }

    @Test void 휠_사건은_누르고_있는_버튼을_잊게_하지_않는다() {
        mouse.captured(false, 0, 0, MotionEvent.BUTTON_PRIMARY, 0, 0);
        modal(true);
        mouse.captured(true, 0, 0, 0, 1, 0);   // 휠 사건에는 버튼의 지금 상태가 없다
        mouse.captured(false, 0, 0, MotionEvent.BUTTON_PRIMARY, 0, 0);
        assertEquals(List.of(), modal);
    }
}
