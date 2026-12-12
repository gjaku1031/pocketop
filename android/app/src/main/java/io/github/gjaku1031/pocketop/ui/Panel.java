package io.github.gjaku1031.pocketop.ui;

/**
 * 칩을 누르면 그 아래에 뜨는 창의 틀 (#372, 데스크탑 위 막대의 창 #421: 연결 목록·모니터링·사용량). 안쪽은 {@link ConnectDetail}·
 * {@link MachineDetail}·{@link UsageDetail} 이 그리고, 열고 닫기는 게스트 위젯이 한다. 안드로이드 API 를 쓰지 않는다.
 */
public final class Panel {
    private Panel() { }

    /** 창 틀: 모서리 반지름, 테두리 두께, 그림자 밀림 (오른쪽·아래) */
    public static final float RADIUS = 12, EDGE_W = 1.5f, SHADOW_X = 4, SHADOW_Y = 6;
    /** 그림자 색 (검정 90/255) */
    public static final int SHADOW = 0x5A000000;

    /**
     * 창 틀: 그림자, BASE 바탕, SURFACE1 테두리.
     * 그림자는 틀 밖 오른쪽 {@link #SHADOW_X}·아래 {@link #SHADOW_Y} 까지 그린다
     */
    public static void frame(PaintOps p, float l, float t, float r, float b) {
        p.fillRound(l + SHADOW_X, t + SHADOW_Y, r + SHADOW_X, b + SHADOW_Y, RADIUS + 2, SHADOW);
        p.fillRound(l, t, r, b, RADIUS, Palette.BASE);
        p.strokeRound(l, t, r, b, RADIUS, EDGE_W, Palette.SURFACE1);
    }
}
