package io.github.gjaku1031.pocketop.pacesetter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** 모니터 module (#353): 가짜 DisplayManager 로 꽂기·빼기·기준 화면 바뀜이 구독자에게 한 번씩 가는지 */
class MonitorTest {
    private static final Monitor.Seen DELL = new Monitor.Seen(2, "DELL S2725DC", true, 1, 60f);

    /** 가짜 DisplayManager: 지금 꽂힌 Presentation 화면 하나 */
    private Monitor.Seen plugged;
    private final Monitor monitor = new Monitor(() -> plugged);
    private final List<String> heard = new ArrayList<>();

    { monitor.listen(() -> heard.add(monitor.connected() + " " + monitor.onPacesetter())); }

    private void plug(Monitor.Seen s) {
        plugged = s;
        monitor.displaysChanged();
    }

    @Test
    void 꽂기_기준_화면_빼기가_한_번씩_간다() {
        plug(DELL);
        monitor.pacesetter(PacesetterStatus.WORKING, 0);
        monitor.pacesetter(PacesetterStatus.APPLIED, 120);
        plug(null);
        // 빼자 기준 화면 일꾼이 NO_MONITOR 를 낸다: 이미 '모니터 아님' 이라 다시 알리지 않는다
        monitor.pacesetter(PacesetterStatus.NO_MONITOR, 0);

        assertEquals(List.of("true false", "true true", "false false"), heard);
    }

    @Test
    void 같은_화면_소식은_다시_알리지_않는다() {
        plug(DELL);
        monitor.displaysChanged();
        plug(new Monitor.Seen(2, "DELL S2725DC", true, 1, 60f));
        monitor.pacesetter(PacesetterStatus.NO_MONITOR, 0);
        monitor.pacesetter(PacesetterStatus.NO_MONITOR, 0);
        assertEquals(1, heard.size(), heard.toString());
    }

    @Test
    void 켜짐과_모드가_바뀌면_알린다() {
        plug(new Monitor.Seen(2, "DELL", false, 1, 60f));
        assertFalse(monitor.awake());
        plug(new Monitor.Seen(2, "DELL", true, 1, 60f));
        assertTrue(monitor.awake());
        plug(new Monitor.Seen(2, "DELL", true, 3, 120f));
        assertEquals(3, heard.size());
        assertEquals(2, monitor.displayId());
    }

    @Test
    void 거는_중에는_앞_판단을_쥔다() {
        plug(DELL);
        monitor.pacesetter(PacesetterStatus.APPLIED, 120);
        monitor.pacesetter(PacesetterStatus.WORKING, 0);
        assertTrue(monitor.onPacesetter(), "다시 거는 동안 SF 의 강제 지정은 그대로다 (#415)");
        assertEquals(120, monitor.sfHz());
        monitor.pacesetter(PacesetterStatus.FAILED, 0);
        assertFalse(monitor.onPacesetter());
        assertEquals(0, monitor.sfHz());

        monitor.pacesetter(PacesetterStatus.WORKING, 0);
        assertFalse(monitor.onPacesetter(), "처음 거는 중은 아직 폰이다");
    }

    @Test
    void 모니터가_없으면_걸림이어도_기준_화면은_폰이다() {
        monitor.pacesetter(PacesetterStatus.APPLIED, 120);
        assertFalse(monitor.onPacesetter());
        assertEquals(0, monitor.sfHz());
        assertTrue(heard.isEmpty(), "모니터가 없으면 보이는 것이 그대로다");
        plug(DELL);
        assertTrue(monitor.onPacesetter());
        assertEquals(1, heard.size(), "꽂기와 걸림이 한 소식");
    }

    @Test
    void 알리는_사이_구독자가_바꾸면_겹치지_않고_한_바퀴_더() {
        List<String> order = new ArrayList<>();
        // 기준 화면 일꾼처럼: 모니터가 꽂히면 곧바로 걸림을 낸다
        monitor.listen(() -> {
            order.add("일꾼 " + monitor.onPacesetter());
            if (monitor.connected() && !monitor.onPacesetter()) monitor.pacesetter(PacesetterStatus.APPLIED, 60);
        });
        monitor.listen(() -> order.add("뒤 " + monitor.onPacesetter()));
        plug(DELL);
        assertEquals(List.of("일꾼 false", "뒤 true", "일꾼 true", "뒤 true"), order);
    }
}
