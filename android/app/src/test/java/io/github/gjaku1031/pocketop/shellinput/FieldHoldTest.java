package io.github.gjaku1031.pocketop.shellinput;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** 글 창을 여닫고 다른 앱에 다녀오는 동안 키보드가 실제로 가는 곳 (pocketop #155): 쥐는 규칙({@link HoldRule})까지 이어 본다 */
class FieldHoldTest {
    private static final int ALL = InputWire.KEYBOARD | InputWire.MOUSE;
    private final HoldRule rule = new HoldRule();

    private FieldHold open(Object field) { return new FieldHold(up -> rule.typing(field, up)); }

    @Test void 글_창은_앞에_있는_동안만_키보드를_폰에_둔다() {
        rule.wanted(ALL);
        FieldHold f = open("칸");
        assertEquals(0, rule.kinds(), "뜨기 전부터 놓는다");
        f.onWindowFocusChanged(true);
        assertEquals(0, rule.kinds());
        f.onWindowFocusChanged(false);
        assertEquals(ALL, rule.kinds(), "창을 둔 채 다른 앱으로 갔다");
        f.onWindowFocusChanged(true);
        assertEquals(0, rule.kinds());
        f.closed();
        assertEquals(ALL, rule.kinds());
        f.onWindowFocusChanged(true);
        assertEquals(ALL, rule.kinds(), "닫힌 뒤에 온 알림으로 다시 잡으면 돌아올 길이 없다");
    }

    @Test void 포커스를_얻기_전에_닫혀도_돌려준다() {
        rule.wanted(ALL);
        open("칸").closed();
        assertEquals(ALL, rule.kinds());
    }

    @Test void 글_창_위에_비밀값_창이_뜨면_둘_다_끝나야_돌려준다() {
        rule.wanted(ALL);
        FieldHold f = open("칸");
        rule.typing("비밀값 창", true);
        f.onWindowFocusChanged(false);
        assertEquals(0, rule.kinds());
        f.onWindowFocusChanged(true);
        rule.typing("비밀값 창", false);
        assertEquals(0, rule.kinds());
        f.closed();
        assertEquals(ALL, rule.kinds());
    }
}
