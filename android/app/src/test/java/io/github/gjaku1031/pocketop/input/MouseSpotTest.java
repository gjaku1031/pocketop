package io.github.gjaku1031.pocketop.input;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import android.view.MotionEvent;

import io.github.gjaku1031.pocketop.gui.GuiClient;
import io.github.gjaku1031.pocketop.phoneoutput.PhoneOutputLayout;
import io.github.gjaku1031.pocketop.phoneoutput.PhoneOutputPointer;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** 보이는 커서의 자리와 데스크탑이 누름·휠을 받는 자리가 같다: 모니터를 뽑고 꽂기, 모니터 모달, 둘째 화면(폰) */
class MouseSpotTest {
    /** 데스크탑(컴포지터)이 받은 것 */
    final List<String> guest = new ArrayList<>();
    int width = 1920, height = 1080;
    boolean modalUp;
    /** 모달이 받은 것 */
    final List<String> modal = new ArrayList<>();
    /** 두 출력에 걸친 마우스 자리: {@link #overPhone} 전에는 꺼져 있다 */
    final PhoneOutputPointer phone = new PhoneOutputPointer();
    /** 컴포지터가 아는 포인터 자리: 버튼과 휠은 여기에 들어간다. 새로 떠서 모르면 null */
    String at;

    final GuiClient gui = new GuiClient(null) {
        @Override public boolean move(int x, int y) { return go("move ", x + "," + y); }
        @Override public boolean phoneTouch(int action, int x, int y) { return go("phone" + action + " ", "폰 " + x + "," + y); }
        @Override public boolean pointerAt(boolean phone, int x, int y) { return ((phone ? "폰 " : "") + x + "," + y).equals(at); }
        @Override public boolean button(int btn, boolean down) { return guest.add(Integer.toHexString(btn) + (down ? "↓ " : "↑ ") + at); }
        @Override public boolean axis(int v, int h) { return guest.add("wheel " + at); }
        private boolean go(String what, String to) {
            at = to;
            return guest.add(what + to);
        }
    };

    final MouseController mouse = new MouseController(new MouseController.Host() {
        @Override public int viewWidth() { return width; }
        @Override public int viewHeight() { return height; }
        @Override public void cursorMoved() { }
        @Override public GuiClient gui() { return gui; }
        @Override public MouseController.Modal modal() { return modalUp ? (x, y, down) -> modal.add((down ? "↓ " : "↑ ") + (int) x + "," + (int) y) : null; }
        @Override public PhoneOutputPointer phoneOutput() { return phone; }
    });

    { mouse.sensitivity = 1; }

    /** 진짜 마우스의 이동 (버튼 없음) */
    private void drag(float dx, float dy) { mouse.captured(false, dx, dy, 0, 0, 0); }

    private void press() { mouse.captured(false, 0, 0, MotionEvent.BUTTON_PRIMARY, 0, 0); }
    private void release() { mouse.captured(false, 0, 0, 0, 0, 0); }
    private void wheel() { mouse.captured(true, 0, 0, 0, 1, 0); }

    /** 모달이 뜨거나 닫힌다: 입력 잡기 module 이 하는 차례 그대로 */
    private void modal(boolean up) {
        mouse.retarget();
        modalUp = up;
        mouse.updateCursor();
    }

    // ================= 누름과 휠은 보이는 자리로 =================
    @Test void 모달에서_옮긴_뒤_움직이지_않고_누르면_보이는_자리에_들어간다() {
        drag(1, 0);
        modal(true);
        drag(700, 300);
        press();
        modal(false);
        release();
        guest.clear();
        press();
        release();
        assertEquals(List.of("move 901,500", "110↓ 901,500", "110↑ 901,500"), guest);
        guest.clear();
        press();
        release();
        assertEquals(List.of("110↓ 901,500", "110↑ 901,500"), guest, "이미 그 자리면 이동을 더 보내지 않는다");
    }

    @Test void 모달에서_옮긴_뒤_휠도_보이는_자리에_들어간다() {
        drag(1, 0);
        modal(true);
        drag(700, 300);
        modal(false);
        guest.clear();
        wheel();
        wheel();
        assertEquals(List.of("move 901,500", "wheel 901,500", "wheel 901,500"), guest);
    }

    @Test void 해상도가_줄어_안으로_들인_커서로_누르면_들인_자리다() {
        drag(1500, 700);
        guest.clear();
        width = 1280;
        height = 720;
        mouse.keepInside(width, height);
        press();
        assertEquals(List.of("move 1279,719", "110↓ 1279,719"), guest);
    }

    @Test void 컴포지터가_새로_떠_자리를_모르면_누르기_전에_알린다() {
        drag(1, 0);
        guest.clear();
        at = null;
        press();
        assertEquals(List.of("move 201,200", "110↓ 201,200"), guest);
    }

