package io.github.gjaku1031.pocketop.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** 데스크탑의 주인: 겹쳐 불려도 하나만 뜨고, 깔린 뒤에야 띄운다 */
class DesktopOwnerTest {
    private static final class FakeProcess extends Process {
        final CountDownLatch end = new CountDownLatch(1);
        volatile int code = 137;
        @Override public OutputStream getOutputStream() { return null; }
        @Override public InputStream getInputStream() { return null; }
        @Override public InputStream getErrorStream() { return null; }
        @Override public int waitFor() throws InterruptedException { end.await(); return code; }
        @Override public int exitValue() { if (isAlive()) throw new IllegalThreadStateException(); return code; }
        @Override public boolean isAlive() { return end.getCount() > 0; }
        @Override public void destroy() { end.countDown(); }
    }

    private static final class FakePort implements DesktopOwner.Port {
        volatile boolean usable = true, broken;
        /** 있으면 띄우기가 이것을 기다린다 (실제로는 소켓·소리·스크립트 쓰기) */
        volatile CountDownLatch gate;
        final AtomicInteger looked = new AtomicInteger(), starts = new AtomicInteger(), alive = new AtomicInteger(), most = new AtomicInteger();
        final BlockingQueue<FakeProcess> started = new LinkedBlockingQueue<>();
        final BlockingQueue<Integer> states = new LinkedBlockingQueue<>();
        final List<String> order = new CopyOnWriteArrayList<>();
        /** running(on) 을 받은 차례 */
        final BlockingQueue<Boolean> multicast = new LinkedBlockingQueue<>();
        @Override public boolean usable() { looked.incrementAndGet(); return usable; }
        @Override public void sweep() { order.add("치움"); }
        @Override public Process start() throws Exception {
            order.add("띄움");
            starts.incrementAndGet();
            if (gate != null) gate.await();
            if (broken) throw new IOException("못 띄움");
            most.accumulateAndGet(alive.incrementAndGet(), Math::max);
            return new FakeProcess();
        }
        @Override public void started(Process p) { started.add((FakeProcess) p); }
        @Override public void state(int state) { states.add(state); }
        @Override public void running(boolean on) { multicast.add(on); }
        @Override public long now() { return 0; }   // 모두 같은 때: 두 번 끝나면 그만둔다
        FakeProcess next() throws InterruptedException {
            FakeProcess p = started.poll(5, TimeUnit.SECONDS);
            assertTrue(p != null, "데스크탑이 뜨지 않음");
            return p;
        }
        void kill(FakeProcess p) { alive.decrementAndGet(); p.destroy(); }
        void none() throws InterruptedException { assertNull(started.poll(150, TimeUnit.MILLISECONDS), "하나가 더 떴다"); }
        void await(int state) throws InterruptedException {
            for (Integer s; (s = states.poll(5, TimeUnit.SECONDS)) != null; ) if (s == state) return;
            throw new AssertionError("상태 " + state + " 가 오지 않음");
        }
    }

    private final FakePort port = new FakePort();
    private final DesktopOwner owner = new DesktopOwner(port, 30);
    private final Thread thread = new Thread(owner);

    @AfterEach void 끝낸다() throws Exception {
        Process p = owner.quit();
        if (p != null) p.destroy();
        if (port.gate != null) port.gate.countDown();
        thread.join(5_000);
        assertFalse(thread.isAlive(), "주인 스레드가 끝나지 않음");
    }

    @Test void 띄우는_사이에_겹쳐_불려도_하나만_뜬다() throws Exception {
        port.gate = new CountDownLatch(1);
        thread.start();
        Thread[] callers = new Thread[8];
        for (int i = 0; i < callers.length; i++) {
            callers[i] = new Thread(() -> { for (int n = 0; n < 50; n++) owner.surface(true); });
            callers[i].start();
        }
        for (Thread t : callers) t.join();
        port.gate.countDown();
        port.next();
        owner.surface(true);
        port.none();
        assertEquals(1, port.starts.get());
    }

