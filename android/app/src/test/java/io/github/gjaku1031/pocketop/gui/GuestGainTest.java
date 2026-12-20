package io.github.gjaku1031.pocketop.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.media.VolumeSync;

import org.junit.jupiter.api.Test;

/** 게스트 출력 음량을 되돌리는 배수: 두 번 깎이지 않게, 바뀌는 사이에 커지지 않게 */
class GuestGainTest {
    private static final int N = VolumeSync.NORM;

    @Test void pulseaudio_의_세제곱_음량을_되돌린다() {
        assertEquals(1f, GuestGain.undo(N));
        assertEquals(8f, GuestGain.undo(N / 2), 1e-4);
        assertEquals(0f, GuestGain.undo(0), "0% 면 소리가 없다");
        // 되돌린 뒤 남는 것은 폰 음량뿐: pulse 가 곱한 (v/N)^3 와 곱하면 1
        for (int v = 1; v <= N * 3 / 2; v += 997) {
            double pulse = Math.pow((double) v / N, 3);
            assertEquals(1.0, pulse * GuestGain.undo(v), 1e-5, "날값 " + v);
        }
    }

    @Test void 올라가면_바로_따른다() {
        GuestGain g = new GuestGain();
        g.set(N / 2, 0);
        assertEquals(1f, g.factor(0), "내림은 아직");
        g.set(N, 10);
        assertEquals(1f, g.factor(10));
    }

    @Test void 내려가면_버퍼를_지날_때까지_기다린다() {
        GuestGain g = new GuestGain();
        g.set(N / 2, 1000);
        assertEquals(1f, g.factor(1000 + GuestGain.LOWER_AFTER_MS - 1), "아직 옛 음량의 소리일 수 있다: 크게 되돌리지 않는다");
        assertEquals(8f, g.factor(1000 + GuestGain.LOWER_AFTER_MS), 1e-4);
    }

    @Test void 끌어내리는_동안은_기다림이_다시_세어진다() {
        GuestGain g = new GuestGain();
        g.set(N * 3 / 4, 0);
        g.set(N / 2, 300);
        assertEquals(1f, g.factor(GuestGain.LOWER_AFTER_MS + 100), "마지막 내림에서 다시 센다");
        assertEquals(8f, g.factor(300 + GuestGain.LOWER_AFTER_MS), 1e-4);
    }

    @Test void 내림을_기다리는_중에_올라가면_내림은_버린다() {
        GuestGain g = new GuestGain();
        g.set(N / 2, 0);
        g.set(N * 3 / 4, 100);
        g.set(N, 200);
        assertEquals(1f, g.factor(10_000));
    }

    /**
     * 바뀌는 동안 소리(게스트가 곱한 것 × 되돌림)가 1 을 넘지 않는다. 앱이 아는 때는 둘이다:
     * 올림은 써 넣기 전에 알린다 (게스트보다 먼저), 내림은 게스트가 바뀐 뒤 읽어 알린다. 파이프·pulse 의 버퍼로 소리에는 100ms 늦게 실린다
     */
    @Test void 바뀌는_사이에도_소리가_커지지_않는다() {
        int[][] steps = {{N, N / 4}, {N / 4, N}, {N / 2, N / 3}, {N / 10, N / 2}, {N, N * 3 / 2}};
        long lag = 100;
        for (int[] st : steps) {
            boolean up = st[1] > st[0];
            for (long gap = 0; gap <= 300; gap += 50) {
                long known = up ? -gap : gap;   // 게스트가 바뀐 때가 0
                GuestGain g = new GuestGain();
                g.set(st[0], -10_000);
                boolean told = false;
                for (long t = -1000; t < 2000; t += 10) {
                    if (!told && t >= known) { g.set(st[1], t); told = true; }
                    int inStream = t >= lag ? st[1] : st[0];
                    double out = Math.pow((double) inStream / N, 3) * g.factor(t);
                    assertTrue(out <= 1.0001, "음량 " + st[0] + "→" + st[1] + " 앎 " + known + " 때 " + t + ": " + out);
                }
                assertEquals(1.0, Math.pow((double) st[1] / N, 3) * g.factor(5000), 1e-4, "끝에는 깎인 만큼 모두 되돌린다");
            }
        }
    }
}
