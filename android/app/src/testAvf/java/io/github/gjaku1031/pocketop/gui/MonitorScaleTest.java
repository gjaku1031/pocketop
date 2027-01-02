package io.github.gjaku1031.pocketop.gui;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.net.Socket;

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

    @Test void 맞추는_사이_또_바뀌면_앞의_것을_끝내고_새것에_맞춘다() throws Exception {
        try (SessionGuest guest = new SessionGuest(); MonitorScale scale = new MonitorScale(guest.dialer)) {
            scale.up(true);
            scale.monitor(1920, 1200, 168);
            Socket old = guest.opened("\"1920\",\"1200\",\"168\"");
            scale.monitor(1920, 1200, 168);
            Thread.sleep(200);
            assertEquals(0, old.getInputStream().available(), "같은 모니터인데 끝냈다");
            scale.monitor(2560, 1600, 168);
            byte[] sigterm = {4, 2, 0, 0, 0, 15, 1};
            assertArrayEquals(sigterm, old.getInputStream().readNBytes(sigterm.length));
            SessionGuest.exit(old, 1);
            SessionGuest.exit(guest.opened("\"2560\",\"1600\",\"168\""), 0);
            assertTrue(guest.quiet(300), "지나간 모니터를 다시 알린다");
        }
    }
}
