package io.github.gjaku1031.pocketop;

import android.os.Handler;

import io.github.gjaku1031.pocketop.connect.AgentList;
import io.github.gjaku1031.pocketop.connect.AttachedMachine;
import io.github.gjaku1031.pocketop.connect.MachineLink;
import io.github.gjaku1031.pocketop.connect.PaneRows;
import io.github.gjaku1031.pocketop.guest.GuestWork;
import io.github.gjaku1031.pocketop.widget.WidgetEngine;
import io.github.gjaku1031.pocketop.widget.WidgetValue;

import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * 앱 원천 {@code panes} (#160): 붙은 머신의 에이전트 패널을 보이는 동안만 {@link #EVERY_MS} 마다 읽는다. 앞의 읽기가 끝난 뒤부터 센다.
 * 머신 칩과 알림이 쓰는 ssh 연결({@link MachineLink})을 같이 써서 매번 로그인하지 않는다. 붙은 머신이 없으면 파일만 본다: 꺼진 우분투를 깨우지 않는다.
 */
final class PaneSource implements WidgetEngine.Source {
    static final long EVERY_MS = 10_000;
    /** 다른 요청이 연결을 쥐고 있을 때 기다릴 만큼과, 답을 기다릴 만큼 ({@link MachineLink#tryAgents}) */
    private static final long WAIT_MS = 1_000, DEADLINE_MS = 5_000;
    private static final Executor IO = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "deck-panes");
        t.setDaemon(true);
        return t;
    });

    private final Handler h;
    /** 마지막으로 패널을 읽은 머신과, 그 뒤로 잇달아 못 읽은 수. {@link #IO} 만 */
    private String from;
    private int missed;

    PaneSource(Handler h) { this.h = h; }

    @Override public Runnable open(Consumer<WidgetValue> out) {
        boolean[] closed = {false};
        Runnable[] look = {null};
        look[0] = () -> IO.execute(() -> {
            WidgetValue v = read();
            h.post(() -> {
                if (closed[0]) return;
                if (v != null) out.accept(v);
                h.postDelayed(look[0], EVERY_MS);
            });
        });
        look[0].run();
        return () -> {
            closed[0] = true;
            h.removeCallbacks(look[0]);
        };
    }

    /** 지금 보일 것. 한 번 못 읽은 것은 null: 연결이 잠깐 바쁜 것으로 보던 목록을 지우지 않는다 */
    private WidgetValue read() {
        String machine = GuestWork.PROCESS.now() == null ? AttachedMachine.now() : null;
        if (machine == null) {
            from = null;
            return PaneRows.detached();
        }
        List<AgentList.Agent> agents = MachineLink.of(machine).tryAgents(WAIT_MS, DEADLINE_MS);
        if (agents == null) return machine.equals(from) && ++missed < 2 ? null : PaneRows.unread();
        from = machine;
        missed = 0;
        return PaneRows.of(agents);
    }
}
