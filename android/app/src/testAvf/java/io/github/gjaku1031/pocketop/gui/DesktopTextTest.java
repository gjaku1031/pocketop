package io.github.gjaku1031.pocketop.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.file.Files;
import java.nio.file.Path;

@Timeout(30)
class DesktopTextTest {
    private static final String IME = "/run/user/1000/pocketop-ime.sock";
    private final SessionGuest guest = new SessionGuest();
    private final GuestInput input = new GuestInput(guest.dialer);
    @TempDir Path marks;
    private DesktopText text;
    private Socket keys;

    @BeforeEach void start() throws IOException {
        Files.writeString(marks.resolve("pocketop-ime.active"), "9");   // 앞 프로세스가 남겼다
        text = new DesktopText(guest.dialer, input, marks.toFile());
        input.machine(true);
        keys = guest.input();
    }

    @AfterEach void close() throws IOException {
        text.close();
        input.close();
        guest.close();
    }

    /** 데스크탑이 떠서 앱이 입력기에 붙는다 */
    private Socket up() throws Exception {
        text.up(true);
        return ime();
    }

    private Socket ime() throws Exception {
        Socket s = guest.opened(IME);
        assertEquals("W", SessionGuest.line(s), "표시를 알려 달라고 한다");
        linked();
        return s;
    }

    /** 키가 닿을 때까지 친다: 입력이 붙은 것은 보내는 스레드만 안다 */
    private void linked() throws IOException {
        keys.setSoTimeout(20);
        while (true) {
            input.key(1, 1);
            try {
                SessionGuest.key(keys);
                break;
            } catch (SocketTimeoutException e) {
                // 아직 붙지 않았다
            }
        }
        keys.setSoTimeout(5000);
    }

    private String mark(String name) throws IOException {
        Path p = marks.resolve(name);
        return Files.exists(p) ? Files.readString(p) : "";
    }

    private void marked(String name, String want) throws Exception {
        for (int i = 0; i < 200 && !mark(name).equals(want); i++) Thread.sleep(10);
        assertEquals(want, mark(name), name);
    }

    @Test void 완성된_글자는_앞의_키_뒤에_가고_뒤의_키는_답을_받고서야_간다() throws Exception {
        Socket ime = up();
        input.key(28, 1);
        text.preedit("ㄱ");
        text.commit("가\n나");
        input.key(57, 1);
        assertEquals("28 1", SessionGuest.key(keys));
        assertEquals("Pㄱ", SessionGuest.line(ime));
        assertEquals("C가 나", SessionGuest.line(ime), "한 줄이 한 번이라 줄바꿈은 빈칸이 된다");
        keys.setSoTimeout(DesktopText.WAIT_MS / 3);
        assertThrows(SocketTimeoutException.class, () -> SessionGuest.key(keys), "KWin 이 글자를 받기 전에 키가 앞질렀다");
        SessionGuest.say(ime, "k\n");
        assertEquals("57 1", SessionGuest.key(keys));
    }

    @Test void 답이_없어도_키는_가고_밀린_답을_다음_글자의_답으로_알지_않는다() throws Exception {
        Socket ime = up();
        text.commit("가");
        input.key(30, 1);
        assertEquals("30 1", SessionGuest.key(keys));
        text.commit("나");
        input.key(31, 1);
        assertEquals("C가", SessionGuest.line(ime));
        assertEquals("C나", SessionGuest.line(ime));
        SessionGuest.say(ime, "k\n");   // 앞의 '가' 의 답
        keys.setSoTimeout(DesktopText.WAIT_MS / 3);
        assertThrows(SocketTimeoutException.class, () -> SessionGuest.key(keys));
        SessionGuest.say(ime, "k\n");
        assertEquals("31 1", SessionGuest.key(keys));
    }

    @Test void 입력기가_알리는_표시를_메인이_읽는_자리에_적고_끊기면_지운다() throws Exception {
        assertEquals("", mark("pocketop-ime.active"), "앞 프로세스가 남긴 표시가 남아 있다");
        Socket ime = up();
        SessionGuest.say(ime, "a\nm\na3\n");
        marked("pocketop-ime.active", "3");
        SessionGuest.say(ime, "m1\na\n");
        marked("pocketop-ime.menu", "1");
        marked("pocketop-ime.active", "");
        SessionGuest.say(ime, "a4\n");
        marked("pocketop-ime.active", "4");
        ime.close();
        marked("pocketop-ime.active", "");
        marked("pocketop-ime.menu", "");
        SessionGuest.say(ime(), "a5\n");
        marked("pocketop-ime.active", "5");
    }

    @Test void 데스크탑이_내려가면_놓고_다시_뜨면_붙는다() throws Exception {
        Socket ime = up();
        SessionGuest.say(ime, "a1\n");
        marked("pocketop-ime.active", "1");
        text.up(false);
        assertEquals(-1, ime.getInputStream().read());
        marked("pocketop-ime.active", "");
        assertTrue(guest.quiet(700), "내려간 데스크탑에 건다");
        text.commit("가");
        input.key(30, 1);
        assertEquals("30 1", SessionGuest.key(keys), "입력기가 없으면 기다리지 않는다");
        up();
    }

    @Test void 배열은_데스크탑이_뜰_때_한_번_넣고_바뀌면_다시_넣는다() throws Exception {
        text.layout("de");
        assertTrue(guest.quiet(200));
        text.up(true);
        Socket a = guest.opened("\"");
        Socket b = guest.opened("\"");   // 입력기와 배열. 차례는 모른다
        Socket run = null;
        for (Socket s : new Socket[] {a, b}) {
            s.setSoTimeout(300);
            try {
                assertEquals("W", SessionGuest.line(s));
            } catch (SocketTimeoutException e) {
                run = s;
            }
        }
        SessionGuest.exit(run, 0);
        text.layout("de");
        assertTrue(guest.quiet(300), "같은 배열을 다시 넣는다");
        text.layout("ch:fr");
        SessionGuest.exit(guest.opened("[\"/run/pocketop/bin/pocketop-keyboard-layout\",\"--live\",\"ch:fr\"]"), 1);
        Thread.sleep(200);
        text.layout("ch:fr");
        SessionGuest.exit(guest.opened("ch:fr"), 0);   // 넣지 못한 것은 다음에 다시
        Thread.sleep(200);
        text.up(false);
        text.up(true);   // 우분투를 새로 깔았을 수도 있어 다시 넣는다. 입력기도 다시 붙는다
        String first = SessionGuest.head(guest), second = SessionGuest.head(guest);
        assertTrue((first + second).contains("ch:fr"), first + second);
    }
}
