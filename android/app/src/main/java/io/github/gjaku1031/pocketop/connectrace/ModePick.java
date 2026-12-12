package io.github.gjaku1031.pocketop.connectrace;

/**
 * 목표 모드 고르기 (#271): 모니터가 붙으며 잡은 모드(선호 모드)와 <b>같은 해상도</b>에서 목표 주사율에 가장 가까운 모드.
 * 번호를 정해 두지 않는다 — 모드 번호는 모니터·연결마다 다르다 (조사 4.2).
 * <ul>
 * <li>목표에서 {@link #TOLERANCE_HZ} 넘게 벗어난 모드는 고르지 않는다. 120 이 없는 모니터에서 144·100 을 걸면
 *   경주에 졌을 때 60Hz 로 그리는 SurfaceFlinger 와 배수가 맞지 않는다 (조사 3.5).</li>
 * <li>그 안에서는 지금 모드와 색 형식(YUV 여부)이 같은 쪽이 먼저다 — 링크가 이미 내고 있는 형식이다.</li>
 * <li>그다음은 목표와의 차가 작은 쪽, 끝으로 번호가 작은 쪽.</li>
 * </ul>
 * 표를 다 읽기 전에 멈출 수 있게 하나씩 받는다 ({@link #offer}): 경주의 틈은 6~17ms 이고 HAL 읽기 한 번이 0.1ms 쯤이라
 * 33개를 다 읽으면 틈의 절반을 쓴다.
 */
final class ModePick {
    /** 목표 주사율에서 이만큼까지 (119.88 같은 NTSC 꼴을 받는다) */
    static final double TOLERANCE_HZ = 1.0;
    /** 이 안이면 딱 맞는 것으로 보고 더 읽지 않는다 */
    static final double EXACT_HZ = 0.01;

    private final HalMode active;
    private final int targetHz;
    private int best = -1;
    private HalMode bestMode;

    ModePick(HalMode active, int targetHz) {
        this.active = active;
        this.targetHz = targetHz;
    }

    /** 지금 모드가 이미 목표다 (모니터의 선호 모드가 120Hz) */
    boolean already() { return off(active) <= TOLERANCE_HZ; }

    /** 모드 하나를 본다. 더 볼 것이 없으면 (딱 맞고 색 형식도 같음) true */
    boolean offer(int index, HalMode m) {
        if (m == null || !m.sameSize(active) || off(m) > TOLERANCE_HZ) return false;
        if (best < 0 || better(m, bestMode)) {
            best = index;
            bestMode = m;
        }
        return off(bestMode) <= EXACT_HZ && bestMode.yuv() == active.yuv();
    }

    /** 고른 번호 (없으면 -1) */
    int index() { return best; }
    HalMode mode() { return bestMode; }

    private double off(HalMode m) { return Math.abs(m.hz() - targetHz); }

    /** a 가 b 보다 낫다. 같으면 먼저 본 것(작은 번호)을 둔다 */
    private boolean better(HalMode a, HalMode b) {
        boolean ay = a.yuv() == active.yuv(), by = b.yuv() == active.yuv();
        if (ay != by) return ay;
        return off(a) < off(b);
    }
}
