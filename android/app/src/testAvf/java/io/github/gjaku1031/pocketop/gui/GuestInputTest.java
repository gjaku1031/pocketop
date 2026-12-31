package io.github.gjaku1031.pocketop.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.relay.InputRecord;
import io.github.gjaku1031.pocketop.relay.RelayDialer;
import io.github.gjaku1031.pocketop.relay.TcpLink;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.DataInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

@Timeout(30)
class GuestInputTest {
    private final ServerSocket guest = listen();
    private GuestInput input;

    private static ServerSocket listen() {
        try {
            return new ServerSocket(0, 5, InetAddress.getLoopbackAddress());
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    @AfterEach void close() throws IOException {
        input.close();
        guest.close();
    }

    private GuestInput input() {
        // 어느 포트로 걸든 이 서버다: 걸 때마다 포트 0번 자리를 맞춘다
        RelayDialer d = port -> TcpLink.dialer(guest.getInetAddress().getHostAddress(), guest.getLocalPort() - (port - 7000)).dial(port);
        return input = new GuestInput(d);
    }

    /** 게스트가 붙은 앱을 받아 첫 기록을 보낸다 */
    private Socket accept() throws IOException {
        Socket s = guest.accept();
        byte[] hello = new byte[InputRecord.SIZE];
        InputRecord.put(hello, 0, InputRecord.PING, 0, InputRecord.FORMAT, 0, 0);
        s.getOutputStream().write(hello);
        return s;
    }

    /** 다음 묶음 하나: "op code x y", 여럿이면 " | " */
    private static String batch(Socket s) throws IOException {
        DataInputStream in = new DataInputStream(s.getInputStream());
        List<String> got = new ArrayList<>();
        while (true) {
            byte[] b = in.readNBytes(InputRecord.SIZE);
            assertEquals(InputRecord.SIZE, b.length);
            if (b[0] == InputRecord.SYN) return String.join(" | ", got);
            if (b[0] == InputRecord.PING) {
                s.getOutputStream().write(b);
                continue;
            }
            got.add(b[0] + " " + (b[2] & 255 | (b[3] & 255) << 8) + " " + le(b, 4) + " " + le(b, 8));
        }
    }

    private static int le(byte[] b, int at) { return b[at] & 255 | (b[at + 1] & 255) << 8 | (b[at + 2] & 255) << 16 | b[at + 3] << 24; }

    /** 붙은 것은 보내는 스레드만 안다: 버리지 않을 때까지 같은 키를 되풀이한다 */
    private Socket linked() throws IOException {
        Socket s = accept();
        s.setSoTimeout(20);
        for (int i = 0; i < 500; i++) {
            input.key(1, 0);
            try {
                assertEquals("1 1 0 0", batch(s));
                s.setSoTimeout(5000);
                return s;
            } catch (java.net.SocketTimeoutException e) {
                // 아직 붙지 않았다
            }
        }
        throw new AssertionError("입력이 붙지 않음");
    }

    @Test void 버튼_휠_키가_규약의_꼴로_하나씩_간다() throws IOException {
        input().machine(true);
        input.fit(new ScreenFit(1920, 1080, 1920, 1080));
        try (Socket s = linked()) {
            input.move(0, 0);
            input.button(0x110, 1);
            input.button(0x110, 0);
            input.axis(120, 0);
            input.axis(-40, 240);
            input.key(30, 1);
            input.release();
            assertEquals("2 0 17 30", batch(s));
            assertEquals("3 272 1 0", batch(s));
            assertEquals("3 272 0 0", batch(s));
            assertEquals("4 0 0 -120", batch(s));   // 앱은 아래가 +, 게스트는 위가 +
            assertEquals("4 0 240 40", batch(s));
            assertEquals("1 30 1 0", batch(s));
            assertEquals("7 0 0 0", batch(s));
        }
    }

    @Test void 밀린_움직임은_마지막_자리만_가고_버튼을_앞지르지_않는다() throws IOException {
        input().machine(true);
        input.fit(new ScreenFit(65536, 65536, 65536, 65536));
        try (Socket s = linked()) {
            synchronized (input) {   // 보내는 스레드가 가져가지 못하게
                for (int i = 1; i <= 100; i++) input.move(i, i);
                input.button(0x110, 1);
                for (int i = 101; i <= 200; i++) input.move(i, i);
            }
            assertEquals("2 0 100 100", batch(s));
            assertEquals("3 272 1 0", batch(s));
            assertEquals("2 0 200 200", batch(s));
        }
    }

    @Test void 줄이_차면_모두_버리고_눌린_것을_뗀다() throws IOException {
        input().machine(true);
        input.fit(new ScreenFit(65536, 65536, 65536, 65536));
        try (Socket s = linked()) {
            synchronized (input) {
                input.move(7, 8);
                for (int i = 0; i < GuestInput.LIMIT; i++) input.key(30, 1);
                input.key(31, 1);
            }
            assertEquals("7 0 0 0", batch(s));
            assertEquals("2 0 7 8", batch(s));
            assertEquals("1 30 1 0", batch(s));
            assertEquals("1 31 1 0", batch(s));
        }
    }

    @Test void 붙기_전과_끊긴_동안의_입력은_버리고_다시_붙으면_마우스의_자리부터_알린다() throws IOException {
        input();
        input.fit(new ScreenFit(65536, 65536, 65536, 65536));
        input.key(30, 1);
        input.move(5, 6);
        input.machine(true);
        Socket first = accept();
        first.setSoTimeout(5000);
        assertEquals("2 0 5 6", batch(first));
        first.close();   // relay 만 다시 떴다. 앱은 보내는 것이 없어도 안다
        try (Socket again = accept()) {
            again.setSoTimeout(5000);
            assertEquals("2 0 5 6", batch(again));
            input.key(30, 1);
            assertEquals("1 30 1 0", batch(again), "다시 붙은 뒤의 첫 키가 사라졌다");
        }
    }

    @Test void 줄에_넣은_일은_앞의_것을_보낸_뒤에_하고_뒤의_것은_그_일을_기다린다() throws Exception {
        input().machine(true);
        input.fit(new ScreenFit(65536, 65536, 65536, 65536));
        try (Socket s = linked()) {
            CountDownLatch began = new CountDownLatch(1), end = new CountDownLatch(1);
            List<String> order = new CopyOnWriteArrayList<>();
            synchronized (input) {
                input.key(30, 1);
                input.after(() -> {
                    order.add("a");
                    began.countDown();
                    try { end.await(); } catch (InterruptedException e) { throw new AssertionError(e); }
                });
                input.after(() -> order.add("b"));
                input.move(1, 1);
                input.key(31, 1);
            }
            assertEquals("1 30 1 0", batch(s));
            byte[] ping = s.getInputStream().readNBytes(InputRecord.SIZE);
            assertEquals(InputRecord.PING, ping[0]);
            assertFalse(began.await(200, TimeUnit.MILLISECONDS), "게스트가 키를 넣었다고 답하기 전에 했다");
            s.getOutputStream().write(ping);
            assertTrue(began.await(5, TimeUnit.SECONDS));
            s.setSoTimeout(100);
            assertThrows(java.net.SocketTimeoutException.class, () -> batch(s));
            input.move(9, 9);   // 기다리는 동안의 움직임은 키를 앞지르지 않고 하나로 준다
            input.move(8, 8);
            end.countDown();
            s.setSoTimeout(5000);
            assertEquals("2 0 1 1", batch(s));
            assertEquals("1 31 1 0", batch(s));
            assertEquals("2 0 8 8", batch(s));
            assertEquals(List.of("a", "b"), order);
        }
    }

    @Test void 뗌은_누름_뒤의_막힌_일을_앞지르고_수식키의_뗌은_차례를_지킨다() throws Exception {
        input().machine(true);
        try (Socket s = linked()) {
            input.key(57, 1);
            input.key(42, 1);
            assertEquals("1 57 1 0", batch(s));
            assertEquals("1 42 1 0", batch(s));
            CountDownLatch end = new CountDownLatch(1);
            Runnable stuck = () -> {
                try { end.await(); } catch (InterruptedException e) { throw new AssertionError(e); }
            };
            input.after(stuck);
            input.key(42, 0);
            input.key(57, 0);
            assertEquals("1 57 0 0", batch(s), "뗌이 밀려 프로그램이 빈칸을 되풀이한다");
            // 누름도 아직 줄에 있으면 그 바로 뒤에
            input.key(57, 1);
            input.key(31, 1);
            input.after(() -> { });
            input.key(30, 1);
            input.key(57, 0);
            input.key(30, 0);
            input.key(57, 1);
            input.key(57, 0);
            s.setSoTimeout(100);
            assertThrows(java.net.SocketTimeoutException.class, () -> batch(s));
            end.countDown();
            s.setSoTimeout(5000);
            for (String want : new String[] {"42 0", "57 1", "31 1", "57 0", "30 1", "30 0", "57 1", "57 0"}) assertEquals("1 " + want + " 0", batch(s));
        }
    }

    @Test void 수식키만_눌렀으면_글자가_답을_기다리지_않는다() throws Exception {
        input().machine(true);
        try (Socket s = linked()) {
            CountDownLatch ran = new CountDownLatch(1);
            input.key(42, 1);
            input.after(ran::countDown);
            assertTrue(ran.await(5, TimeUnit.SECONDS));   // 게스트는 읽지도 답하지도 않았다
        }
    }

    @Test void 붙기_전에_넣은_일은_하지_않는다() throws Exception {
        input();
        boolean[] ran = {false};
        input.after(() -> ran[0] = true);
        input.machine(true);
        linked().close();
        assertFalse(ran[0]);
    }

    @Test void 가상_머신이_꺼지면_놓고_켜지면_다시_붙는다() throws IOException {
        input().machine(true);
        input.fit(new ScreenFit(100, 100, 100, 100));
        try (Socket s = linked()) {
            input.machine(false);
            assertEquals(-1, s.getInputStream().read());
        }
        input.machine(true);
        linked().close();
    }
}