    // ================= 둘째 화면(폰) =================
    /** 폰 출력을 모니터 바로 아래에 켜고, 마우스를 모니터 (1000, 1070) 에서 폰의 (600, 10) 으로 넘긴다 */
    private void overPhone() {
        phone.layout(new PhoneOutputLayout(0, 0, 1920, 1080, 400, 1080, 1080, 498, true));
        drag(800, 870);
        drag(0, 20);
        assertTrue(phone.onPhone());
        assertEquals("폰 600,10", at);
        assertFalse(mouse.visible(), "폰 화면이 제 커서를 그린다");
        guest.clear();
    }

    @Test void 폰_위에_있던_마우스도_모달이_뜨면_모니터에_보이고_그_자리로_누른다() {
        overPhone();
        modal(true);
        assertTrue(mouse.visible(), "모달의 버튼을 가리킬 커서");
        drag(-100, -500);
        press();
        assertEquals(List.of("↓ 900,570"), modal);
        assertEquals(List.of(), guest);
        release();
        modal(false);
        assertTrue(mouse.visible(), "커서는 모니터에 옮겨 둔 자리에 남는다");
        press();
        assertEquals(List.of("move 900,570", "110↓ 900,570"), guest, "폰 위의 옛 자리가 아니다");
    }

    @Test void 모달이_떠_있는_동안_움직이지_않았으면_마우스는_폰_위에_그대로다() {
        overPhone();
        modal(true);
        modal(false);
        assertFalse(mouse.visible());
        press();
        wheel();
        assertEquals(List.of("110↓ 폰 600,10", "wheel 폰 600,10"), guest);
    }

    @Test void 명령의_자리는_마우스가_폰_위에_있어도_모니터의_자리다() {
        overPhone();
        assertTrue(mouse.inject(300, 400));
        mouse.press(MotionEvent.BUTTON_PRIMARY, true);
        mouse.press(MotionEvent.BUTTON_PRIMARY, false);
        assertEquals(List.of("move 300,400", "110↓ 300,400", "110↑ 300,400"), guest);
        assertTrue(mouse.visible(), "커서도 모니터로 돌아온다");
        assertFalse(phone.onPhone());
    }

    @Test void 명령의_자리가_폰으로_넘어가기_전_자리와_같아도_모니터를_누른다() {
        overPhone();
        mouse.inject(1000, 1070);
        mouse.press(MotionEvent.BUTTON_PRIMARY, true);
        assertEquals(List.of("move 1000,1070", "110↓ 1000,1070"), guest);
    }

    @Test void 명령의_자리는_모니터_밖으로_나가거나_폰으로_넘어가지_않는다() {
        overPhone();
        mouse.inject(1000, 1200);   // 배치로는 폰 출력 위다
        assertEquals(List.of("move 1000,1079"), guest);
    }

    @Test void 명령의_자리는_감도와_상관없이_그대로다() {
        mouse.sensitivity = 1.7f;
        for (int x = 0; x < 1920; x += 7) {
            mouse.inject(x, 1079 - x % 1080);
            assertEquals(x + "," + (1079 - x % 1080), at);
        }
    }

    @Test void 모니터_화면이_없으면_명령은_옮기지_않고_안_됐다고_답한다() {
        width = height = 1;
        assertFalse(mouse.inject(300, 400));
        assertEquals(List.of(), guest);
        assertEquals(200, mouse.x, 0);
    }

    // ================= 모니터를 뽑고 꽂기 =================
    @Test void 모니터가_없거나_배치되기_전에_움직이면_커서는_그_자리에_있고_데스크탑에도_가지_않는다() {
        drag(300, 400);
        assertEquals(List.of("move 500,600"), guest);
        guest.clear();
        for (int unknown : new int[]{1, 0}) {   // 뽑혔다 · 새 모니터 화면이 배치되기 전
            width = height = unknown;
            drag(5, 5);
        }
        assertEquals(List.of(), guest, "왼쪽 위 끝으로 보내지 않는다");
        assertEquals(500, mouse.x, 0);
        assertEquals(600, mouse.y, 0);
        width = 1920;
        height = 1080;
        drag(1, 1);
        assertEquals(List.of("move 501,601"), guest, "다시 꽂으면 있던 자리에서 이어진다");
    }

    @Test void 데스크탑이_없는_모니터_안내에서도_크기를_모르면_그대로다() {
        MouseController notice = new MouseController(new MouseController.Host() {
            @Override public int viewWidth() { return width; }
            @Override public int viewHeight() { return height; }
            @Override public void cursorMoved() { }
        });
        width = height = 1;
        notice.captured(false, 5, 5, 0, 0, 0);
        assertEquals(200, notice.x, 0);
        assertEquals(200, notice.y, 0);
    }
}
