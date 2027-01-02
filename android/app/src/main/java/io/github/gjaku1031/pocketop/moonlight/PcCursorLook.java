package io.github.gjaku1031.pocketop.moonlight;

/**
 * 영상에 PC 커서가 보이는지를 영상 조각 셋으로 가른다 (F-35, UPSTREAM.md U-81). 안드로이드 클래스를 쓰지 않는다 (단위 테스트).
 * <p>
 * Apollo 는 PC 커서를 영상에 합칠지({@code display_cursor})를 뒤집기만 받고 지금 값을 알려 주지 않는다. 그래서 Pocketop 이
 * 영상을 직접 본다: PC 커서 끝 둘레의 같은 사각형을 세 번 읽는다 — a: 제자리, b: PC 커서만 몇 px 옮긴 뒤, c: 제자리로 되돌린 뒤.
 * PC 커서가 영상에 있으면 a 와 b 사이에서 그 커서만큼의 화소가 바뀌고, 없으면 바뀌는 것이 없다. a 와 c 가 다르면 그동안
 * 화면이 스스로 바뀐 것이라(영상 재생·애니메이션·호버가 남음) 알 수 없다고 한다. 바뀐 화소가 사각형 가장자리에 닿아도
 * 커서보다 큰 것이 바뀐 것이라(버튼 호버 등) 알 수 없다고 한다.
 * <p>
 * Pocketop 커서는 영상 위의 다른 레이어라 읽는 영상에 들어 있지 않다.
 */
final class PcCursorLook {
    enum Look {
        /** PC 커서가 영상에 있다 */
        VISIBLE,
        /** PC 커서가 영상에 없다 */
        HIDDEN,
        /** 알 수 없다: 화면이 스스로 바뀌었거나, 바뀐 것이 커서보다 크거나, 커서라기엔 너무 적게 바뀌었다 */
        UNSURE
    }

    /** 화소 하나가 바뀌었다고 볼 채널(R·G·B) 차. 정지 화면의 인코더 잡음은 이보다 훨씬 작다 */
    static final int DIFF = 48;
    /** 커서가 움직였다고 볼 바뀐 화소 수. Windows 기본 화살표(100%, 12×19)를 몇 px 옮기면 백 개 넘게 바뀐다 */
    static final int CURSOR_MIN = 24;
    /** 그대로라고 볼 바뀐 화소 수의 상한 */
    static final int NOISE_MAX = 6;
    /** 가장자리로 보는 폭 (화소): 바뀐 화소가 여기 닿으면 커서보다 큰 것이 바뀌었다 */
    static final int EDGE = 3;

    private PcCursorLook() {}

    /** a·b·c 는 같은 크기(w×h)의 ARGB 화소 */
    static Look of(int[] a, int[] b, int[] c, int w, int h) {
        if (a == null || b == null || c == null || a.length != w * h || b.length != a.length || c.length != a.length) return Look.UNSURE;
        if (changed(a, c, w, h, false) > NOISE_MAX) return Look.UNSURE;
        int moved = changed(a, b, w, h, false);
        if (moved <= NOISE_MAX) return Look.HIDDEN;
        if (moved < CURSOR_MIN || changed(a, b, w, h, true) > 0) return Look.UNSURE;
        return Look.VISIBLE;
    }

    /** 바뀐 화소 수. edgeOnly 면 가장자리 띠 안의 것만 센다 */
    static int changed(int[] x, int[] y, int w, int h, boolean edgeOnly) {
        int n = 0;
        for (int row = 0; row < h; row++) {
            boolean edgeRow = row < EDGE || row >= h - EDGE;
            for (int col = 0; col < w; col++) {
                if (edgeOnly && !edgeRow && col >= EDGE && col < w - EDGE) continue;
                int p = x[row * w + col], q = y[row * w + col];
                if (Math.abs(((p >> 16) & 0xff) - ((q >> 16) & 0xff)) > DIFF
                        || Math.abs(((p >> 8) & 0xff) - ((q >> 8) & 0xff)) > DIFF
                        || Math.abs((p & 0xff) - (q & 0xff)) > DIFF) n++;
            }
        }
        return n;
    }
}
