package io.github.gjaku1031.pocketop.input;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.gjaku1031.pocketop.gui.GuiClient;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** 보이는 커서의 자리와 데스크탑이 누름·휠을 받는 자리가 같다: 모니터를 뽑고 꽂기, 모니터 모달, 둘째 화면(폰) */
class MouseSpotTest {
    /** 데스크탑(컴포지터)이 받은 것 */
    final List<String> guest = new ArrayList<>();
    int width = 1920, height = 1080;

    final GuiClient gui = new GuiClient(null) {
        @Override public boolean move(int x, int y) { return guest.add("move " + x + "," + y); }
    };

    final MouseController mouse = new MouseController(new MouseController.Host() {
        @Override public int viewWidth() { return width; }
        @Override public int viewHeight() { return height; }
        @Override public void cursorMoved() { }
        @Override public GuiClient gui() { return gui; }
    });

    { mouse.sensitivity = 1; }

    /** 진짜 마우스의 이동 (버튼 없음) */
    private void drag(float dx, float dy) { mouse.captured(false, dx, dy, 0, 0, 0); }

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
