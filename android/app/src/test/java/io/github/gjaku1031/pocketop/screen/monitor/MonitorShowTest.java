package io.github.gjaku1031.pocketop.screen.monitor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.pacesetter.Monitor;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** 모니터 화면 띄우기 예약 (#353): 예약이 겹치지 않아 Presentation 을 한 번만 만든다 */
class MonitorShowTest {
    /** Handler 처럼: 지우기는 같은 객체만 지운다 */
    private final List<Runnable> pending = new ArrayList<>();
    private final List<Long> delays = new ArrayList<>();
    private int shows;
    private Monitor.Seen plugged;
    private final Monitor monitor = new Monitor(() -> plugged);
    private final MonitorShow show = new MonitorShow(new MonitorShow.Timer() {
        @Override public void post(Runnable r, long ms) { pending.add(r); delays.add(ms); }
        @Override public void remove(Runnable r) { pending.removeIf(p -> p == r); }
    }, () -> shows++);

    { monitor.listen(() -> show.changed(monitor, false)); }

    private void plug(Monitor.Seen s) {
        plugged = s;
        monitor.displaysChanged();
    }

    private void runAll() {
        List<Runnable> now = new ArrayList<>(pending);
        pending.clear();
        now.forEach(Runnable::run);
    }

    @Test
    void 꽂고_켜지고_모드가_바뀌어도_예약은_하나() {
        // 꺼진 채 붙고(폰 화면이 막 켜지는 중), 켜지고, 모드가 바뀐다: 예전에는 500·300ms 예약이 둘 다 남아 두 번 띄웠다
        plug(new Monitor.Seen(2, "DELL", false, 1, 60f));
        plug(new Monitor.Seen(2, "DELL", true, 1, 60f));
        plug(new Monitor.Seen(2, "DELL", true, 3, 120f));
        assertEquals(1, pending.size());
        assertEquals(List.of(MonitorShow.PLUG_MS, MonitorShow.WAKE_MS), delays);

        runAll();
        assertEquals(1, shows);
    }

    @Test
    void 다시_띄우기가_앞_예약을_지운다() {
        plug(new Monitor.Seen(2, "DELL", true, 1, 60f));
        show.later(MonitorShow.RETRY_MS);   // 띄우기 실패 뒤 다시
        show.later(MonitorShow.RETRY_MS);
        assertEquals(1, pending.size());
        runAll();
        assertEquals(1, shows);
    }

    @Test
    void 빼면_예약을_지운다() {
        plug(new Monitor.Seen(2, "DELL", true, 1, 60f));
        plug(null);
        assertTrue(pending.isEmpty());
    }

    @Test
    void 빼고_다시_꽂으면_한_번() {
        plug(new Monitor.Seen(2, "DELL", true, 1, 60f));
        runAll();
        plug(null);
        plug(new Monitor.Seen(3, "DELL", true, 1, 60f));
        runAll();
        assertEquals(2, shows, "꽂을 때마다 한 번");
    }

    @Test
    void 그만둔_뒤에는_없음을_알고_예약이_있거나_떠_있으면_아니다() {
        assertFalse(show.missing(monitor, false));   // 모니터가 없다
        plug(new Monitor.Seen(2, "DELL", true, 1, 60f));
        assertFalse(show.missing(monitor, false));   // 곧 띄운다
        show.cancel();   // 띄우려다 실패하고 그만둠
        assertTrue(show.missing(monitor, false));
        assertFalse(show.missing(monitor, true));
        plug(new Monitor.Seen(2, "DELL", false, 1, 60f));
        assertFalse(show.missing(monitor, false));   // 꺼진 모니터에는 켜질 때 띄운다
    }
}
