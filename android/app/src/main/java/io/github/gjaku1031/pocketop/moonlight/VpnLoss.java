package io.github.gjaku1031.pocketop.moonlight;

import java.util.Arrays;

/**
 * VPN 앱을 지나는 스트림이 나빠졌는지 (#64). VPN 앱이 우회를 허락하지 않으면 소켓을 와이파이에 묶지 못해 같은 집의 PC 로 가는 패킷도
 * VPN 앱을 지난다 ({@link StreamWay}). 그것만으로는 알리지 않고, 프레임 손실이 잦을 때만 폰 머리줄에 할 일을 한 줄 띄운다 (스트림마다 한 번).
 * <p>
 * 문턱은 잰 값에서: 같은 PC·120Hz 에서 손실이 VPN 을 지나지 않을 때 시간당 0.6번, 지날 때 12.6번이었다. {@value #WINDOW_MINUTES}분이면
 * 0.15번과 3.2번이라, {@value #LOSSES}번이면 평소에는 거의 걸리지 않고 (0.05%) 지날 때는 한 시간 안에 걸린다.
 * 와이파이 쉼과 겹친 손실은 세지 않는다: 그 까닭은 {@link WifiNap} 이 따로 알린다.
 * 안드로이드 클래스를 쓰지 않는다 (단위 시험).
 */
final class VpnLoss {
    private VpnLoss() { }

    static final int WINDOW_MINUTES = 15, LOSSES = 3;
    /** 머리줄 글을 두는 시간 (ms). 연결마다 한 번만 알리므로, 영상을 보다 폰을 볼 때 아직 남아 있을 만큼 */
    static final long SHOW_MS = 5 * 60_000;

    /** 연결 하나를 보는 눈 (통계 스레드만 쓴다). 10초마다 부른다 */
    static final class Watch {
        /** 최근 손실의 때 (ms), 오래된 것부터 돌려 쓴다. 0 은 빈칸 */
        private final long[] at = new long[LOSSES];
        private int next;
        private long seen;
        private boolean told;

        /**
         * @param nowMs  멈추지 않고 커지는 시계
         * @param losses 연결을 시작한 뒤의 손실 횟수 (이어서 잃은 프레임은 한 번)
         * @param napped 이 10초에 와이파이 쉼 같은 받음 구멍이 있었다
         * @return 지금 알린다. 연결마다 한 번만 true
         */
        boolean see(long nowMs, long losses, boolean napped) {
            long fresh = Math.max(0, losses - seen);
            seen = losses;
            if (told || napped || fresh == 0) return false;
            for (long i = 0; i < Math.min(fresh, LOSSES); i++) at[next++ % LOSSES] = nowMs;
            long oldest = Arrays.stream(at).min().getAsLong();
            told = oldest != 0 && nowMs - oldest <= WINDOW_MINUTES * 60_000L;
            return told;
        }
    }
}
