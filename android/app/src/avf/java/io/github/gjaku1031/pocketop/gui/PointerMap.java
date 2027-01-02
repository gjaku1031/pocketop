package io.github.gjaku1031.pocketop.gui;

import io.github.gjaku1031.pocketop.phoneoutput.PhoneOutputLayout;

/**
 * 모니터 창과 폰 화면의 픽셀이 게스트 마우스의 몇 번째 칸인지. 게스트의 마우스는 데스크탑 전체를 가로세로 0~65535 로 본다
 * ({@code InputRecord.MOVE}): 화면이 하나면 그 화면이고, 둘이면 KWin 이 놓은 두 화면을 모두 담는 사각형이다. 순수 계산 (단위 시험)
 */
final class PointerMap {
    private final ScreenFit fit;
    private final PhoneOutputLayout both;
    private final int phoneW, phoneH;

    /**
     * @param fit    모니터 창과 게스트 그림
     * @param layout KWin 이 놓은 배치 (논리 좌표). 둘째가 꺼져 있거나 아직 모르면 null
     * @param phoneW 둘째 화면의 너비 (px)
     * @param phoneH 높이
     */
    PointerMap(ScreenFit fit, PhoneOutputLayout layout, int phoneW, int phoneH) {
        this.fit = fit;
        both = layout != null && layout.enabled && phoneW > 0 && phoneH > 0 ? layout : null;
        this.phoneW = phoneW;
        this.phoneH = phoneH;
    }

    /** 모니터 창의 픽셀 → {가로 칸, 세로 칸} */
    int[] monitor(int px, int py) {
        if (both == null) return new int[] {fit.x(px), fit.y(py)};
        return desktop(both.monitorX + fit.alongX(px) * both.monitorW, both.monitorY + fit.alongY(py) * both.monitorH);
    }

    /** 둘째 화면의 픽셀 → {가로 칸, 세로 칸}. 둘째가 놓인 자리를 모르면 null */
    int[] phone(int px, int py) {
        if (both == null) return null;
        return desktop(both.phoneX + along(px, phoneW) * both.phoneW, both.phoneY + along(py, phoneH) * both.phoneH);
    }

    private static double along(int px, int size) { return (Math.max(0, Math.min(size - 1, px)) + 0.5) / size; }

    /** KWin 은 칸에 사각형의 크기를 곱하기만 한다. 왼쪽 위는 늘 0,0 이라 더하지 않는다 */
    private int[] desktop(double x, double y) {
        return new int[] {units(x, Math.max(both.monitorX + both.monitorW, both.phoneX + both.phoneW)),
                units(y, Math.max(both.monitorY + both.monitorH, both.phoneY + both.phoneH))};
    }

    private static int units(double at, int size) { return (int) Math.max(0, Math.min(ScreenFit.UNITS - 1, at * ScreenFit.UNITS / size)); }
}
