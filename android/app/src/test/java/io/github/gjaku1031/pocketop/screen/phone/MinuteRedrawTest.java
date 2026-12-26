package io.github.gjaku1031.pocketop.screen.phone;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** 알림 목록의 1분 예약은 늘 하나뿐이고 화면과 함께 없어진다 */
class MinuteRedrawTest {
    private final List<Runnable> queue = new ArrayList<>();
    private final List<Long> delays = new ArrayList<>();
    private final MinuteRedraw minute = new MinuteRedraw(new MinuteRedraw.Later() {
        @Override public void post(Runnable r, long ms) { queue.add(r); delays.add(ms); }
        @Override public void drop(Runnable r) { queue.remove(r); }
    });

    /** 목록 하나: 그릴 때마다 다음 1분을 스스로 건다 (PhoneWidgets 의 알림 목록과 같은 꼴) */
    private Runnable list(String name, List<String> drawn) {
        Runnable[] draw = {null};
        draw[0] = () -> { drawn.add(name); minute.next(0, draw[0]); };
        return draw[0];
    }

    private void minutePasses() {
        List<Runnable> now = new ArrayList<>(queue);
        queue.clear();
        now.forEach(Runnable::run);
    }

    @Test void 칸을_껐다_켜도_예약은_새_목록의_것_하나() {
        List<String> drawn = new ArrayList<>();
        minute.start();
        list("옛 목록", drawn).run();
        minute.clear();   // 칸을 끈다
        assertEquals(0, queue.size());
        list("새 목록", drawn).run();
        drawn.clear();
        minutePasses();
        minutePasses();
        assertEquals(List.of("새 목록", "새 목록"), drawn);
        assertEquals(1, queue.size());
    }

    @Test void 지우지_않고_새_목록을_그려도_앞의_예약은_밀려난다() {
        List<String> drawn = new ArrayList<>();
        minute.start();
        list("옛 목록", drawn).run();
        list("새 목록", drawn).run();
        assertEquals(1, queue.size());
    }

    @Test void 화면이_숨으면_지우고_숨은_동안에는_걸지_않는다() {
        List<String> drawn = new ArrayList<>();
        minute.start();
        Runnable list = list("목록", drawn);
        list.run();
        minute.stop();
        assertEquals(0, queue.size());
        list.run();
        assertEquals(0, queue.size());
    }

    @Test void 다음_분이_시작된_바로_뒤다() {
        minute.start();
        minute.next(5 * 60_000 + 12_000, () -> { });
        assertEquals(List.of(48_050L), delays);
    }
}
