package io.github.gjaku1031.pocketop.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

@Timeout(30)
class DesktopClipTest {
    private final SessionGuest guest = new SessionGuest();
    private final BlockingQueue<String> phone = new LinkedBlockingQueue<>();
    private DesktopClip clip;
    /** 메인이 쥔 글이 옛것이 됐다는 알림 */
    private static final String MOVED_ON = "(moved on)";

    private DesktopClip clip() {
        return clip = new DesktopClip(guest.dialer, new DesktopClip.Phone() {
            @Override public void text(String text, boolean secret) { phone.add(text + (secret ? " (비밀)" : "")); }
            @Override public void movedOn() { phone.add(MOVED_ON); }
        });
    }

    @AfterEach void close() throws IOException {
        clip.close();
        guest.close();
    }

    private Socket daemon(String run) throws Exception {
        Socket s = guest.opened("/run/user/1000/pocketop-clip.sock");
        SessionGuest.say(s, "run " + run + "\n");
        return s;
    }

    private static String got(Socket s) throws IOException {
        String[] head = SessionGuest.line(s).split(" ");
        return head[0] + " " + new String(s.getInputStream().readNBytes(Integer.parseInt(head[1])), StandardCharsets.UTF_8);
    }

    private static void nothing(Socket s) throws IOException {
        s.setSoTimeout(300);
        assertThrows(SocketTimeoutException.class, () -> SessionGuest.line(s));
        s.setSoTimeout(5000);
    }

    private String onPhone() throws InterruptedException { return phone.poll(5, TimeUnit.SECONDS); }

    @Test void 폰의_글은_붙을_때_들어가고_데몬이_새로_뜨면_다시_들어간다() throws Exception {
        clip().phoneCopied("옛 글", false);
        clip.phoneCopied("가나다", false);
        clip.up(true);
        Socket s = daemon("1");
        assertEquals("text/plain 가나다", got(s));
        clip.phoneCopied("라", false);
        assertEquals("text/plain 라", got(s));
        s.close();
        s = daemon("1");   // relay 만 다시 떴다: 데몬은 그대로 들고 있다
        nothing(s);
        s.close();
        assertEquals("text/plain 라", got(daemon("2")));
    }

    @Test void 데스크탑에서_새로_복사하면_폰의_옛_글을_다시_넣지_않는다() throws Exception {
        clip().up(true);
        clip.phoneCopied("폰", false);
        Socket s = daemon("1");
        assertEquals("text/plain 폰", got(s));
        SessionGuest.say(s, "text/plain 7\n글\nxyz");
        assertEquals("글\nxyz", onPhone());
        s.close();
        s = daemon("2");
        nothing(s);
        clip.phoneCopied("새", false);
        assertEquals("text/plain 새", got(s));
        SessionGuest.say(s, "none 0\n");   // 그림, 파일
        assertEquals(MOVED_ON, onPhone(), "메인도 쥔 글을 잊어야 이 프로세스가 새로 떴을 때 그것을 덮지 않는다");
        nothing(s);
        s.close();
        s = daemon("3");
        nothing(s);
        SessionGuest.say(s, "text/plain 2\nok");
        assertEquals("ok", onPhone(), "그 뒤의 글은 간다");
        clip.phoneCopied("새", false);
        assertEquals("text/plain 새", got(s), "폰에서 앞과 같은 글을 다시 복사해도 간다");
    }

    @Test void 폰의_비밀은_표시와_함께_한_번만_들어간다() throws Exception {
        clip().phoneCopied("앞 글", false);
        clip.phoneCopied("비밀번호", true);
        clip.up(true);
        Socket s = daemon("1");
        assertEquals("secret 비밀번호", got(s));
        s.close();
        s = daemon("2");
        nothing(s);
        clip.phoneCopied("비밀번호", true);
        assertEquals("secret 비밀번호", got(s), "폰에서 다시 복사하면 들어간다");
        clip.phoneCopied("뒤 글", false);
        assertEquals("text/plain 뒤 글", got(s));
        s.close();
        assertEquals("text/plain 뒤 글", got(daemon("3")));
    }

    @Test void 데스크탑의_비밀은_비밀로_폰에_간다() throws Exception {
        clip().phoneCopied("폰", false);
        clip.up(true);
        Socket s = daemon("1");
        assertEquals("text/plain 폰", got(s));
        SessionGuest.say(s, "secret 7\nhunter2");
        assertEquals("hunter2 (비밀)", onPhone());
        s.close();
        nothing(daemon("2"));
    }

    @Test void 글이_오다_끊기면_버리고_다시_붙는다() throws Exception {
        clip().up(true);
        Socket s = daemon("1");
        SessionGuest.say(s, "text/plain 100\nabc");
        s.close();
        s = daemon("1");
        SessionGuest.say(s, "text/plain 2\nok");
        assertEquals("ok", onPhone());
    }

    @Test void 알아들을_수_없는_말이면_끊고_다시_건다() throws Exception {
        clip().up(true);
        for (String bad : new String[] {"text/plain 99999999\n", "text/plain x\n", "hello\n", "x".repeat(400)}) {
            Socket s = daemon("1");
            SessionGuest.say(s, bad);
            assertEquals(-1, s.getInputStream().read(), bad.trim());
        }
        Socket s = guest.opened("pocketop-clip.sock");
        SessionGuest.say(s, "a1\n");   // 다른 데몬
        assertEquals(-1, s.getInputStream().read());
    }
}
