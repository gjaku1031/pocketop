package io.github.gjaku1031.pocketop.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.relay.InputRecord;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/** 차례의 규칙은 {@link InputOrderTest} 가 본다. 여기는 그 줄이 다른 길로 간 키를 앞지르지 않는지와, 부른 쪽이 막히지 않는지다 */
@Timeout(30)
class ImeLineTest {
    private final SessionGuest guest = new SessionGuest();
    private final GuestInput keys = new GuestInput(guest.dialer);
    private Socket input;

    @BeforeEach void start() throws IOException {
        keys.machine(true);
        input = guest.input();
    }

    @AfterEach void close() throws IOException {
        keys.close();
        guest.close();
    }

    private static void write(ImeLine line, String text) throws IOException { line.output().write(text.getBytes(StandardCharsets.UTF_8)); }

    /** 키가 닿을 때까지 친다: 붙은 것은 보내는 스레드만 안다 */
    private void linked() throws IOException {
        input.setSoTimeout(20);
        while (true) {
            keys.input(DesktopCodes.T_KEY, 1, 0);
            try {
                input.getInputStream().readNBytes(2 * InputRecord.SIZE);
                break;
            } catch (SocketTimeoutException e) {
                // 아직이다
            }
        }
        input.setSoTimeout(5000);
    }

    @Test void 앞의_키를_게스트가_받은_뒤에야_쓴다() throws Exception {
        linked();
        try (ImeLine line = new ImeLine(guest.dialer, keys)) {
            Socket ime = guest.opened(ImeLine.SOCKET);
            keys.input(DesktopCodes.T_KEY, 57, 1);
            write(line, "C\n");
            byte[] ping;
            do ping = input.getInputStream().readNBytes(InputRecord.SIZE); while (ping[0] != InputRecord.PING);
            ime.setSoTimeout(200);
            assertThrows(SocketTimeoutException.class, () -> ime.getInputStream().read(), "키가 커널에 들어가기 전에 물었다");
            ime.setSoTimeout(5000);
            input.getOutputStream().write(ping);
            assertEquals("C", SessionGuest.line(ime));
            SessionGuest.say(ime, "k\n");
            assertEquals('k', line.input().read());
        }
    }

    @Test void 키의_이음이_끊겨도_글자는_간다() throws Exception {
        linked();
        try (ImeLine line = new ImeLine(guest.dialer, keys)) {
            Socket ime = guest.opened(ImeLine.SOCKET);
            write(line, "C가\n");
            input.close();
            assertEquals("C가", SessionGuest.line(ime));
        }
    }

    @Test void 게스트가_멎어도_부른_쪽은_막히지_않고_닫을_수_있다() throws Exception {
        ImeLine line = new ImeLine(guest.dialer, keys);   // 아무도 받지 않는다
        assertTimeoutPreemptively(Duration.ofSeconds(1), () -> {
            for (int i = 0; i < 1000; i++) write(line, "C가\n");
            line.close();
        });
        assertThrows(IOException.class, line::input);
    }

    @Test void 입력기가_끊으면_끝을_알리고_없으면_던진다() throws Exception {
        try (ImeLine line = new ImeLine(guest.dialer, keys)) {
            guest.opened(ImeLine.SOCKET).close();
            assertEquals(-1, line.input().read());
        }
        try (ImeLine line = new ImeLine(guest.dialer, keys)) {
            assertTrue(SessionGuest.head(guest).contains(ImeLine.SOCKET));   // 답 없이 끊는다
            assertThrows(IOException.class, line::input);
        }
    }
}
