package io.github.gjaku1031.pocketop.gui;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@Timeout(30)
class MonitorScaleTest {
    @Test void 모니터는_데스크탑이_뜬_뒤에_알리고_바뀌면_다시_알린다() throws Exception {
        try (SessionGuest guest = new SessionGuest(); MonitorScale scale = new MonitorScale(guest.dialer)) {
            scale.monitor(1920, 1080, 96);
            assertTrue(guest.quiet(200));
            scale.up(true);
            SessionGuest.exit(guest.opened("[\"/run/pocketop/bin/pocketop-screens\",\"monitor\",\"1920\",\"1080\",\"96\"]"), 0);
            scale.monitor(1920, 1080, 96);
            assertTrue(guest.quiet(300), "같은 모니터를 다시 알린다");
            scale.monitor(2560, 1600, 168);
            SessionGuest.exit(guest.opened("\"2560\",\"1600\",\"168\""), 1);
            Thread.sleep(200);
            scale.up(false);
            scale.up(true);   // 맞추지 못한 것은 데스크탑이 다시 뜰 때 또 한다
            SessionGuest.exit(guest.opened("\"168\""), 0);
        }
    }
}
