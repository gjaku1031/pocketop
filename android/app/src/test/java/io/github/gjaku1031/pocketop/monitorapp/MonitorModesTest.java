package io.github.gjaku1031.pocketop.monitorapp;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** 모니터 모드 고르기 (#165): 지금 해상도에서 120Hz 이하로 가장 높은 주사율 */
class MonitorModesTest {
    private static int best(int curW, int curH, float[][] modes) {
        int[] w = new int[modes.length], h = new int[modes.length];
        float[] hz = new float[modes.length];
        for (int i = 0; i < modes.length; i++) { w[i] = (int) modes[i][0]; h[i] = (int) modes[i][1]; hz[i] = modes[i][2]; }
        return MonitorModes.best(curW, curH, w, h, hz);
    }

    private static final float[][] MONITOR = {
            {2560, 1440, 60}, {2560, 1440, 120}, {1920, 1080, 144}, {2560, 1440, 144}, {1920, 1080, 60}};

    @Test void 지금_해상도에서_120Hz_이하로_가장_높은_것() {
        assertEquals(1, best(2560, 1440, MONITOR));
        assertEquals(4, best(1920, 1080, MONITOR));   // 144 는 상한을 넘는다
    }

    @Test void 같은_주사율이면_앞의_것() {
        assertEquals(0, best(2560, 1440, new float[][]{{2560, 1440, 120}, {2560, 1440, 120}}));
        assertEquals(1, best(2560, 1440, new float[][]{{2560, 1440, 59.94f}, {2560, 1440, 60}}));
    }

    @Test void 상한은_120_5Hz_까지() {
        assertEquals(1, best(2560, 1440, new float[][]{{2560, 1440, 60}, {2560, 1440, 120.5f}, {2560, 1440, 120.6f}}));
        assertEquals(-1, best(2560, 1440, new float[][]{{2560, 1440, 120.6f}}));
    }

    @Test void 고를_것이_없으면_없음() {
        assertEquals(-1, best(3840, 2160, MONITOR));
        assertEquals(-1, best(2560, 1440, new float[][]{{2560, 1440, 144}}));
        assertEquals(-1, best(2560, 1440, new float[0][]));
    }
}