    @Test void 죽은_뒤_기다리는_사이에_모니터를_다시_꽂아도_하나() throws Exception {
        thread.start();
        owner.surface(true);
        FakeProcess first = port.next();
        for (int i = 0; i < 10; i++) {
            port.kill(first);
            owner.surface(false);
            owner.surface(true);
            first = port.next();
            port.none();
        }
        assertEquals(1, port.most.get());
        assertEquals(11, port.starts.get());
    }

    @Test void 데스크탑이_도는_동안만_멀티캐스트를_쥔다() throws Exception {
        thread.start();
        owner.surface(true);
        FakeProcess p = port.next();
        assertEquals(Boolean.TRUE, port.multicast.poll(5, TimeUnit.SECONDS));
        assertNull(port.multicast.poll(100, TimeUnit.MILLISECONDS), "떠 있는 동안 놓았다");
        owner.surface(false);
        port.kill(p);
        assertEquals(Boolean.FALSE, port.multicast.poll(5, TimeUnit.SECONDS));
    }

    @Test void 띄우지_못하면_멀티캐스트를_쥐지_않는다() throws Exception {
        port.broken = true;
        thread.start();
        owner.surface(true);
        port.await(DesktopCodes.DESKTOP_STARTING);
        Thread.sleep(150);
        assertTrue(port.multicast.isEmpty(), "띄우지 못했는데 쥐었다");
    }

    @Test void 띄울_때마다_먼저_남은_것을_치운다() throws Exception {
        thread.start();
        owner.surface(true);
        port.kill(port.next());
        port.next();
        assertEquals(List.of("치움", "띄움", "치움", "띄움"), port.order);
    }

    @Test void 한_번은_저절로_다시_띄우고_잇달아_끝나면_그만두고_새_화면이면_다시() throws Exception {
        thread.start();
        owner.surface(true);
        for (int i = 0; i < 2; i++) port.kill(port.next());
        port.await(DesktopCodes.DESKTOP_GAVE_UP);
        port.none();
        owner.surface(true);
        port.next();
    }

    /** #169: 시작 메뉴에서 로그아웃 → 다시 켜짐을 잇달아 해도 '잇달아 꺼져서 멈췄어요' 가 아니다 */
    @Test void 사람이_로그아웃한_것은_죽은_것으로_세지_않는다() throws Exception {
        thread.start();
        owner.surface(true);
        for (int i = 0; i < 5; i++) logOut(port.next());
        port.kill(port.next());   // 로그아웃이 앞의 죽음을 지우지도 않는다
        logOut(port.next());
        assertFalse(port.states.contains(DesktopCodes.DESKTOP_GAVE_UP));
        port.kill(port.next());
        port.await(DesktopCodes.DESKTOP_GAVE_UP);
        port.none();
    }

    private void logOut(FakeProcess p) {
        assertTrue(owner.cameUp(p));
        p.code = 0;
        port.kill(p);
    }

    @Test void 뜨지도_못하고_끝난_것은_0_이어도_센다() throws Exception {
        thread.start();
        owner.surface(true);
        for (int i = 0; i < 2; i++) {
            FakeProcess p = port.next();
            p.code = 0;
            port.kill(p);
        }
        port.await(DesktopCodes.DESKTOP_GAVE_UP);
    }

    @Test void 데스크탑만_내리면_남은_것을_치우고_다시_바랄_때까지_띄우지_않는다() throws Exception {
        thread.start();
        owner.surface(true);
        FakeProcess first = port.next();
        assertEquals(first, owner.stop());
        port.kill(first);
        port.none();
        assertEquals(List.of("치움", "띄움", "치움"), port.order);
        owner.surface(true);
        port.next();
        assertEquals(1, port.most.get());
    }

    @Test void 띄우는_사이에_내리라고_하면_뜬_것을_바로_끝낸다() throws Exception {
        port.gate = new CountDownLatch(1);
        thread.start();
        owner.surface(true);
        while (port.starts.get() == 0) Thread.sleep(5);
        assertNull(owner.stop());
        port.gate.countDown();
        port.none();
        assertFalse(owner.running());
    }

