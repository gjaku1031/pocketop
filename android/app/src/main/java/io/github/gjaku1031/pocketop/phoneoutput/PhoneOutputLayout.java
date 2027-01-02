package io.github.gjaku1031.pocketop.phoneoutput;

import io.github.gjaku1031.pocketop.text.NotShown;

/**
 * 두 출력의 배치: 게스트 KWin 의 전체 좌표에서 모니터 출력(Virtual-1)과 폰 출력(Virtual-2)이 차지하는 사각형.
 * 게스트의 {@code pocketop-screens} 이 적는 한 줄을 읽는다
 * ("모니터x 모니터y 모니터너비 모니터높이 폰x 폰y 폰너비 폰높이 켜짐"). 자리는 쓰는 사람이 KDE 의 디스플레이 설정에서 정한다. 순수 값.
 */
public final class PhoneOutputLayout {
    /** 처음 놓을 때 두 출력 사이에 두는 틈 (논리 픽셀, 게스트의 {@code pocketop-screens} 와 같은 값. 까닭은 FINDINGS F-214, UPSTREAM.md U-76). 마우스는 건너뛴다 */
    static final int GAP = 2;

    public final int monitorX, monitorY, monitorW, monitorH;
    public final int phoneX, phoneY, phoneW, phoneH;
    /** 폰 출력이 켜져 있다 (KWin 이 그 출력을 쓴다) */
    public final boolean enabled;

    /**
     * 배치 하나 (KWin 전체 좌표).
     *
     * @param monitorX 모니터 출력의 왼쪽
     * @param monitorY 위쪽
     * @param monitorW 너비
     * @param monitorH 높이
     * @param phoneX   폰 출력의 왼쪽
     * @param phoneY   위쪽
     * @param phoneW   너비
     * @param phoneH   높이
     * @param enabled  폰 출력이 켜져 있다
     */
    public PhoneOutputLayout(int monitorX, int monitorY, int monitorW, int monitorH,
                             int phoneX, int phoneY, int phoneW, int phoneH, boolean enabled) {
        this.monitorX = monitorX; this.monitorY = monitorY; this.monitorW = monitorW; this.monitorH = monitorH;
        this.phoneX = phoneX; this.phoneY = phoneY; this.phoneW = phoneW; this.phoneH = phoneH;
        this.enabled = enabled;
    }

    /**
     * 게스트가 적은 한 줄을 읽는다.
     *
     * @param line 숫자 아홉 (빈칸으로 가름). 앞뒤 빈칸과 줄바꿈은 괜찮다
     * @return 배치. 줄이 없거나 숫자가 모자라거나 크기가 0 이하면 null
     */
    public static PhoneOutputLayout parse(String line) {
        if (line == null) return null;
        String[] f = line.trim().split("\\s+");
        if (f.length != 9) return null;
        int[] v = new int[9];
        try {
            for (int i = 0; i < 9; i++) v[i] = Integer.parseInt(f[i]);
        } catch (NumberFormatException e) {
            return null;
        }
        if (v[2] <= 0 || v[3] <= 0 || v[6] <= 0 || v[7] <= 0) return null;
        return new PhoneOutputLayout(v[0], v[1], v[2], v[3], v[4], v[5], v[6], v[7], v[8] != 0);
    }

    /** @return {@link #parse} 가 읽는 한 줄 */
    public String line() {
        return monitorX + " " + monitorY + " " + monitorW + " " + monitorH + " " + phoneX + " " + phoneY + " " + phoneW + " " + phoneH + " " + (enabled ? 1 : 0);
    }

    /**
     * @param x 전체 좌표의 가로 자리
     * @param y 세로 자리
     * @return 그 자리가 모니터 출력 안이면 true
     */
    public boolean inMonitor(float x, float y) {
        return x >= monitorX && y >= monitorY && x < monitorX + monitorW && y < monitorY + monitorH;
    }

    /**
     * @param x 전체 좌표의 가로 자리
     * @param y 세로 자리
     * @return 그 자리가 폰 출력 안이면 true
     */
    public boolean inPhone(float x, float y) {
        return x >= phoneX && y >= phoneY && x < phoneX + phoneW && y < phoneY + phoneH;
    }

    /**
     * @param x 전체 좌표의 가로 자리
     * @param y 세로 자리
     * @return 모니터 출력 안이거나 {@link #GAP} 안쪽으로 가까우면 true
     */
    boolean nearMonitor(float x, float y) { return near(x - monitorX, monitorW) && near(y - monitorY, monitorH); }

    /**
     * @param x 전체 좌표의 가로 자리
     * @param y 세로 자리
     * @return 폰 출력 안이거나 {@link #GAP} 안쪽으로 가까우면 true
     */
    boolean nearPhone(float x, float y) { return near(x - phoneX, phoneW) && near(y - phoneY, phoneH); }

    private static boolean near(float v, int size) { return v >= -GAP && v < size + GAP; }

    @Override public boolean equals(Object o) {
        if (!(o instanceof PhoneOutputLayout)) return false;
        PhoneOutputLayout l = (PhoneOutputLayout) o;
        return l.monitorX == monitorX && l.monitorY == monitorY && l.monitorW == monitorW && l.monitorH == monitorH
                && l.phoneX == phoneX && l.phoneY == phoneY && l.phoneW == phoneW && l.phoneH == phoneH && l.enabled == enabled;
    }

    @Override public int hashCode() {
        return java.util.Arrays.hashCode(new int[] {monitorX, monitorY, monitorW, monitorH, phoneX, phoneY, phoneW, phoneH, enabled ? 1 : 0});
    }

    @NotShown("로그")
    @Override public String toString() {
        return "모니터 " + monitorW + "x" + monitorH + "@" + monitorX + "," + monitorY
                + " 폰 " + phoneW + "x" + phoneH + "@" + phoneX + "," + phoneY + (enabled ? "" : " (꺼짐)");
    }
}
