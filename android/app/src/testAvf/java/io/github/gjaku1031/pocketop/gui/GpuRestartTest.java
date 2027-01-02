package io.github.gjaku1031.pocketop.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * {@code :gpu} 프로세스만 새로 뜨고 게스트의 데스크탑과 데몬은 그대로일 때 ({@link ScreenOwner}). 메인이 다시 보내는 것({@link GuiLink})을 새 프로세스가
 * 받아 소리·클립보드·글자·키·배열이 다시 이어지는지 본다
 */
@Timeout(30)
class GpuRestartTest {
    private final SessionGuest guest = new SessionGuest();
    @TempDir Path dir;
    private Process gpu;

    /** 한 프로세스가 쥔 것. {@code VmDesktop} 이 만드는 대로 */
    private final class Process {
        final GuestInput input = new GuestInput(guest.dialer);
        final DesktopClip clip = new DesktopClip(guest.dialer, new DesktopClip.Phone() {
            @Override public void text(String s, boolean secret) { }
            @Override public void movedOn() { }
        });
        final BlockingQueue<Integer> heard = new LinkedBlockingQueue<>();
        final DesktopSound sound = new DesktopSound(guest.dialer, new DesktopSound.Speaker() {
            @Override public void play(float[] samples, int n) { heard.add(n); }
            @Override public int pending() { return 2000; }
            @Override public void volume(int raw) { }
        });
        final DesktopMarks marks = new DesktopMarks(guest.dialer, dir.toFile());
        final DesktopSetting layout = DesktopSettingTest.layout(guest);
        final InputOrder order = new InputOrder(input::input, this::dial);
        private final List<ImeLine> lines = new ArrayList<>();
        private boolean dead;

        private synchronized ImeLine dial() throws IOException {
            if (dead) throw new IOException("the process is dead");
            lines.add(new ImeLine(guest.dialer, input));
            return lines.get(lines.size() - 1);
        }

        /** 메인이 다시 보내는 차례대로, 그 뒤에 데스크탑이 떠 있음을 안다 */
        void start() throws IOException {
            input.machine(true);
            layout.set("de");
            clip.phoneCopied("폰의 글", false);
            sound.up(true);
            clip.up(true);
            marks.up(true);
            layout.up(true);
            guest.take(guest.input());
        }

        /** 프로세스가 죽으면 커널이 이음을 닫는다 */
        synchronized void die() throws IOException {
            dead = true;
            for (ImeLine l : lines) l.close();
            sound.close();
            clip.close();
            marks.close();
            layout.close();
            input.close();
            input.machine(false);
        }
    }

    @AfterEach void close() throws IOException {
        gpu.die();
        guest.close();
    }

    private void works() throws Exception {
        gpu = new Process();
        assertFalse(Files.exists(dir.resolve("pocketop-ime.active")), "앞 프로세스의 표시가 남아 한글 키를 잘못 넘긴다");
        gpu.start();
        Socket sound = null, clip = null, ime = null, layout = null;
        for (int i = 0; i < 4; i++) {   // 거는 차례는 정해져 있지 않다
            SessionGuest.Opened o = guest.opened();
            if (o.head().contains("pocketop-clip.sock")) clip = o.socket();
            else if (o.head().contains("pocketop-ime.sock")) ime = o.socket();
            else if (o.head().contains("pocketop-sound.sock")) sound = o.socket();
            else {
                assertTrue(o.head().contains("\"de\""), o.head());
                layout = o.socket();
            }
        }
        SessionGuest.exit(layout, 0);
        SessionGuest.say(sound, "run 1\n");
        sound.getOutputStream().write(new byte[AudioOut.FRAME * 1024]);
        assertNotNull(gpu.heard.poll(5, TimeUnit.SECONDS), "소리가 나지 않는다");
        SessionGuest.say(clip, "run 1\n");   // 데몬은 그대로다
        byte[] text = "폰의 글".getBytes(StandardCharsets.UTF_8);
        assertEquals("text/plain " + text.length, SessionGuest.line(clip));
        assertEquals("폰의 글", new String(clip.getInputStream().readNBytes(text.length), StandardCharsets.UTF_8));
        assertEquals("W", SessionGuest.line(ime));
        SessionGuest.say(ime, "a1\n");
        do gpu.input.input(DesktopCodes.T_KEY, 1, 0); while (guest.key(20) == null);
        while (guest.key(50) != null) { }
        gpu.order.text('C', "가");
        gpu.order.input(DesktopCodes.T_KEY, 57, 1);
        ime = guest.opened(ImeLine.SOCKET);   // 글자의 이음은 첫 글자에서 붙는다
        assertEquals("C가", SessionGuest.line(ime));
        assertNull(guest.key(200), "글자가 들어가기 전에 키가 앞질렀다");
        SessionGuest.say(ime, "k\n");
        assertEquals("57 1", guest.key(5000));
        Path mark = dir.resolve("pocketop-ime.active");
        for (int i = 0; i < 200 && !Files.exists(mark); i++) Thread.sleep(10);
        assertEquals("1", Files.readString(mark));
    }

    @Test void 새로_뜬_프로세스가_소리와_클립보드와_글자와_배열을_다시_잇는다() throws Exception {
        works();
        gpu.order.text('C', "나");   // 답을 받지 못한 채 죽는다
        gpu.die();
        Files.writeString(dir.resolve("pocketop-ime.active"), "1");   // 죽은 프로세스는 지우지 못한다
        works();
    }
}