    @Test void 일부러_내린_것은_실패로_세지_않는다() throws Exception {
        thread.start();
        for (int i = 0; i < 4; i++) {   // 실패라면 두 번에 그만둔다
            owner.surface(true);
            FakeProcess p = port.next();
            owner.stop();
            owner.surface(true);   // 끝나기 전에 다시 바랐다
            port.kill(p);
        }
        port.next();
        assertFalse(port.states.contains(DesktopCodes.DESKTOP_GAVE_UP));
    }

    @Test void 깔리기_전에는_시도하지_않고_깔리면_바로_띄운다() throws Exception {
        port.usable = false;
        thread.start();
        for (int i = 0; i < 5; i++) owner.surface(true);
        port.none();
        assertTrue(port.order.isEmpty());
        assertTrue(port.states.isEmpty(), "띄우는 중·그만둠을 알리지 않는다");
        int looked = port.looked.get();
        Thread.sleep(50);
        assertEquals(looked, port.looked.get(), "알림 없이 되풀이해 보지 않는다");
        port.usable = true;
        owner.installed();
        port.await(DesktopCodes.DESKTOP_STARTING);
        port.next();
    }

    @Test void 떠_있을_때_설치_일이_끝나도_더_띄우지_않는다() throws Exception {
        thread.start();
        owner.surface(true);
        port.next();
        owner.installed();
        port.none();
    }

    @Test void 화면이_없으면_끝나도_다시_띄우지_않는다() throws Exception {
        thread.start();
        owner.surface(true);
        FakeProcess p = port.next();
        owner.surface(false);
        port.kill(p);
        port.none();
        owner.surface(true);
        port.next();
    }

    /** 메인 프로세스가 죽었다 살아나면 화면을 놓았다 새로 받는다 ({@code GuiService.holder}, F-62) */
    @Test void 화면을_놓았다_다시_받아도_떠_있던_데스크탑_그대로다() throws Exception {
        thread.start();
        owner.surface(true);
        FakeProcess p = port.next();
        assertTrue(owner.cameUp(p));
        for (int i = 0; i < 5; i++) {
            owner.surface(false);
            owner.surface(true);
        }
        port.none();
        assertTrue(p.isAlive());
        assertTrue(owner.up());
        assertEquals(List.of("치움", "띄움"), port.order);
    }

    /** 종료 타일(#114)이 끝내는 사이에 메인이 다시 붙으면 같은 주인을 받는다(#103): 내려갈 프로세스에 새로 띄우지 않는다 */
    @Test void 끝내는_사이에_화면이_다시_와도_띄우지_않는다() throws Exception {
        thread.start();
        owner.surface(true);
        FakeProcess p = port.next();
        assertEquals(p, owner.quit());
        owner.surface(false);
        owner.surface(true);
        port.kill(p);
        owner.surface(true);
        port.none();
        thread.join(5_000);
        assertFalse(thread.isAlive());
        assertEquals(1, port.starts.get());
    }

    @Test void 못_띄운_것도_센다() throws Exception {
        port.broken = true;
        thread.start();
        owner.surface(true);
        port.await(DesktopCodes.DESKTOP_GAVE_UP);
        assertEquals(2, port.starts.get());
    }

    @Test void 띄우는_사이에_끝내면_그_데스크탑도_끝낸다() throws Exception {
        port.gate = new CountDownLatch(1);
        thread.start();
        owner.surface(true);
        port.await(DesktopCodes.DESKTOP_STARTING);
        while (port.starts.get() == 0) Thread.sleep(1);
        assertNull(owner.quit());
        port.gate.countDown();
        thread.join(5_000);
        assertFalse(thread.isAlive());
        port.none();
    }

    @Test void 앞_데스크탑이_받기_시작한_것은_지금_것으로_치지_않는다() throws Exception {
        thread.start();
        owner.surface(true);
        FakeProcess first = port.next();
        assertTrue(owner.cameUp(first));
        assertTrue(owner.up());
        port.kill(first);
        FakeProcess second = port.next();
        assertFalse(owner.up());
        assertFalse(owner.cameUp(first));
        assertTrue(owner.cameUp(second));
    }
}
