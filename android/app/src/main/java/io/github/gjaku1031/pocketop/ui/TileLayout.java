package io.github.gjaku1031.pocketop.ui;

/**
 * 타일 격자의 자리 계산 ({@link TileGrid}, #464). 정사각형 타일을 줄마다 왼쪽부터 놓고 격자를 가로 가운데에 둔다.
 * <ul>
 * <li>열을 정하면(보통 3, 사용자 12-08 '한 줄에 셋') 그 열로 줄을 바꾼다. 줄이 {@code fitRows} 보다 많아지면 타일을 줄여 다 들어가게 한다
 *     (카메라가 여럿 붙은 카메라 페이지). 너비에도 맞춘다.</li>
 * <li>열을 정하지 않으면(0) 세로로 {@code fitRows} 줄이 꼭 들어가는 크기로 두고, 가로로는 들어가는 만큼 (문라이트 페이지 위 잡기 띠).</li>
 * </ul>
 * 안드로이드 클래스를 쓰지 않는다 (JVM 시험).
 */
public final class TileLayout {
    private TileLayout() { }

    /** 타일 사이 틈 (px): 높이의 3.5%, 적어도 14px (옛 TileGrid 와 같다) */
    static float gap(int h) { return Math.max(14, h * 0.035f); }

    /**
     * 타일 n 개의 자리. 돌려주는 배열은 타일마다 {왼쪽, 위, 한 변}. 크기를 아직 모르면(0) 빈 배열.
     * @param columns 한 줄의 타일 수 (0 이면 가로로 들어가는 만큼)
     * @param fitRows 세로로 꼭 들어가야 하는 줄 수 (타일 크기를 정한다)
     */
    public static float[][] place(int n, int w, int h, int columns, int fitRows) {
        if (n <= 0 || w <= 0 || h <= 0) return new float[0][];   // 아직 크기가 없다: 자리 없음
        float[][] out = new float[n][];
        float gap = gap(h);
        int cols, rows;
        float size;
        if (columns > 0) {
            cols = columns;
            rows = Math.max(fitRows, (n + cols - 1) / cols);
            size = Math.min((h - gap * (rows + 1)) / rows, (w - gap * (cols + 1)) / cols);
        } else {
            size = (h - gap * (fitRows + 1)) / fitRows;
            cols = Math.max(1, (int) ((w - gap) / (size + gap)));
        }
        size = Math.max(1, size);
        float gridW = size * cols + gap * (cols - 1);
        float x0 = (w - gridW) / 2f, y0 = gap;
        for (int i = 0; i < n; i++) {
            int r = i / cols, c = i % cols;
            out[i] = new float[]{x0 + c * (size + gap), y0 + r * (size + gap), size};
        }
        return out;
    }

    /** 끌던 타일의 가운데 (x, y) 를 놓을 칸: 가운데가 가장 가까운 칸. 타일 한 변보다 멀면 (격자 밖) -1 */
    static int nearest(float[][] cells, float x, float y) {
        int best = -1;
        double min = Double.MAX_VALUE;
        for (int i = 0; i < cells.length; i++) {
            float half = cells[i][2] / 2f;
            double d = Math.hypot(cells[i][0] + half - x, cells[i][1] + half - y);
            if (d <= cells[i][2] && d < min) { min = d; best = i; }
        }
        return best;
    }
}
