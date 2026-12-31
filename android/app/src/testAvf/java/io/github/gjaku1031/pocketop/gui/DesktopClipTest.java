package io.github.gjaku1031.pocketop.gui;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

@Timeout(30)
class DesktopClipTest {
    @TempDir Path dir;
    private final SessionGuest guest = new SessionGuest();
    private final BlockingQueue<Object> phone = new LinkedBlockingQueue<>();
    private DesktopClip clip;

    private DesktopClip clip() {
        return clip = new DesktopClip(guest.dialer, new File(dir.toFile(), "clip"), new DesktopClip.Phone() {
            @Override public void text(String text) { phone.add(text); }
            @Override public void image(File file) { phone.add(file); }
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

    private Object onPhone() throws InterruptedException { return phone.poll(5, TimeUnit.SECONDS); }

    @Test void 폰의_글은_붙을_때_들어가고_데몬이_새로_뜨면_다시_들어간다() throws Exception {
        clip().phoneCopied("옛 글");
        clip.phoneCopied("가나다");
        clip.up(true);
        Socket s = daemon("1");
        assertEquals("text/plain 가나다", got(s));
        clip.phoneCopied("라");
        assertEquals("text/plain 라", got(s));
        s.close();
        s = daemon("1");   // relay 만 다시 떴다: 데몬은 그대로 들고 있다
        nothing(s);
        s.close();
        assertEquals("text/plain 라", got(daemon("2")));
    }

    @Test void 데스크탑에서_새로_복사하면_폰의_옛_글을_다시_넣지_않는다() throws Exception {
        clip().up(true);
        clip.phoneCopied("폰");
        Socket s = daemon("1");
        assertEquals("text/plain 폰", got(s));
        SessionGuest.say(s, "text/plain 7\n글\nxyz");
        assertEquals("글\nxyz", onPhone());
        s.close();
        s = daemon("2");
        nothing(s);
        clip.phoneCopied("새");
        assertEquals("text/plain 새", got(s));
        SessionGuest.say(s, "none 0\n");   // 비밀번호 등
        nothing(s);
        s.close();
        nothing(daemon("3"));
        assertEquals(0, phone.size(), "넘기지 않는 것은 폰에 알리지 않는다");
    }

    @Test void 그림은_파일로_오가고_앞의_파일은_지운다() throws Exception {
        clip().up(true);
        Socket s = daemon("1");
        byte[] png = new byte[300_000];
        for (int i = 0; i < png.length; i++) png[i] = (byte) (i * 31);
        Path mine = Files.write(dir.resolve("phone-1.png"), png);
        clip.phoneCopied(mine.toFile());
        assertEquals("image/png 300000", SessionGuest.line(s));
        assertArrayEquals(png, s.getInputStream().readNBytes(png.length));

        SessionGuest.say(s, "image/png 300000\n");
        s.getOutputStream().write(png);
        File first = (File) onPhone();
        assertTrue(first.getName().matches("desktop-[0-9-]+\\.png"), first.getName());
        assertArrayEquals(png, Files.readAllBytes(first.toPath()));
        SessionGuest.say(s, "image/jpeg 3\nabctext/plain 1\nz");
        File second = (File) onPhone();
        assertTrue(second.getName().endsWith(".jpg"));
        assertEquals("z", onPhone());
        assertFalse(first.exists(), "폰의 클립보드가 가리키는 것은 새 그림뿐이다");
        assertTrue(second.exists());
        assertTrue(Files.exists(mine), "폰의 그림은 메인이 지운다");
    }

    @Test void 그림이_오다_끊기면_남기지_않고_다시_붙는다() throws Exception {
        clip().up(true);
        Socket s = daemon("1");
        SessionGuest.say(s, "image/png 100\nabc");
        s.close();
        s = daemon("1");
        assertEquals(0, new File(dir.toFile(), "clip").list().length);
        SessionGuest.say(s, "text/plain 2\nok");
        assertEquals("ok", onPhone());
    }

    @Test void 없어진_폰의_그림은_넣지_않고_연결도_끊지_않는다() throws Exception {
        clip().up(true);
        Socket s = daemon("1");
        clip.phoneCopied(new File(dir.toFile(), "gone.png"));
        nothing(s);
        clip.phoneCopied("글");
        assertEquals("text/plain 글", got(s));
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
