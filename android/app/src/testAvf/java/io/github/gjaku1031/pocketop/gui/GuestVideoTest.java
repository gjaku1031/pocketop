package io.github.gjaku1031.pocketop.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.gjaku1031.pocketop.relay.RelayDialer;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;

@Timeout(30)
class GuestVideoTest {
    private static FutureTask<String> later(Callable<String> work) {
        FutureTask<String> t = new FutureTask<>(work);
        new Thread(t, "settle").start();
        return t;
    }

    /** 프로그램이 글을 내고 끝났다 */
    private static void says(Socket s, String text, int code) throws IOException {
        byte[] b = text.getBytes(StandardCharsets.UTF_8);
        s.getOutputStream().write(ByteBuffer.allocate(5 + b.length).order(ByteOrder.LITTLE_ENDIAN).put((byte) 1).putInt(b.length).put(b).array());
        SessionGuest.exit(s, code);
    }

    @Test void 칩이_푸는_코덱을_알리고_데스크탑이_쓰는_것을_답으로_받는다() throws Exception {
        try (SessionGuest guest = new SessionGuest()) {
            FutureTask<String> on = later(new GuestVideo(guest.dialer, () -> List.of("h264", "av1"))::settle);
            says(guest.opened("[\"/run/pocketop/bin/pocketop-video\",\"h264\",\"av1\"]"), "h264 av1\n", 0);
            assertEquals("h264 av1", on.get());
        }
    }

    @Test void 만드는_것은_고른_때에만_끝에_붙고_푸는_것이_없으면_붙지_않는다() {
        assertEquals(List.of("h264", "av1"), GuestVideo.words(List.of("h264", "av1"), false));
        assertEquals(List.of("h264", "av1", "encode"), GuestVideo.words(List.of("h264", "av1"), true));
        assertEquals(List.of(), GuestVideo.words(List.of(), true));
    }

    @Test void 꺼져_있어도_부른다_전에_놓은_것을_지우게() throws Exception {
        try (SessionGuest guest = new SessionGuest()) {
            FutureTask<String> off = later(new GuestVideo(guest.dialer, List::of)::settle);
            says(guest.opened("[\"/run/pocketop/bin/pocketop-video\"]"), "\n", 0);
            assertEquals("", off.get());
        }
    }

    @Test void 프로그램이_못하면_모르는_것이고_우분투에_붙지_못하면_세션과_함께_다시_한다() throws Exception {
        try (SessionGuest guest = new SessionGuest()) {
            FutureTask<String> bad = later(new GuestVideo(guest.dialer, () -> List.of("h264"))::settle);
            says(guest.opened("pocketop-video"), "gzip: no space\n", 1);
            assertNull(bad.get());
        }
        RelayDialer away = port -> { throw new IOException("아직"); };
        assertThrows(IOException.class, () -> new GuestVideo(away, List::of).settle());
    }
}
