package io.github.gjaku1031.pocketop.screen.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** 설정 검색 칸이 키보드를 받는 때: 칸의 포커스와 창 포커스가 둘 다 있을 때만 (FieldHold 와 같은 규칙) */
class FieldFocusTest {
    private final List<Boolean> told = new ArrayList<>();
    private final FieldFocus focus = new FieldFocus(told::add);

    @Test void 칸에_포커스를_둔_채_다른_앱으로_가면_놓고_돌아오면_이어_받는다() {
        focus.view(true, true);
        assertEquals(List.of(true), told);
        focus.window(false);   // 홈·최근 앱으로 다른 앱: 안드로이드는 칸의 포커스를 그대로 둔다
        assertEquals(List.of(true, false), told, "다른 앱이 앞인 동안 키보드는 모니터의 것");
        assertFalse(focus.typing());
        focus.window(true);
        assertEquals(List.of(true, false, true), told, "돌아오면 칸이 다시 받는다");
    }

    @Test void 창이_포커스가_없을_때_얻은_칸의_포커스는_받지_않는다() {
        focus.view(true, false);
        assertEquals(List.of(), told);
        focus.window(true);
        assertEquals(List.of(true), told);
    }

    @Test void 바뀔_때만_알리고_떨어지면_놓는다() {
        focus.view(true, true);
        focus.view(true, true);
        focus.window(true);
        assertEquals(List.of(true), told);
        focus.gone();
        focus.gone();
        assertEquals(List.of(true, false), told);
        focus.window(true);
        assertEquals(List.of(true, false), told, "떨어진 칸은 창 포커스로 다시 받지 않는다");
    }

    @Test void 칸이_포커스를_잃으면_놓는다() {
        focus.view(true, true);
        focus.view(false, true);
        assertEquals(List.of(true, false), told);
    }
}
