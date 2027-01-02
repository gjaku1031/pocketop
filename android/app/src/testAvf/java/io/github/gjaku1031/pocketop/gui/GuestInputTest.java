package io.github.gjaku1031.pocketop.gui;

import static io.github.gjaku1031.pocketop.gui.DesktopCodes.T_AXIS;
import static io.github.gjaku1031.pocketop.gui.DesktopCodes.T_BUTTON;
import static io.github.gjaku1031.pocketop.gui.DesktopCodes.T_KEY;
import static io.github.gjaku1031.pocketop.gui.DesktopCodes.T_MOVE;
import static io.github.gjaku1031.pocketop.gui.DesktopCodes.T_PHONE_DOWN;
import static io.github.gjaku1031.pocketop.gui.DesktopCodes.T_PHONE_MOVE;
import static io.github.gjaku1031.pocketop.gui.DesktopCodes.T_PHONE_UP;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.phoneoutput.PhoneOutputLayout;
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
            input.input(T_KEY, 1, 0);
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
            input.input(T_MOVE, 0, 0);
            input.input(T_BUTTON, 0x110, 1);
            input.input(T_BUTTON, 0x110, 0);
            input.input(T_AXIS, 120, 0);
            input.input(T_AXIS, -40, 240);
            input.input(T_KEY, 30, 1);
            assertEquals("2 0 17 30", batch(s));
            assertEquals("3 272 1 0", batch(s));
            assertEquals("3 272 0 0", batch(s));
            assertEquals("4 0 0 -120", batch(s));   // 앱은 아래가 +, 게스트는 위가 +
            assertEquals("4 0 240 40", batch(s));
            assertEquals("1 30 1 0", batch(s));
        }
    }

    @Test void 밀린_움직임은_마지막_자리만_가고_버튼을_앞지르지_않는다() throws IOException {
        input().machine(true);
        input.fit(new ScreenFit(65536, 65536, 65536, 65536));
        try (Socket s = linked()) {
            synchronized (input) {   // 보내는 스레드가 가져가지 못하게
                for (int i = 1; i <= 100; i++) input.input(T_MOVE, i, i);
                input.input(T_BUTTON, 0x110, 1);
                for (int i = 101; i <= 200; i++) input.input(T_MOVE, i, i);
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
                input.input(T_MOVE, 7, 8);
                for (int i = 0; i < GuestInput.LIMIT; i++) input.input(T_KEY, 30, 1);
                input.input(T_KEY, 31, 1);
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
        input.input(T_KEY, 30, 1);
        input.input(T_MOVE, 5, 6);
        input.machine(true);
        Socket first = accept();
        first.setSoTimeout(5000);
        assertEquals("2 0 5 6", batch(first));
        first.close();   // relay 만 다시 떴다. 앱은 보내는 것이 없어도 안다
        try (Socket again = accept()) {
            again.setSoTimeout(5000);
            assertEquals("2 0 5 6", batch(again));
            input.input(T_KEY, 30, 1);
            assertEquals("1 30 1 0", batch(again), "다시 붙은 뒤의 첫 키가 사라졌다");
        }
    }

    private static byte[] ping(Socket s) throws IOException {
        byte[] b = s.getInputStream().readNBytes(InputRecord.SIZE);
        assertEquals(InputRecord.PING, b[0]);
        return b;
    }

    /** 물음의 답이 올 때까지 막힌다 */
    private CountDownLatch passed(int ask) {
        CountDownLatch done = new CountDownLatch(1);
        Thread t = new Thread(() -> {
            try { input.passed(ask); } catch (InterruptedException e) { throw new AssertionError(e); }
            done.countDown();
        });
        t.setDaemon(true);
        t.start();
        return done;
    }

    @Test void 물음은_앞의_키_뒤에_가고_게스트가_답해야_지난_것이다() throws Exception {
        input().machine(true);
        try (Socket s = linked()) {
            input.input(T_KEY, 30, 1);
            CountDownLatch first = passed(input.ask()), second = passed(input.ask());
            assertEquals("1 30 1 0", batch(s));
            byte[] one = ping(s), two = ping(s);
            assertFalse(first.await(200, TimeUnit.MILLISECONDS), "게스트가 키를 넣었다고 답하기 전에 지났다");
            s.getOutputStream().write(one);
            assertTrue(first.await(5, TimeUnit.SECONDS));
            assertFalse(second.await(100, TimeUnit.MILLISECONDS));
            s.getOutputStream().write(two);
            assertTrue(second.await(5, TimeUnit.SECONDS));
        }
    }

    @Test void 이음이_끊기면_물음에_막히지_않고_다시_붙은_뒤의_물음은_다시_답을_기다린다() throws Exception {
        input().machine(true);
        CountDownLatch lost;
        try (Socket s = linked()) {
            lost = passed(input.ask());
            ping(s);
            assertFalse(lost.await(100, TimeUnit.MILLISECONDS));
        }
        assertTrue(lost.await(5, TimeUnit.SECONDS));
        assertTrue(passed(input.ask()).await(5, TimeUnit.SECONDS), "붙어 있지 않으면 답할 쪽이 없다");
        try (Socket s = linked()) {
            CountDownLatch again = passed(input.ask());
            byte[] b = ping(s);
            assertFalse(again.await(100, TimeUnit.MILLISECONDS));
            s.getOutputStream().write(b);
            assertTrue(again.await(5, TimeUnit.SECONDS));
        }
    }

    @Test void 줄이_차서_버린_물음도_답을_받는다() throws Exception {
        input().machine(true);
        try (Socket s = linked()) {
            CountDownLatch dropped;
            synchronized (input) {
                dropped = passed(input.ask());
                for (int i = 0; i < GuestInput.LIMIT; i++) input.input(T_KEY, 30, 1);
            }
            assertEquals("7 0 0 0", batch(s));
            s.getOutputStream().write(ping(s));
            assertTrue(dropped.await(5, TimeUnit.SECONDS), "글자가 영영 막힌다");
        }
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

    @Test void 둘째_화면의_마우스와_손가락은_놓인_자리로_가고_배치가_바뀌면_다시_알린다() throws IOException {
        input().machine(true);
        input.fit(new ScreenFit(100, 100, 100, 100));
        try (Socket s = linked()) {
            input.input(T_PHONE_DOWN, 1, 1);   // 어디에 놓였는지 모른다
            input.input(T_MOVE, 50, 50);
            assertEquals("2 0 33095 33095", batch(s));
            input.screens(PhoneOutputLayout.parse("0 0 100 100 0 100 100 100 1"), 100, 100);
            assertEquals("2 0 33095 16547", batch(s));   // 데스크탑이 아래로 두 배가 됐다
            input.input(T_PHONE_DOWN, 50, 0);
            input.input(T_PHONE_MOVE, 50, 50);
            input.input(T_PHONE_UP, 50, 50);
            assertEquals("2 0 33095 32931", batch(s));
            assertEquals("3 272 1 0", batch(s));
            assertEquals("2 0 33095 49315", batch(s));
            assertEquals("3 272 0 0", batch(s));
            input.screens(null, 0, 0);   // 폰 위에 있던 마우스는 어디인지 모른다
            input.input(T_KEY, 30, 1);
            assertEquals("1 30 1 0", batch(s));
        }
    }
}
