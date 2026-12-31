package io.github.gjaku1031.pocketop.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.relay.RelayDialer;
import io.github.gjaku1031.pocketop.relay.TcpLink;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** 게스트의 소리를 받는 쪽: relay 와 pocketop-sound 노릇을 하는 서버에 붙여 본다 */
@Timeout(30)
class DesktopSoundTest implements DesktopSound.Speaker {
    private ServerSocket guest;
    private DesktopSound sound;
    /** 낸 표본들. 새로 떴다는 말은 NaN */
    private final BlockingQueue<Float> heard = new LinkedBlockingQueue<>();

    @BeforeEach void open() throws IOException {
        guest = new ServerSocket(0, 5, InetAddress.getLoopbackAddress());
        RelayDialer d = port -> TcpLink.dialer(guest.getInetAddress().getHostAddress(), guest.getLocalPort() - (port - 7000)).dial(port);
        sound = new DesktopSound(d, this);
    }

    @AfterEach void close() throws IOException {
        sound.close();
        guest.close();
    }

    @Override public void play(float[] samples, int n) { for (int i = 0; i < n; i++) heard.add(samples[i]); }
    @Override public int pending() { return 2000; }
    @Override public void fresh() { heard.add(Float.NaN); }

    private Socket accept(String run) throws IOException {
        Socket s = guest.accept();
        StringBuilder head = new StringBuilder();
        for (int b; (b = s.getInputStream().read()) != '\n'; ) head.append((char) b);
        assertTrue(head.toString().contains("pocketop-sound.sock"), head.toString());
        s.getOutputStream().write(("{\"ok\":true}\nrun " + run + "\n").getBytes(StandardCharsets.UTF_8));
        return s;
    }

    private float next() throws InterruptedException {
        Float f = heard.poll(10, TimeUnit.SECONDS);
        if (f == null) throw new AssertionError("소리가 나지 않았다");
        return f;
    }

    private static byte[] frames(int from, int n) {
        ByteBuffer b = ByteBuffer.allocate(n * 8).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = from; i < from + n; i++) b.putFloat(i).putFloat(-i);
        return b.array();
    }

    @Test void 토막나서_와도_왼쪽과_오른쪽이_바뀌지_않는다() throws Exception {
        sound.up(true);
        try (Socket s = accept("a")) {
            s.setTcpNoDelay(true);
            OutputStream out = s.getOutputStream();
            byte[] b = frames(1, 500);
            for (int at = 0, n = 1; at < b.length; at += n, n = n % 61 + 7) out.write(b, at, Math.min(n, b.length - at));
            assertEquals(Float.NaN, next());
            for (int i = 1; i <= 500; i++) {
                assertEquals(i, next());
                assertEquals(-i, next());
            }
        }
    }

    @Test void 끊기면_다시_붙고_소리_서버가_새로_떴을_때만_음량을_잊는다() throws Exception {
        sound.up(true);
        accept("a").close();
        assertEquals(Float.NaN, next());
        try (Socket s = accept("a")) {
            s.getOutputStream().write(frames(7, 1));
            assertEquals(7, next());
            assertEquals(-7, next());
        }
        try (Socket s = accept("b")) { assertEquals(Float.NaN, next()); }
    }

    @Test void 데스크탑이_내려가면_끊고_다시_뜨면_붙는다() throws Exception {
        sound.up(true);
        try (Socket s = accept("a")) {
            sound.up(false);
            assertEquals(-1, s.getInputStream().read());
        }
        guest.setSoTimeout(1500);
        try (Socket s = guest.accept()) {
            throw new AssertionError("꺼진 데스크탑에 걸었다");
        } catch (java.net.SocketTimeoutException expected) {
            // 걸지 않는다
        }
        guest.setSoTimeout(0);
        sound.up(true);
        accept("a").close();
    }
}
