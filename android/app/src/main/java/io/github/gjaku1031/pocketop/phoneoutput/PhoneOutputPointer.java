package io.github.gjaku1031.pocketop.phoneoutput;

/**
 * 두 출력에 걸친 마우스 자리. 모니터 위의 자리는 지금처럼 마우스 쪽({@code MouseController})이 쥐고, 여기는 마우스가
 * 폰 출력으로 넘어갔는지와 그 안의 자리를 쥔다. 옮긴 자리가 다른 출력 안이면 넘어가고, 어느 출력도 아니면 있던 출력의
 * 가장자리에서 멈춘다 (맥·윈도우의 여러 모니터와 같다). 컴포지터의 phone_layout.c 와 같은 규칙이다. 순수 계산, 메인 스레드.
 */
public final class PhoneOutputPointer {
    /** 한 번 옮긴 결과: 마우스가 있는 출력과 그 출력 안의 자리 (게스트 픽셀) */
    public static final class Spot {
        /** true 면 폰 출력 위 */
        public final boolean phone;
        public final float x, y;

        Spot(boolean phone, float x, float y) {
            this.phone = phone;
            this.x = x;
            this.y = y;
        }
    }

    /** 켜져 있는 배치. 꺼져 있으면 null */
    private PhoneOutputLayout layout;
    private boolean onPhone;
    private float phoneX, phoneY;

    /**
     * 배치가 바뀌었다 (켜짐·꺼짐·자리·크기).
     *
     * @param l 새 배치. null 이거나 꺼진 배치면 마우스는 모니터로 돌아온다
     */
    public void layout(PhoneOutputLayout l) {
        layout = l != null && l.enabled ? l : null;
        if (layout == null) { onPhone = false; return; }
        phoneX = clamp(phoneX, layout.phoneW);
        phoneY = clamp(phoneY, layout.phoneH);
    }

    /** @return 폰 출력이 켜져 있어 마우스가 넘어갈 수 있으면 true */
    public boolean active() { return layout != null; }

    /** @return 마우스가 폰 출력 위에 있으면 true */
    public boolean onPhone() { return onPhone; }

    /** @return 폰 출력 안의 가로 자리 (게스트 픽셀). {@link #onPhone} 일 때만 뜻이 있다 */
    public float phoneX() { return phoneX; }

    /** @return 폰 출력 안의 세로 자리 */
    public float phoneY() { return phoneY; }

    /** @return 폰 출력의 너비 (게스트 픽셀). 꺼져 있으면 0 */
    public int phoneW() { return layout == null ? 0 : layout.phoneW; }

    /** @return 폰 출력의 높이. 꺼져 있으면 0 */
    public int phoneH() { return layout == null ? 0 : layout.phoneH; }

    /** 마우스를 모니터로 돌려놓는다 (모니터 자리를 직접 찍었을 때, 모니터 앱이 바뀌었을 때) */
    public void home() { onPhone = false; }

    /**
     * 폰 화면을 손가락으로 눌렀다: 마우스는 그 자리로 간다.
     *
     * @param x 폰 출력 안의 가로 자리 (게스트 픽셀)
     * @param y 세로 자리
     */
    public void touch(float x, float y) {
        if (layout == null) return;
        onPhone = true;
        phoneX = clamp(x, layout.phoneW);
        phoneY = clamp(y, layout.phoneH);
    }

    /**
     * 마우스를 옮긴다.
     *
     * @param monitorX 지금 모니터 위의 가로 자리 (게스트 픽셀). 폰 위에 있는 동안에는 쓰지 않는다
     * @param monitorY 세로 자리
     * @param dx       가로 이동 (게스트 픽셀, 감도를 곱한 값)
     * @param dy       세로 이동
     * @return 옮긴 뒤의 자리. 폰 출력이 꺼져 있으면 null (부르는 쪽이 지금처럼 모니터 안에서 옮긴다)
     */
    public Spot move(float monitorX, float monitorY, float dx, float dy) {
        PhoneOutputLayout l = layout;
        if (l == null) return null;
        if (!onPhone) {
            float gx = l.monitorX + monitorX + dx, gy = l.monitorY + monitorY + dy;
            if (!l.inMonitor(gx, gy) && l.inPhone(gx, gy)) {
                onPhone = true;
                phoneX = gx - l.phoneX;
                phoneY = gy - l.phoneY;
                return new Spot(true, phoneX, phoneY);
            }
            return new Spot(false, clamp(monitorX + dx, l.monitorW), clamp(monitorY + dy, l.monitorH));
        }
        float gx = l.phoneX + phoneX + dx, gy = l.phoneY + phoneY + dy;
        if (!l.inPhone(gx, gy) && l.inMonitor(gx, gy)) {
            onPhone = false;
            return new Spot(false, gx - l.monitorX, gy - l.monitorY);
        }
        phoneX = clamp(phoneX + dx, l.phoneW);
        phoneY = clamp(phoneY + dy, l.phoneH);
        return new Spot(true, phoneX, phoneY);
    }

    private static float clamp(float v, int size) { return Math.max(0, Math.min(size - 1, v)); }
}
