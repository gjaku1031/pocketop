package io.github.gjaku1031.pocketop.screen.monitor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.screen.monitor.PhoneSide.Do;

import org.junit.jupiter.api.Test;

/** 모니터 쪽에서 열린 폰 화면을 옮기기와 포커스 되찾기: 오면 한 번, 끝없이 주고받지 않는다 */
class PhoneSideTest {
    private final PhoneSide side = new PhoneSide();

    @Test void 폰에_있으면_아무것도_하지_않는다() {
        assertEquals(Do.NOTHING, side.look(false, 0));
        assertEquals(Do.NOTHING, side.look(false, 1));
    }

    @Test void 모니터에_오면_한_번만_옮긴다() {
        assertEquals(Do.MOVE, side.look(true, 0));
        assertEquals(Do.NOTHING, side.look(true, 10));   // 옮겨지는 사이의 부름
        assertEquals(Do.NOTHING, side.look(false, 20));
        assertEquals(Do.MOVE, side.look(true, 5_000));   // 사람이 DeX 에서 다시 눌렀다
    }

    @Test void 안드로이드가_자꾸_돌려보내면_그만두고_알린다() {
        for (int i = 0; i < PhoneSide.LIMIT; i++) {
            assertEquals(Do.MOVE, side.look(true, i * 100));
            side.look(false, i * 100 + 50);
        }
        assertEquals(Do.TELL, side.look(true, 1_000));
        assertEquals(Do.NOTHING, side.look(true, 1_100));   // 알리는 것도 한 번
        side.look(false, 1_200);
        assertEquals(Do.MOVE, side.look(true, PhoneSide.WINDOW_MS * 2));
    }

    @Test void 닫힌_화면이_모니터에서_다시_열리면_새로_옮긴다() {
        assertEquals(Do.MOVE, side.look(true, 0));
        side.closed();
        assertEquals(Do.MOVE, side.look(true, 100));
    }

    @Test void 포커스_되찾기도_횟수를_넘지_않는다() {
        for (int i = 0; i < PhoneSide.LIMIT; i++) assertTrue(side.claim(i));
        assertFalse(side.claim(PhoneSide.LIMIT));
        assertTrue(side.claim(PhoneSide.WINDOW_MS + 100));
    }

    @Test void 화면을_닫을_때마다_잃어도_바로_되찾는다() {
        for (long t = 0; t < 30_000; t += 3_000) assertEquals(0, side.bring(t));
    }

    @Test void 되찾자마자_잃기를_되풀이하면_사이가_늘어난다() {
        long now = 0, last = 0;
        int calls = 0;
        for (; now < 600_000; now += 200) {   // 되찾으면 0.2초 만에 또 잃는다
            if (side.bring(now) > 0) continue;
            assertTrue(now - last <= PhoneSide.BRING_MAX_MS + 200);
            last = now;
            calls++;
        }
        assertTrue(calls < 20, "10분에 " + calls + "번");
    }

    /** 이때들에 잃으면 되찾기까지 가장 오래 걸린 시간 (ms). 앱처럼 잃은 지 0.15초 뒤에 보고, 기다리라면 그만큼 뒤에 다시 본다 */
    private long longest(long... lost) {
        long worst = 0, back = 0;
        for (long at : lost) {
            if (at < back) continue;   // 아직 되찾지 못했다
            long now = at + 150, wait;
            while ((wait = side.bring(now)) > 0) now += wait;
            worst = Math.max(worst, now - at);
            back = now;
        }
        return worst;
    }

    @Test void 처음_둘만_잇달고_뒤가_뜸하면_오래_기다리지_않는다() {
        long worst = longest(1_000, 1_600, 3_500, 7_000, 14_000, 30_000, 60_000, 66_000);
        assertTrue(worst <= PhoneSide.BRING_MS, worst + "ms");
    }

    @Test void 사이가_늘어난_뒤에도_한동안_지켰으면_바로_되찾는다() {
        long now = 0;
        for (int i = 0; i < 5; i++) { long wait = side.bring(now); now += wait > 0 ? wait : 200; }
        long held = now + 60_000;
        assertEquals(0, side.bring(held));
        assertEquals(0, side.bring(held + PhoneSide.SOON_MS));
    }

    /** 오래 지켰으면 늘어난 사이도 처음으로 돌아간다. 아니면 그 뒤 한 번 더 잃었을 때 몇 초씩 키보드가 먹지 않는다 */
    @Test void 한동안_지킨_뒤에는_또_잃어도_처음의_사이만_기다린다() {
        long now = 0, wait;
        while ((wait = side.bring(now)) <= 2 * PhoneSide.BRING_MS) now += wait > 0 ? wait : 200;   // 사이가 늘어날 때까지
        now += wait;
        assertEquals(0, side.bring(now));
        long held = now + 60_000;
        assertEquals(0, side.bring(held));
        assertTrue(side.bring(held + 200) <= PhoneSide.BRING_MS);
    }

    @Test void 기다리는_사이에_사람이_되찾으면_처음부터_센다() {
        side.bring(0);
        side.bring(1_000);
        assertTrue(side.bring(1_200) > PhoneSide.BRING_MS);   // 사이가 늘었다
        side.focused();
        assertEquals(0, side.bring(1_300));
        assertTrue(side.bring(1_400) <= PhoneSide.BRING_MS);
    }

    @Test void 되찾아서_얻은_포커스는_사람이_되찾은_것이_아니다() {
        side.bring(0);
        side.focused();
        side.bring(200);
        side.bring(1_000);
        side.focused();
        assertTrue(side.bring(1_200) > PhoneSide.BRING_MS);
    }

    @Test void 모니터를_다시_꽂으면_처음부터_센다() {
        for (long t = 0; t < 30_000; t += 200) side.bring(t);
        side.calm();
        assertEquals(0, side.bring(30_000));
        assertTrue(side.bring(30_200) <= PhoneSide.BRING_MS);
    }
}
