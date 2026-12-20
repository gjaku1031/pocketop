package io.github.gjaku1031.pocketop.ui;

/**
 * 타일 격자의 자리 계산 ({@link TileGrid}). 정사각형 타일을 줄마다 왼쪽부터 놓고 격자를 가로 가운데에 둔다.
 * 크기는 세로로 {@code fitRows} 줄이 꼭 들어가고 너비에도 맞게. 줄이 그보다 많아지면 타일을 줄여 다 들어가게 한다 (카메라가 여럿 붙은 카메라 페이지).
 * 폰 화면의 오른쪽 칸을 끄면({@code wide}) 크기는 그대로 두고 넓어진 만큼 한 줄에 더 놓는다.
 * 안드로이드 클래스를 쓰지 않는다 (JVM 시험).
 */
public final class TileLayout {
    private TileLayout() { }

    /** 타일 사이 틈 (px): 높이의 3.5%, 적어도 14px (옛 TileGrid 와 같다) */
    static float gap(int h) { return Math.max(14, h * 0.035f); }

    /** 타일이 쓰는 너비: 오른쪽 칸이 보일 때 화면의 2/3 ({@code PhoneScreen} 의 나눔) */
    private static int beside(int w, boolean wide) { return wide ? w * 2 / 3 : w; }

    /** rows 줄이 들어가는 타일의 한 변 */
    private static float size(int w, int h, int columns, int rows, boolean wide) {
        float gap = gap(h);
        return Math.max(1, Math.min((h - gap * (rows + 1)) / rows, (beside(w, wide) - gap * (columns + 1)) / columns));
    }

    /**
     * 한 줄에 놓는 타일 수. 오른쪽 칸이 보이면 columns, 껐으면 그때의 크기로 들어가는 만큼: 넷이 2/3 에 들어가므로 어느 폰에서나 여섯은 된다.
     * 줄이 늘어 타일이 작아져도 이 수는 그대로다 (자리가 다시 나뉘지 않게)
     */
    static int columns(int w, int h, int columns, int fitRows, boolean wide) {
        if (!wide || w <= 0 || h <= 0) return columns;
        float gap = gap(h);
        return Math.max(columns, (int) ((w - gap) / (size(w, h, columns, fitRows, true) + gap)));   // 아직 자리를 잡는 중인 아주 좁은 너비
    }

    /** 타일 n 개를 옮길 수 있는 격자의 칸 수: 줄을 꽉 채우고 적어도 fitRows 줄 (끌어다 놓을 빈칸이 늘 있게). columns = 한 줄에 놓는 수 */
    static int cells(int n, int columns, int fitRows) { return Math.max(fitRows, (n + columns - 1) / columns) * columns; }

    /**
     * 타일 n 개의 자리. 돌려주는 배열은 타일마다 {왼쪽, 위, 한 변}. 크기를 아직 모르면(0) 빈 배열.
     * @param columns 오른쪽 칸이 보일 때 한 줄의 타일 수
     * @param fitRows 세로로 꼭 들어가야 하는 줄 수 (타일 크기를 정한다)
     * @param wide    오른쪽 칸을 껐다: w 가 화면 전체의 너비다
     */
    static float[][] place(int n, int w, int h, int columns, int fitRows, boolean wide) {
        if (n <= 0 || w <= 0 || h <= 0) return new float[0][];   // 아직 크기가 없다: 자리 없음
        float[][] out = new float[n][];
        float gap = gap(h);
        int across = columns(w, h, columns, fitRows, wide);
        float size = size(w, h, columns, Math.max(fitRows, (n + across - 1) / across), wide);
        float gridW = size * across + gap * (across - 1);
        float x0 = (w - gridW) / 2f, y0 = gap;
        for (int i = 0; i < n; i++) {
            int r = i / across, c = i % across;
            out[i] = new float[]{x0 + c * (size + gap), y0 + r * (size + gap), size};
        }
        return out;
    }

    /**
     * 머리줄에서 제목보다 높은 것의 위아래 바깥 여백 (0 이하): 이만큼 겹쳐 두면 그것이 있어도 머리줄이 제목의 높이다. 그래야 어느 페이지에서나 타일이 같은 크기다
     *
     * @param height 그것의 높이 (px)
     * @param title  제목 글의 높이 (px)
     * @return 위아래 여백 (px, 0 이하)
     */
    public static int tuck(int height, int title) { return -Math.max(0, (height - title + 1) / 2); }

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
