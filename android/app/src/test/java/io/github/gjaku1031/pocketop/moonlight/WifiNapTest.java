package io.github.gjaku1031.pocketop.moonlight;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/**
 * 와이파이 쉼 알아보기 (#305, F-36): 프레임 흐름(PC 시각·받은 시각)을 지어 넣고 구멍·박자·머리줄을 본다.
 * 머리줄까지의 길(소식 → 글 → 5분 뒤 사라짐)은 {@link MoonlightStreamTest}.
 */
class WifiNapTest {
    /** 60fps 로 secs 초 동안 보낸 프레임: PC 는 16ms 마다 찍고, 폰은 3ms 뒤에 받되 naps 의 [시작 ms, 길이 ms] 동안은 못 받고 끝에 몰아 받는다 */
    private static long[][] stream(double secs, long[]... naps) {
        int n = (int) (secs * 60);
        long[] pc = new long[n], got = new long[n];
        for (int i = 0; i < n; i++) {
            pc[i] = 1_000_000 + i * 16L;
            long t = 5_000 + i * 16L + 3;
            for (long[] nap : naps) if (t >= nap[0] && t < nap[0] + nap[1]) t = nap[0] + nap[1] + (t - nap[0]) / 40;   // 쉼 끝에 몰림
            got[i] = t;
        }
        return new long[][]{pc, got};
    }

    /** start 부터 every ms 마다 len ms 쉼 count 번 */
    private static long[][] naps(long start, long every, long len, int count) {
        long[][] out = new long[count][];
        for (int k = 0; k < count; k++) out[k] = new long[]{start + k * every, len};
        return out;
    }

    private static List<WifiNap.Hole> holes(long[][] s) { return WifiNap.holes(s[0], s[1]); }

    @Test void 고른_흐름에는_구멍이_없다() {
        assertTrue(holes(stream(20)).isEmpty());
    }

    @Test void 받음만_빈_자리가_구멍이다() {
        List<WifiNap.Hole> h = holes(stream(10, new long[]{8_000, 220}));
        assertEquals(1, h.size());
        assertTrue(h.get(0).lengthMs >= 200 && h.get(0).lengthMs <= 240, "길이 " + h.get(0).lengthMs);
    }

    @Test void PC_도_쉰_자리는_구멍이_아니다() {
        // 멈춘 화면: PC 가 300ms 동안 보내지 않았고 받음도 그만큼 빈다
        long[] pc = {1000, 1016, 1316, 1332}, got = {5000, 5016, 5316, 5332};
        assertTrue(WifiNap.holes(pc, got).isEmpty());
        // 시각을 모르는 짝은 건너뛴다
        assertTrue(WifiNap.holes(new long[]{1000, 0}, new long[]{5000, 5300}).isEmpty());
    }

    @Test void 너무_짧거나_긴_구멍은_세지_않는다() {
        assertTrue(holes(stream(10, new long[]{8_000, 100})).isEmpty(), "0.1초: 망 흔들림");
        assertTrue(holes(stream(10, new long[]{8_000, 1_600})).isEmpty(), "1.6초: 훑기 (F-34)");
    }

    @Test void 두_초_박자로_네_번이면_와이파이_쉼() {
        // F-36: 2.048초 간격으로 0.22~0.31초
        WifiNap.Run r = WifiNap.napRun(holes(stream(30, naps(8_000, 2_048, 230, 5))));
        assertNotNull(r);
        assertEquals(5, r.count);
        assertTrue(r.toString().contains("5번"), r.toString());
        assertNotNull(WifiNap.napRun(holes(stream(30, naps(8_000, 2_290, 260, 4)))), "12-02 의 가장 긴 간격 2.29초");
    }

    @Test void 세_번뿐이거나_박자가_없으면_아니다() {
        assertNull(WifiNap.napRun(holes(stream(30, naps(8_000, 2_048, 230, 3)))), "세 번: 혼잡한 망의 우연과 가르지 못한다 (#416)");
        assertNull(WifiNap.napRun(holes(stream(30, naps(8_000, 1_000, 230, 5)))), "1초 간격");
        assertNull(WifiNap.napRun(holes(stream(30, naps(8_000, 2_600, 230, 5)))), "2.6초 간격: 실측(2.05~2.29)보다 넓다");
        assertNull(WifiNap.napRun(holes(stream(30, naps(8_000, 4_000, 230, 5)))), "4초 간격");
        assertNull(WifiNap.napRun(holes(stream(30, new long[]{8_000, 230}, new long[]{10_048, 230}, new long[]{12_096, 230},
                new long[]{16_000, 230}))), "네 번째가 박자 밖");
    }

    @Test void PC_가_같은_박자로_멈추면_와이파이_쉼이_아니다() {
        // PC 가 2.05초마다 230ms 씩 보내지 않았다: PC 간격도 받음 간격도 같이 길다 (망이 아니라 PC 쪽)
        int n = 30 * 60;
        long[] pc = new long[n], got = new long[n];
        long t = 0;
        for (int i = 0; i < n; i++) {
            long step = 16;
            if (i > 0 && (t + 16) / 2_050 != t / 2_050) step = 230;
            t += step;
            pc[i] = 1_000_000 + t;
            got[i] = 5_000 + t + 3;
        }
        assertTrue(WifiNap.holes(pc, got).isEmpty());
        assertNull(WifiNap.napRun(WifiNap.holes(pc, got)));
    }

    @Test void 눈은_새로_본_것만_답한다() {
        WifiNap.Watch w = new WifiNap.Watch();
        long[][] first = stream(30, naps(8_000, 2_048, 230, 4));
        assertNotNull(w.see(holes(first)));
        assertNull(w.see(holes(first)), "같은 구간을 10초 뒤 다시 보아도 답하지 않는다");
        // 쉼이 이어져 구멍이 더 생겼다: 다시 답한다 (머리줄 글이 남게)
        assertNotNull(w.see(holes(stream(30, naps(8_000, 2_048, 230, 5)))));
        assertNull(w.see(new ArrayList<>()));
    }

    @Test void 머리줄은_마지막으로_본_뒤_1분() {
        assertEquals(60_000, WifiNap.SHOW_MS);
        WifiNap.Notice n = new WifiNap.Notice(WifiNap.SHOW_MS);
        assertFalse(n.showing(0));
        long t = 1_000_000_000L;
        n.seen(t);
        assertTrue(n.showing(t));
        assertTrue(n.showing(t + 59_999));
        assertFalse(n.showing(t + 60_000));
        n.seen(t + 50_000);
        assertTrue(n.showing(t + 109_999), "그사이 또 봤으면 그때부터 1분");
        assertFalse(n.showing(t + 110_000));
    }
}
