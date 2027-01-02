package io.github.gjaku1031.pocketop.gui;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@Timeout(30)
class DesktopSettingTest {
    static DesktopSetting layout(SessionGuest guest) { return new DesktopSetting(guest.dialer, "/run/pocketop/bin/pocketop-keyboard-layout", "--live"); }

    @Test void 배열은_데스크탑이_뜰_때_한_번_넣고_바뀌면_다시_넣는다() throws Exception {
        try (SessionGuest guest = new SessionGuest(); DesktopSetting layout = layout(guest)) {
            layout.set("de");
            assertTrue(guest.quiet(200));
            layout.up(true);
            SessionGuest.exit(guest.opened("\"de\""), 0);
            layout.set("de");
            assertTrue(guest.quiet(300), "같은 배열을 다시 넣는다");
            layout.set("ch:fr");
            SessionGuest.exit(guest.opened("[\"/run/pocketop/bin/pocketop-keyboard-layout\",\"--live\",\"ch:fr\"]"), 1);
            Thread.sleep(200);
            layout.set("ch:fr");
            SessionGuest.exit(guest.opened("ch:fr"), 0);   // 넣지 못한 것은 다음에 다시
            Thread.sleep(200);
            layout.up(false);
            layout.up(true);   // 우분투를 새로 깔았을 수도 있어 다시 넣는다
            SessionGuest.exit(guest.opened("ch:fr"), 0);
        }
    }
}
