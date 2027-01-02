package io.github.gjaku1031.pocketop.screen.monitor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/** 앱의 화살표가 언제 어디에 보이는지: 데스크탑과 영상 위에는 없고, 안내와 모달 위에는 있다 */
class PocketopCursorTest {
    private final List<String> log = new ArrayList<>();

    /** 가짜 마우스: 자리·보임은 시험이 정한다 */
    private static final class FakePointer implements PocketopCursor.Pointer {
        float x = 100, y = 200;
        boolean visible = true;

        @Override public float x() { return x; }
        @Override public float y() { return y; }
        @Override public boolean visible() { return visible; }
        @Override public void keepInside(int w, int h) {
            x = Math.max(0, Math.min(w - 1, x));
            y = Math.max(0, Math.min(h - 1, y));
        }
    }

    /** 가짜 오버레이: 창의 투명 영역을 막았는지와 다시 그린 횟수를 적는다 */
    private final class FakeOverlay implements PocketopCursor.Overlay {
        int redraws;

        @Override public void cover(boolean on) { log.add(on ? "cover" : "uncover"); }
        @Override public void redraw() { redraws++; }
    }

    private final FakePointer pointer = new FakePointer();
    private final FakeOverlay overlay = new FakeOverlay();
    private float scale = 1f;
    private final PocketopCursor cursor = new PocketopCursor(pointer, () -> scale);

    /** 모니터 화면이 떴고 안내나 모달이 덮고 있다 */
    private void covered() {
        cursor.bind(overlay);
        log.clear();
        overlay.redraws = 0;
    }

    @Test void 안내나_모달이_덮은_동안은_화살표를_그린다() {
        cursor.bind(overlay);

        assertEquals(new PocketopCursor.Arrow(100, 200, 1f), cursor.arrow(true));
        assertEquals(List.of("cover"), log);
    }

    @Test void 커서가_안_보이면_그릴_것이_없고_창을_합성에서_뺀다() {
        pointer.visible = false;
        cursor.bind(overlay);

        assertNull(cursor.arrow(false));
        assertEquals(List.of("uncover"), log);
    }

    @Test void 데스크탑이_보이면_화살표가_없고_마우스가_움직여도_창을_다시_그리지_않는다() {
        covered();
        cursor.desktop(true);
        assertEquals(List.of("uncover"), log);
        assertNull(cursor.arrow(false));
        overlay.redraws = 0;

        for (int i = 1; i <= 100; i++) {
            pointer.x = 100 + i;
            cursor.update();
        }

        assertEquals(0, overlay.redraws);
        assertEquals(List.of("uncover"), log);
    }

    @Test void 데스크탑_위에_모달이_뜨면_지금_자리에_화살표가_나온다() {
        covered();
        cursor.desktop(true);
        pointer.x = 300;
        cursor.update();

        cursor.desktop(false);

        assertEquals(new PocketopCursor.Arrow(300, 200, 1f), cursor.arrow(true));
        assertEquals(List.of("uncover", "cover"), log);
    }

    @Test void 바뀔_때만_다시_그린다() {
        covered();
        cursor.update();
        assertEquals(0, overlay.redraws);

        pointer.x = 150;
        cursor.update();
        cursor.update();
        assertEquals(1, overlay.redraws);

        scale = 1.5f;
        cursor.update();
        assertEquals(2, overlay.redraws);
        assertEquals(new PocketopCursor.Arrow(150, 200, 1.5f), cursor.arrow(true));
        assertTrue(log.isEmpty());
    }

    @Test void 해상도가_줄면_화면_밖의_커서를_안으로_들인다() {
        pointer.x = 2500;
        pointer.y = 1400;
        covered();

        cursor.layout(1920, 1080);

        assertEquals(new PocketopCursor.Arrow(1919, 1079, 1f), cursor.arrow(true));
    }

    @Test void 배치_전의_크기_0_은_커서를_옮기지_않는다() {
        covered();
        cursor.layout(0, 0);
        assertEquals(new PocketopCursor.Arrow(100, 200, 1f), cursor.arrow(true));
    }

    @Test void 막지_않은_오버레이에_그릴_것이_오면_바로잡는다() {
        covered();
        assertEquals(new PocketopCursor.Arrow(100, 200, 1f), cursor.arrow(false));
        assertEquals(List.of("cover"), log);
    }

    @Test void 새_모니터_화면에는_처음부터_알리고_닫힌_화면은_건드리지_않는다() {
        covered();
        cursor.unbind();
        pointer.x = 300;
        cursor.update();
        assertEquals(0, overlay.redraws);
        assertTrue(log.isEmpty());

        FakeOverlay next = new FakeOverlay();
        cursor.bind(next);
        assertEquals(List.of("cover"), log);
        assertEquals(1, next.redraws);
    }
}
