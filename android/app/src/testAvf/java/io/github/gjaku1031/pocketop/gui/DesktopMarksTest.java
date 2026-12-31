package io.github.gjaku1031.pocketop.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;

@Timeout(30)
class DesktopMarksTest {
    private final SessionGuest guest = new SessionGuest();
    @TempDir Path dir;
    private DesktopMarks marks;

    @BeforeEach void start() throws IOException {
        Files.writeString(dir.resolve("pocketop-ime.active"), "9");   // 앞 프로세스가 남겼다
        marks = new DesktopMarks(guest.dialer, dir.toFile());
    }

    @AfterEach void close() throws IOException {
        marks.close();
        guest.close();
    }

    private Socket ime() throws Exception {
        Socket s = guest.opened("pocketop-ime.sock");
        assertEquals("W", SessionGuest.line(s), "표시를 알려 달라고 한다");
        return s;
    }

    private String mark(String name) throws IOException {
        Path p = dir.resolve(name);
        return Files.exists(p) ? Files.readString(p) : "";
    }

    private void marked(String name, String want) throws Exception {
        for (int i = 0; i < 200 && !mark(name).equals(want); i++) Thread.sleep(10);
        assertEquals(want, mark(name), name);
    }

    @Test void 입력기가_알리는_표시를_메인이_읽는_자리에_적고_끊기면_지운다() throws Exception {
        assertEquals("", mark("pocketop-ime.active"), "앞 프로세스가 남긴 표시가 남아 있다");
        marks.up(true);
        Socket ime = ime();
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
        marks.up(true);
        Socket ime = ime();
        SessionGuest.say(ime, "a1\n");
        marked("pocketop-ime.active", "1");
        marks.up(false);
        assertEquals(-1, ime.getInputStream().read());
        marked("pocketop-ime.active", "");
        assertTrue(guest.quiet(700), "내려간 데스크탑에 건다");
        marks.up(true);
        ime();
    }
}
