package io.github.gjaku1031.pocketop.ui;

/**
 * 위 막대 한 줄의 크기 (이슈 #176, #334, 데스크탑 위 막대 #421). 높이·칩 여백·글자 크기를 여기 한 곳에 둔다.
 * 칩 그리기({@link TopBarPaint})가 이 값으로 칩의 자리를 잰다.
 * 안드로이드 API 를 쓰지 않아 JVM 단위 테스트로 확인한다.
 */
public final class TopBarLayout {
    private TopBarLayout() {}

    /** 상단 바 높이, 칩 위아래 여백 (px). 칩 높이 = HEIGHT - 2 × PILL_INSET */
    public static final int HEIGHT = 34, PILL_INSET = 4;
    /** 칩 모서리 반지름 */
    public static final float RADIUS = 7;
    /** 바 양 끝 여백, 칩 사이 */
    public static final float EDGE = 10, CHIP_GAP = 6;
    /** 글자 크기: 사용량·시계 · 칩 */
    public static final float TEXT = 14, CHIP_TEXT = 14;
    /** 칩: 최소 너비, 글자 좌우 여백 합 */
    public static final float CHIP_MIN_W = 36, CHIP_PAD = 20;

    /** 막대 칩 (#372): 글자 크기, 작은 막대 너비·높이, 칩 안 좌우 여백, 막대 묶음 사이, 이름·막대·% 사이 */
    public static final float METER_TEXT = 13, METER_BAR_W = 36, METER_BAR_H = 6, METER_PAD = 10, METER_GAP = 12, METER_INNER = 5;
    /** 막대 칩 맨 앞 아이콘(머신 = 톱니바퀴, 사용량 = Claude 마스코트, 사용자 12-05) 높이 · 자리 너비 */
    public static final float ICON_H = 11, ICON_W = 18;

    /** 칩의 위·아래 끝 y */
    public static float pillTop() { return PILL_INSET; }
    public static float pillBottom() { return HEIGHT - PILL_INSET; }

    /** 글자 너비 textW 인 칩 너비 */
    public static float chipWidth(float textW) { return Math.max(CHIP_MIN_W, textW + CHIP_PAD); }
}
