package io.github.gjaku1031.pocketop.settings;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

/** 앱에서 뺀 위젯(오른쪽 칸과 바탕의 패널 목록, 0.5.4)은 저장된 배치에서도 지운다 */
class RetiredWidgetsTest {
    @Test void 패널_목록을_켜_둔_배치는_그것만_빠진다() {
        assertEquals("pocketop/clock,pocketop/battery,pocketop/usage", PocketopSettings.retiredDropped("pocketop/clock,pocketop/battery,pocketop/usage,pocketop/panes"));
        assertEquals("pocketop/clock,-example.a/one", PocketopSettings.retiredDropped("pocketop/clock,-pocketop/panes,-example.a/one"));
        assertEquals("pocketop/clock,-pocketop/desk-usage", PocketopSettings.retiredDropped("pocketop/clock,pocketop/desk-panes,-pocketop/desk-usage"));
    }

    @Test void 고칠_것이_없으면_적지_않는다() {
        assertNull(PocketopSettings.retiredDropped("pocketop/clock,pocketop/battery,pocketop/desk-usage"));
        assertNull(PocketopSettings.retiredDropped(""));
        assertNull(PocketopSettings.retiredDropped(null));
        assertNull(PocketopSettings.retiredDropped("깨진 글"), "꼴이 틀린 글은 읽는 쪽이 처음 배치로 본다");
    }
}
