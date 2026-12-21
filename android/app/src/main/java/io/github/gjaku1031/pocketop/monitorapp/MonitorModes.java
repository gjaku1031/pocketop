package io.github.gjaku1031.pocketop.monitorapp;

/**
 * 모니터 모드 고르기: 지금 해상도의 모드 가운데 {@link #MAX_HZ} 이하로 주사율이 가장 높은 것.
 * 모니터 화면이 창에 원하는 모드로 걸고({@code MonitorPresentation.onCreate}), 같은 주사율을 우분투 GUI 화면이 바라는 주사율로 쓴다
 * ({@code MonitorPresentation.maxRefresh}: setFrameRate, 모니터 시계의 출발점. 지금 도는 주사율이 더 높으면 그쪽). 예전엔 PocketopActivity 와 MonitorPresentation 이
 * 같은 고르기를 따로 했다. 순수.
 * <p>
 * 삼성은 외부 모니터를 연결할 때의 모드(60Hz)에 묶어 두어(F-01) 여기서 고른 모드는 바라는 값일 뿐이다.
 * 게스트에 알리는 지금 도는 주사율은 따로 잰다 ({@code pacesetter.ActualRefresh}, F-26·F-39).
 */
public final class MonitorModes {
    /** 이보다 높은 주사율의 모드는 고르지 않는다 (옮기기 전 두 곳이 쓰던 상한 그대로) */
    static final float MAX_HZ = 120.5f;

    private MonitorModes() { }

    /**
     * 지금 해상도(curW x curH)인 모드 가운데 MAX_HZ 이하로 주사율이 가장 높은 것의 번호. 같은 주사율이면 앞의 것, 없으면 -1.
     * w·h·hz 는 같은 번호끼리 모드 하나 (Display.getSupportedModes 의 순서)
     *
     * @param curW 지금 해상도의 너비 (px)
     * @param curH 지금 해상도의 높이 (px)
     * @param w    모드마다의 너비 (px)
     * @param h    모드마다의 높이 (px)
     * @param hz   모드마다의 주사율 (Hz)
     * @return 고른 모드의 번호 (배열 자리). 맞는 것이 없으면 -1
     */
    public static int best(int curW, int curH, int[] w, int[] h, float[] hz) {
        int pick = -1;
        for (int i = 0; i < hz.length; i++)
            if (w[i] == curW && h[i] == curH && hz[i] <= MAX_HZ && (pick < 0 || hz[i] > hz[pick])) pick = i;
        return pick;
    }
}
