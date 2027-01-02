package io.github.gjaku1031.pocketop.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.net.Socket;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

@Timeout(30)
class LayoutFeedTest {
    private static final String ONE = "0 0 1920 1080 555 1080 810 374 1", TWO = "0 0 1920 1080 1920 0 810 374 1";

    @Test void 켜져_있는_동안만_듣고_끊기면_다시_돌린다() throws Exception {
        BlockingQueue<String> heard = new LinkedBlockingQueue<>();
        try (SessionGuest guest = new SessionGuest(); LayoutFeed feed = new LayoutFeed(guest.dialer, l -> heard.add(l.line()))) {
            assertTrue(guest.quiet(200), "꽂지 않았는데 돌린다");
            feed.on(true);
            Socket first = guest.opened("[\"/run/pocketop/bin/pocketop-screens\"]");
            SessionGuest.out(first, "pocketop-screens: waiting\n" + ONE + "\n");
            assertEquals(ONE, heard.poll(5, TimeUnit.SECONDS));
            SessionGuest.out(first, TWO + "\n");
            assertEquals(TWO, heard.poll(5, TimeUnit.SECONDS));
            SessionGuest.exit(first, 1);
            Socket again = guest.opened("pocketop-screens");
            feed.on(true);   // 크기를 바꿔 꽂았다: 쉬지 않고 처음부터
            Socket third = guest.opened("pocketop-screens");
            SessionGuest.out(again, ONE + "\n");
            SessionGuest.out(third, TWO + "\n");
            assertEquals(TWO, heard.poll(5, TimeUnit.SECONDS), "끝낸 것의 말을 듣는다");
            feed.on(false);
            SessionGuest.out(third, ONE + "\n");
            assertEquals(null, heard.poll(200, TimeUnit.MILLISECONDS));
            assertTrue(guest.quiet(1500), "뺐는데 다시 돌린다");
        }
    }
}
