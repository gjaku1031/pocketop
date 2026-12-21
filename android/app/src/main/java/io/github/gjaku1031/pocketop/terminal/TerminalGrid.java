package io.github.gjaku1031.pocketop.terminal;

/**
 * 터미널 화면 픽셀 크기 → 열·행. 폰 터미널이 쓴다.
 * 남는 픽셀은 버리고(칸이 잘려 보이지 않게), 너무 작아도 2×2 는 남긴다(셸이 0 열을 받지 않게).
 */
public final class TerminalGrid {
    public static final int MIN = 2;

    private TerminalGrid() { }

    /**
     * 화면 픽셀 크기에 들어가는 열·행을 센다.
     *
     * @param w     화면 너비 (픽셀)
     * @param h     화면 높이 (픽셀)
     * @param cellW 칸 너비 (픽셀)
     * @param lineH 줄 높이 (픽셀)
     * @return {열, 행} (각각 {@value #MIN} 이상). 크기가 아직 없으면(0 이하) null
     */
    public static int[] of(int w, int h, float cellW, int lineH) {
        if (w <= 0 || h <= 0 || cellW <= 0 || lineH <= 0) return null;
        return new int[]{Math.max(MIN, (int) (w / cellW)), Math.max(MIN, h / lineH)};
    }
}
