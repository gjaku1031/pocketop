package io.github.gjaku1031.pocketop.shellinput;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.connectrace.DoorAuth;
import io.github.gjaku1031.pocketop.connectrace.TestDoorKeys;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * 입력 문에 붙은 연결 (ADR-0037): 진짜 루프백 소켓에 붙어 서로 확인하고, 받은 덩이와 끊김을 한 스레드에 차례대로 넘기는지.
 * 문 쪽은 상주가 쓰는 것과 같은 확인({@link InputDoor#admit})을 한다. 메인 스레드는 스레드 하나짜리 executor 다
 */
class InputLinkTest {
    private static final TestDoorKeys KEYS = TestDoorKeys.make();
    private static final int WAIT_S = 5;

    private final ExecutorService main = Executors.newSingleThreadExecutor();
    /** 연결이 알린 일을 순서대로 (메인 스레드에서 적는다) */
    private final BlockingQueue<String> seen = new LinkedBlockingQueue<>();
    private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    private volatile String thread;
    private ServerSocket door;
    private Socket peer;

    private final InputLink.Events events = new InputLink.Events() {
        @Override public void attached(InputLink link) { note("attached"); }
        @Override public void bytes(InputLink link, byte[] b, int n, long rxNs) {
            synchronized (bytes) { bytes.write(b, 0, n); }
            assertTrue(rxNs > 0);
            note("bytes");
        }
        @Override public void drained(InputLink link) { note("drained"); }
        @Override public void closed(InputLink link, String why, Exception cause) { note("closed"); }
    };

    private void note(String what) {
        thread = Thread.currentThread().getName();
        seen.add(what);
    }

    @AfterEach void close() throws IOException {
        main.shutdownNow();
        if (peer != null) peer.close();
        if (door != null) door.close();
    }

    private String next() throws InterruptedException {
        String s = seen.poll(WAIT_S, TimeUnit.SECONDS);
        assertNotNull(s, "기다린 일이 오지 않음");
        return s;
    }

    /** 다음 일 가운데 bytes·drained 가 아닌 첫 것 */
    private String nextBesidesBytes() throws InterruptedException {
        String s = next();
        while (s.equals("bytes") || s.equals("drained")) s = next();
        return s;
    }

    private InputLink link(TestDoorKeys keys) throws IOException {
        door = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
        int port = door.getLocalPort();
        return new InputLink(() -> port, keys.app(), main, events, () -> { });
    }

    /** 문 쪽: 붙은 것을 받아 확인한다. 됐으면 null */
    private DoorAuth.Refusal admit() throws IOException {
        peer = door.accept();
        peer.setSoTimeout(WAIT_S * 1000);
        return InputDoor.admit(peer.getInputStream(), peer.getOutputStream(), KEYS.door(), door.getLocalPort());
    }

    @Test void 붙어_서로_확인하면_알리고_받은_것을_메인에_넘긴다() throws Exception {
        String mainThread = main.submit(() -> Thread.currentThread().getName()).get();
        InputLink l = link(KEYS);
        l.start();
        assertNull(admit());
        assertEquals("attached", next());
        assertEquals(mainThread, thread, "일은 메인 스레드에서 온다");
        InputWire.Out o = new InputWire.Out();
        o.state(InputWire.HOLDING, 2, 2, 0);
        o.event(0, InputWire.EV_KEY, 30, 1, 5);
        peer.getOutputStream().write(o.bytes(), 0, o.length());
        peer.getOutputStream().flush();
        // 덩이가 나뉘어 올 수 있다: 다 올 때까지 받는다
        for (int got = 0; got < o.length(); ) {
            assertEquals("bytes", next());
            assertEquals("drained", next(), "와 있던 덩이를 다 넘기면 알린다");
            synchronized (bytes) { got = bytes.size(); }
        }
        byte[] want = java.util.Arrays.copyOf(o.bytes(), o.length());
        synchronized (bytes) { assertEquals(java.util.Arrays.toString(want), java.util.Arrays.toString(bytes.toByteArray())); }
        l.close();
    }

    @Test void 보낸_말은_차례대로_문에_닿는다() throws Exception {
        InputLink l = link(KEYS);
        l.start();
        assertNull(admit());
        assertEquals("attached", next());
        l.send(new byte[]{InputWire.HOLD, 3});
        l.send(new byte[]{InputWire.ALIVE});
        l.send(new byte[]{InputWire.RELEASE});
        InputStream in = peer.getInputStream();
        byte[] got = new byte[4];
        for (int n = 0; n < got.length; ) n += in.read(got, n, got.length - n);
        assertEquals("[71, 3, 65, 82]", java.util.Arrays.toString(got));
        l.close();
    }

    @Test void 상주가_끊으면_받은_것을_넘긴_뒤에_끊겼다고_한_번_알린다() throws Exception {
        InputLink l = link(KEYS);
        l.start();
        assertNull(admit());
        assertEquals("attached", next());
        InputWire.Out o = new InputWire.Out();
        o.state(InputWire.IDLE, 0, 0, 0);
        peer.getOutputStream().write(o.bytes(), 0, o.length());
        peer.close();
        assertEquals("bytes", next());
        assertEquals("closed", nextBesidesBytes(), "끊기기 전에 받은 덩이가 먼저다");
        l.send(new byte[]{InputWire.ALIVE});   // 끊긴 뒤의 말은 버린다 (예외 없이)
        assertNull(seen.poll(200, TimeUnit.MILLISECONDS), "끊김은 한 번만 알린다");
    }

    @Test void 앱의_키가_아니면_붙지_못하고_끊겼다고_알린다() throws Exception {
        InputLink l = link(TestDoorKeys.make());
        l.start();
        assertEquals(DoorAuth.Refusal.PROOF, admit());
        peer.close();
        assertEquals("closed", next(), "붙었다고 알리지 않는다");
        assertNull(seen.poll(200, TimeUnit.MILLISECONDS));
    }

    @Test void 문의_포트를_모르면_바로_끊겼다고_알린다() throws Exception {
        InputLink l = new InputLink(() -> -1, KEYS.app(), main, events, () -> { });
        l.start();
        assertEquals("closed", next());
    }

    @Test void 문이_없으면_끊겼다고_알린다() throws Exception {
        InputLink l = link(KEYS);
        door.close();
        l.start();
        assertEquals("closed", next());
    }

    @Test void 주인이_닫은_뒤에는_아무것도_알리지_않는다() throws Exception {
        InputLink l = link(KEYS);
        l.start();
        assertNull(admit());
        assertEquals("attached", next());
        l.close();
        assertEquals(-1, peer.getInputStream().read(), "소켓이 닫혔다");
        assertNull(seen.poll(300, TimeUnit.MILLISECONDS), "다시 붙는 것은 주인이 정한다: 옛 연결의 일이 새 연결에 섞이지 않게");
    }
}
