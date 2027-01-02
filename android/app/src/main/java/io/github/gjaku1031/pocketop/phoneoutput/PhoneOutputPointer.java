package io.github.gjaku1031.pocketop.phoneoutput;

/**
 * 두 출력에 걸친 마우스 자리. 모니터 위의 자리는 마우스 쪽({@code MouseController})이 쥐고, 여기는 마우스가
 * 폰 출력으로 넘어갔는지와 그 안의 자리를 쥔다. 옮긴 자리가 다른 출력 안이거나 두 출력 사이의 좁은 틈이면 넘어가고, 어느 출력도 아니면 있던 출력의
 * 가장자리에서 멈춘다 (맥·윈도우의 여러 모니터와 같다). 넘어가는지는 여기서만 정한다: 데스크탑 서비스는 받은 자리를 그대로 쓴다.
 * <p>
 * 주고받는 자리는 두 출력의 픽셀이고 배치({@link PhoneOutputLayout})는 KWin 의 논리 좌표다. KDE 의 배율이 100% 가 아니면
 * 둘이 다르므로 출력마다 비율을 곱한다. 순수 계산, 메인 스레드.
 */
public final class PhoneOutputPointer {
    /** 한 번 옮긴 결과: 마우스가 있는 출력과 그 출력 안의 자리 (픽셀) */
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
    /** 두 출력의 크기 (픽셀) */
    private int monitorW, monitorH, phoneW, phoneH;
    private boolean onPhone;
    private float phoneX, phoneY;

    /**
     * 두 출력의 크기가 정해졌다. 모르면(0) 배치의 논리 크기와 같다고 친다.
     *
     * @param monitorW 모니터 출력의 너비 (픽셀)
     * @param monitorH 높이
     * @param phoneW   폰 출력의 너비 (픽셀)
     * @param phoneH   높이
     */
    public void pixels(int monitorW, int monitorH, int phoneW, int phoneH) {
        this.monitorW = monitorW;
        this.monitorH = monitorH;
        this.phoneW = phoneW;
        this.phoneH = phoneH;
        keepInside();
    }

    /**
     * 배치가 바뀌었다 (켜짐·꺼짐·자리·크기).
     *
     * @param l 새 배치. null 이거나 꺼진 배치면 마우스는 모니터로 돌아온다
     */
    public void layout(PhoneOutputLayout l) {
        layout = l != null && l.enabled ? l : null;
        if (layout == null) onPhone = false;
        keepInside();
    }

    /** @return 폰 출력이 켜져 있어 마우스가 넘어갈 수 있으면 true */
    public boolean active() { return layout != null; }

    /** @return 마우스가 폰 출력 위에 있으면 true */
    public boolean onPhone() { return onPhone; }

    /** @return 폰 출력 안의 가로 자리 (픽셀). {@link #onPhone} 일 때만 뜻이 있다 */
    public float phoneX() { return phoneX; }

    /** @return 폰 출력 안의 세로 자리 */
    public float phoneY() { return phoneY; }

    /**
     * 폰 화면을 손가락으로 눌렀다: 마우스는 그 자리로 간다.
     *
     * @param x 폰 출력 안의 가로 자리 (픽셀)
     * @param y 세로 자리
     */
    public void touch(float x, float y) {
        if (layout == null) return;
        onPhone = true;
        phoneX = clamp(x, phonePxW());
        phoneY = clamp(y, phonePxH());
    }

    /** 마우스를 모니터로 돌린다: 모니터의 자리를 바로 찍는 때 (모니터 모달 위에서 움직임, 명령). 모니터 위의 자리는 마우스 쪽이 쥔다 */
    public void toMonitor() { onPhone = false; }

    /**
     * 마우스를 옮긴다. 폰 위에서도 같은 손놀림이 데스크탑에서 같은 거리가 되게 한다.
     *
     * @param monitorX 지금 모니터 위의 가로 자리 (픽셀). 폰 위에 있는 동안에는 쓰지 않는다
     * @param monitorY 세로 자리
     * @param dx       가로 이동 (모니터 픽셀, 감도를 곱한 값)
     * @param dy       세로 이동
     * @return 옮긴 뒤의 자리. 폰 출력이 꺼져 있으면 null (부르는 쪽이 모니터 안에서만 옮긴다)
     */
    public Spot move(float monitorX, float monitorY, float dx, float dy) {
        PhoneOutputLayout l = layout;
        if (l == null) return null;
        // 픽셀 하나가 논리 좌표로 얼마인지
        float mx = (float) l.monitorW / monitorPxW(), my = (float) l.monitorH / monitorPxH();
        float px = (float) l.phoneW / phonePxW(), py = (float) l.phoneH / phonePxH();
        if (!onPhone) {
            float gx = l.monitorX + (monitorX + dx) * mx, gy = l.monitorY + (monitorY + dy) * my;
            if (!l.inMonitor(gx, gy) && l.nearPhone(gx, gy)) {
                onPhone = true;
                phoneX = clamp((gx - l.phoneX) / px, phonePxW());
                phoneY = clamp((gy - l.phoneY) / py, phonePxH());
                return new Spot(true, phoneX, phoneY);
            }
            return new Spot(false, clamp(monitorX + dx, monitorPxW()), clamp(monitorY + dy, monitorPxH()));
        }
        float gx = l.phoneX + phoneX * px + dx * mx, gy = l.phoneY + phoneY * py + dy * my;
        if (!l.inPhone(gx, gy) && l.nearMonitor(gx, gy)) {
            onPhone = false;
            return new Spot(false, clamp((gx - l.monitorX) / mx, monitorPxW()), clamp((gy - l.monitorY) / my, monitorPxH()));
        }
        phoneX = clamp((gx - l.phoneX) / px, phonePxW());
        phoneY = clamp((gy - l.phoneY) / py, phonePxH());
        return new Spot(true, phoneX, phoneY);
    }

    private void keepInside() {
        if (layout == null) return;
        phoneX = clamp(phoneX, phonePxW());
        phoneY = clamp(phoneY, phonePxH());
    }

    private int monitorPxW() { return monitorW > 0 ? monitorW : layout.monitorW; }

    private int monitorPxH() { return monitorH > 0 ? monitorH : layout.monitorH; }

    private int phonePxW() { return phoneW > 0 ? phoneW : layout.phoneW; }

    private int phonePxH() { return phoneH > 0 ? phoneH : layout.phoneH; }

    private static float clamp(float v, int size) { return Math.max(0, Math.min(size - 1, v)); }
}
