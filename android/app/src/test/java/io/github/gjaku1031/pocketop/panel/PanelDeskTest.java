package io.github.gjaku1031.pocketop.panel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** 상주 쪽: 지킴이가 켜지 않고 끝나면 대신 켠다 */
@Timeout(30)
class PanelDeskTest {
    private static final String END = "끝";

    /** 줄을 넣어 주면 내는 지킴이 */
    private static final class FakeGuard implements PanelDesk.Guard {
        final BlockingQueue<String> lines = new LinkedBlockingQueue<>();
        final AtomicInteger asked = new AtomicInteger();
        boolean answers = true;
        @Override public String next() {
            try {
                String l = lines.take();
                return l.equals(END) ? null : l;
            } catch (InterruptedException e) {
                return null;
            }
        }
        @Override public void ask() {
            asked.incrementAndGet();
            if (answers) lines.addAll(List.of("turning asked 2", "on asked 3", END));
        }
        @Override public void kill() { lines.add(END); }
    }

    private final FakeGuard guard = new FakeGuard();
    private final AtomicInteger lights = new AtomicInteger();
    private final List<String> recorded = new CopyOnWriteArrayList<>();
    private final List<Thread> threads = new CopyOnWriteArrayList<>();
    private volatile int deaf;
    private volatile String file;
    private volatile int guardLooks;

    private final PanelDesk desk = new PanelDesk(new PanelDesk.Port() {
        @Override public PanelDesk.Guard start() { return guard; }
        @Override public boolean light() { return lights.incrementAndGet() > deaf; }
        @Override public String recorded() { return file; }
        @Override public void recordOn(String why) { recorded.add(why); file = "on " + why + " 9"; }
        @Override public boolean guardRuns() { return guardLooks-- > 0; }
        @Override public void later(Runnable job) {
            Thread t = new Thread(job);
            t.setDaemon(true);
            threads.add(t);
            t.start();
        }
        @Override public void sleep(long ms) { }
    });

    @AfterEach void 끝() { guard.lines.add(END); }

    private void join() throws InterruptedException { for (Thread t : threads) t.join(5_000); }

    @Test void 끄고_켠다() throws Exception {
        guard.lines.add("off - 1");
        assertTrue(desk.off().ok());
        assertTrue(desk.off().ok(), "두 번 꺼도 지킴이는 하나");
        assertTrue(desk.on().ok());
        join();
        assertEquals(1, guard.asked.get());
        assertEquals(0, lights.get(), "지킴이가 켰다");
    }

    @Test void 지킴이가_켜지_않고_죽으면_될_때까지_대신_켠다() throws Exception {
        deaf = 4;
        guard.lines.add("off - 1");
        assertTrue(desk.off().ok());
        guard.lines.add(END);
        join();
        assertEquals(5, lights.get());
        assertEquals(List.of("guard-died"), recorded);
    }

    @Test void 끄다_죽어도_대신_켠다() throws Exception {
        guard.lines.add(END);
        assertFalse(desk.off().ok());
        join();
        assertEquals(1, lights.get());
    }

    @Test void 지킴이가_거절하면_켤_것도_없다() throws Exception {
        guard.lines.addAll(List.of("refused no-monitor 1", END));
        PanelDesk.Answer a = desk.off();
        assertFalse(a.ok());
        assertEquals("refused no-monitor 1", a.text());
        join();
        assertEquals(0, lights.get());
    }

    @Test void 끄지_못했으면_꺼졌다고_하지_않는다() throws Exception {
        guard.lines.addAll(List.of("turning off-failed 1", "on off-failed 2", END));
        assertFalse(desk.off().ok());
        join();
        assertEquals(0, lights.get());
    }

    @Test void 답이_없는_지킴이는_끝내고_대신_켠다() throws Exception {
        guard.answers = false;
        guard.lines.add("off - 1");
        assertTrue(desk.off().ok());
        assertFalse(desk.on().ok());
        join();
        assertEquals(1, lights.get());
    }

    @Test void 지킴이가_없으면_바로_켠다() {
        assertTrue(desk.on().ok());
        assertEquals(1, lights.get());
    }

    @Test void 새_상주는_꺼진_채_남은_패널을_켠다() throws Exception {
        file = "off - 1\n";
        guardLooks = 3;
        desk.recover();
        join();
        assertEquals(1, lights.get());
        assertEquals(List.of("recovered"), recorded);
    }

    @Test void 켜져_있던_패널은_건드리지_않는다() throws Exception {
        file = "on asked 1\n";
        desk.recover();
        join();
        assertEquals(0, lights.get());
    }
}
