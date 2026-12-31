package io.github.gjaku1031.pocketop.only;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.gjaku1031.pocketop.appstop.DesktopOnly.Look;
import io.github.gjaku1031.pocketop.text.TestTexts;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Set;

/** {@code only status} 의 글: 개발자 옵션 없이 답하므로 앱의 이름이 나가면 안 된다 */
class OnlyStatusTest {
    @BeforeEach void english() { TestTexts.use("en"); }

    @Test void 켜져_있으면_이름_없이_수만_말한다() {
        OnlyMode.View v = new OnlyMode.View(OnlyMode.Phase.ON, 7, 1000, 1500, Set.of("com.example.a", "com.example.b"), Set.of("com.example.c"), Set.of("com.example.d"), Set.of(), null);
        assertEquals("Desktop-only mode is on\nOther apps off\nTimes apps were turned off: 7\nAvailable memory: 1000 MB before, 1500 MB now\n"
                + "Apps kept from running in the background: 2\nApps left on because they keep coming back: 1\nApps in use, turned off when finished: 1\nApps chosen to stay on: 3",
                OnlyStatus.text(new Look(true, "Other apps off"), v, 3));
    }

    @Test void 꺼져_있어도_되돌리지_못한_것이_있으면_수로_말한다() {
        OnlyMode.View v = new OnlyMode.View(OnlyMode.Phase.OFF, 0, 0, 0, Set.of(), Set.of(), Set.of(), Set.of("com.example.a"), null);
        assertEquals("Desktop-only mode is off\nApps still restricted: 1", OnlyStatus.text(new Look(false, "Apps still restricted: 1"), v, 0));
    }

    @Test void 없는_것은_줄을_내지_않는다() { assertEquals("Desktop-only mode is off", OnlyStatus.text(new Look(false, null), OnlyMode.View.OFF, 0)); }
}
