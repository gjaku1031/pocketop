package io.github.gjaku1031.pocketop.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.List;

/** 누름과 꾹 눌러 끌기 (#27): 끄는 중에는 눌림이 실행되지 않는다 */
class TileTouchTest {
    private final TileTouch t = new TileTouch();

    private void nothing(TileTouch.End e) {
        assertNull(e.press());
        assertNull(e.drop());
    }

    @Test void 짧게_누르고_떼면_누름() {
        t.down(0, "ubuntu");
        assertEquals("ubuntu", t.pressed());
        assertEquals("ubuntu", t.up("ubuntu").press());
        nothing(t.up("ubuntu"));
    }

    @Test void 들기_전에_타일을_벗어나면_누름도_들기도_없다() {
        t.down(0, "ubuntu");
        assertFalse(t.over("ubuntu"));
        assertTrue(t.over(null));
        assertFalse(t.lift());
        nothing(t.up("ubuntu"));
    }

    @Test void 든_뒤에는_제자리에서_떼도_눌리지_않는다() {
        t.down(0, "pocketopquit");
        assertTrue(t.lift());
        assertNull(t.pressed());
        assertFalse(t.over("ubuntu"), "끄는 중에는 다른 타일 위를 지나도 그대로 든다");
        TileTouch.End e = t.up("pocketopquit");
        assertNull(e.press());
        assertEquals("pocketopquit", e.drop());
        assertNull(t.lifted());
    }

    @Test void 빈칸은_눌리지도_들리지도_않는다() {
        t.down(0, null);
        assertFalse(t.lift());
        nothing(t.up(null));
    }

    @Test void 그만두면_놓지_않는다() {
        t.down(0, "ubuntu");
        t.lift();
        t.cancel();
        assertEquals(-1, t.finger());
        nothing(t.up("ubuntu"));
    }

    @Test void 누르는_사이에_타일이_바뀌면_다른_타일이_눌리지_않는다() {
        t.down(0, "ubuntu");
        t.tiles(List.of("ubuntu", "settings"));
        nothing(t.up("settings"));
        t.down(0, "ubuntu");
        t.lift();
        t.tiles(List.of("settings"));
        assertNull(t.lifted(), "들고 있던 타일이 사라졌다");
        nothing(t.up("settings"));
    }
}
