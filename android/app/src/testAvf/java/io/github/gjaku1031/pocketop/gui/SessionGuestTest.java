package io.github.gjaku1031.pocketop.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.relay.Relay;
import io.github.gjaku1031.pocketop.relay.RelayLink;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/** 시험의 게스트는 앱이 건 것만 받는다 */
@Timeout(30)
class SessionGuestTest {
    @Test void 낯선_연결은_버리고_앱이_건_것을_받는다() throws Exception {
        try (SessionGuest guest = new SessionGuest(); Socket silent = new Socket(InetAddress.getLoopbackAddress(), guest.port())) {
            new Socket(InetAddress.getLoopbackAddress(), guest.port()).close();
            try (RelayLink app = guest.dialer.dial(Relay.OPEN)) {
                app.output().write("{\"a\":1}\n".getBytes(StandardCharsets.UTF_8));
                assertEquals("{\"a\":1}", guest.opened().head());
            }
            assertEquals(-1, silent.getInputStream().read());
        }
    }

    @Test void 낯선_연결은_앱이_건_것으로_세지_않지만_말없이_끊은_앱은_센다() throws Exception {
        try (SessionGuest guest = new SessionGuest()) {
            new Socket(InetAddress.getLoopbackAddress(), guest.port()).close();
            assertTrue(guest.quiet(200));
            guest.dialer.dial(Relay.OPEN).close();
            assertFalse(guest.quiet(5000));
        }
    }
}
