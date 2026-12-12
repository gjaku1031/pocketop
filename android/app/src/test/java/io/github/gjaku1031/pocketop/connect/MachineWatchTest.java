package io.github.gjaku1031.pocketop.connect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** 상단 바 머신 칩의 박자 (#372): 모니터를 뺐다 다시 꽂아도(stop → start) 들여다보기가 다시 돈다 (#377) */
class MachineWatchTest {
    /** 손으로 돌리는 메인 줄: 늦춤은 무시하고 넣은 차례대로 */
    static final class FakeMain implements MachineWatch.Main {
        final List<Runnable> q = new ArrayList<>();
        @Override public void post(Runnable r) { q.add(r); }
        @Override public void postDelayed(Runnable r, long ms) { q.add(r); }
        @Override public void remove(Runnable r) { q.removeIf(x -> x == r); }
        /** 줄이 빌 때까지, 많아야 n 개 */
        void run(int n) { for (int i = 0; i < n && !q.isEmpty(); i++) q.remove(0).run(); }
    }

    /** 바깥 일은 그 자리에서 돈다 */
    static final class FakeIo implements MachineWatch.Io {
        String attached = "dev";
        int probes;
        @Override public String attached() { return attached; }
        @Override public MachineStats probe(String host, long deadlineMs) { probes++; return MachineStats.parse("@end"); }
        @Override public void target(Runnable r) { r.run(); }
        @Override public void probe(Runnable r) { r.run(); }
    }

    @Test
    void 붙은_머신이_그대로여도_다시_시작하면_들여다보기가_돈다() {
        FakeMain main = new FakeMain();
        FakeIo io = new FakeIo();
        MachineWatch w = new MachineWatch(main, io, () -> true, () -> { });
        w.start();
        main.run(20);
        assertEquals("dev", w.target());
        int before = io.probes;
        assertTrue(before > 0, "붙은 머신을 들여다봤다");

        w.stop();
        main.run(20);
        assertEquals(before, io.probes, "멈춘 동안은 들여다보지 않는다");

        w.start();
        main.run(20);
        assertTrue(io.probes > before, "다시 시작하면 같은 머신이어도 들여다본다");
    }

    @Test
    void 붙은_머신이_없으면_들여다보지_않는다() {
        FakeMain main = new FakeMain();
        FakeIo io = new FakeIo();
        io.attached = null;
        MachineWatch w = new MachineWatch(main, io, () -> true, () -> { });
        w.start();
        main.run(20);
        w.stop();
        w.start();
        main.run(20);
        assertEquals(0, io.probes);
    }
}
