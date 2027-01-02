package io.github.gjaku1031.pocketop.gui;

import static io.github.gjaku1031.pocketop.gui.DesktopCodes.PHONE_FAILED;
import static io.github.gjaku1031.pocketop.gui.DesktopCodes.PHONE_SHOWN;
import static io.github.gjaku1031.pocketop.gui.DesktopCodes.PHONE_WAITING;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

@Timeout(30)
class SecondScreenTest {
    private final BlockingQueue<String> did = new LinkedBlockingQueue<>();

    private final class Link implements SecondScreen.Link<String> {
        final String name;
        volatile boolean broken;
        /** 있으면 꽂는 일이 이것을 기다린다 */
        volatile CountDownLatch hold;

        Link(String name) { this.name = name; }

        @Override public void second(int w, int h) throws IOException {
            did.add(name + " " + w + "x" + h);
            CountDownLatch until = hold;
            try {
                if (until != null) until.await();
            } catch (InterruptedException e) {
                throw new IOException(e);
            }
            if (broken && w > 0) throw new IOException("no");
        }

        @Override public void showSecond(String s, int w, int h) { did.add(name + " " + (s == null ? "-" : s + " " + w + "x" + h)); }
    }

    private final Link a = new Link("a"), b = new Link("b");
    private final SecondScreen<String> second = new SecondScreen<>(new SecondScreen.Port() {
        @Override public void state(int state) { did.add("상태 " + state); }
        @Override public void plugged(int w, int h) { did.add("꽂음 " + w + "x" + h); }
    });

    @AfterEach void close() { second.close(); }

    private void then(String... want) throws InterruptedException {
        for (String w : want) assertEquals(w, did.poll(5, TimeUnit.SECONDS));
    }

    private void quiet() throws InterruptedException { assertEquals(null, did.poll(100, TimeUnit.MILLISECONDS)); }

    /** 데스크탑 a 에 300x200 으로 켜서 폰에 보이는 데까지 */
    private void shown() throws InterruptedException {
        second.desktop(a);
        second.size(300, 200);
        second.surface("폰", 600, 400);
        quiet();
        second.on(true);
        then("꽂음 300x200", "a 300x200", "a 폰 600x400");
        second.painted(a);
        then("상태 " + PHONE_SHOWN);
    }

    @Test void 켜야_꽂고_끄면_뺀다() throws Exception {
        shown();
        second.on(false);
        then("상태 " + PHONE_WAITING, "꽂음 0x0", "a 0x0");
        second.size(200, 300);
        second.surface(null, 0, 0);
        quiet();
    }

    @Test void 폰의_창만_없어지면_꽂아_둔_채_손을_뗀다() throws Exception {
        shown();
        second.surface(null, 0, 0);
        then("a -");
        second.surface("새 창", 600, 400);
        then("a 새 창 600x400");
        quiet();
    }

    @Test void 폰을_돌리면_보이는_채로_새_크기로_바꾼다() throws Exception {
        shown();
        second.size(200, 300);
        then("꽂음 200x300", "a 200x300", "a 폰 600x400");
        second.size(200, 300);
        quiet();
    }

    @Test void 크기를_잊고_끄면_다시_켤_때_새_크기로_한_번에_꽂는다() throws Exception {
        shown();
        second.surface(null, 0, 0);
        then("a -");
        second.size(0, 0);
        then("상태 " + PHONE_WAITING, "꽂음 0x0", "a 0x0");
        second.on(false);
        second.on(true);
        quiet();
        second.size(200, 300);
        then("꽂음 200x300", "a 200x300", "a -");
    }

    @Test void 데스크탑이_다시_뜨면_새_이음에_꽂는다() throws Exception {
        shown();
        second.desktop(null);
        then("상태 " + PHONE_WAITING, "꽂음 0x0", "a 0x0");
        second.desktop(b);
        then("꽂음 300x200", "b 300x200", "b 폰 600x400");
        second.painted(a);   // 옛 이음의 뒤늦은 말
        quiet();
        second.desktop(a);
        then("꽂음 300x200", "b 0x0", "a 300x200", "a 폰 600x400");
    }

    @Test void 꽂지_못하면_알리고_새로_바랄_때_다시_한다() throws Exception {
        a.broken = true;
        second.desktop(a);
        second.size(300, 200);
        second.on(true);
        then("꽂음 300x200", "a 300x200", "상태 " + PHONE_FAILED, "꽂음 0x0");
        quiet();
        a.broken = false;
        second.on(true);
        then("상태 " + PHONE_WAITING, "꽂음 300x200", "a 300x200", "a -");
    }

    @Test void 꽂는_사이에_새_창을_넘겨도_기다리지_않는다() throws Exception {
        a.hold = new CountDownLatch(1);
        second.desktop(a);
        second.size(300, 200);
        second.on(true);
        then("꽂음 300x200", "a 300x200");
        second.surface("폰", 600, 400);   // 메인의 UI 스레드다. 막히면 시험이 여기서 끝나지 않는다
        quiet();
        a.hold.countDown();
        then("a 폰 600x400");
        quiet();
    }

    @Test void 꽂는_사이에_거둔_창에는_올리지_않는다() throws Exception {
        a.hold = new CountDownLatch(1);
        second.desktop(a);
        second.size(300, 200);
        second.surface("폰", 600, 400);
        second.on(true);
        then("꽂음 300x200", "a 300x200");
        Thread main = new Thread(() -> second.surface(null, 0, 0));
        main.start();
        main.join(200);
        assertTrue(main.isAlive(), "손을 떼기 전에 돌아왔다");
        a.hold.countDown();
        main.join();
        then("a -", "a -");
        quiet();
    }
}
