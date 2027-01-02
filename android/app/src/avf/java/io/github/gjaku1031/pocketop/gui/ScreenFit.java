package io.github.gjaku1031.pocketop.gui;

import io.github.gjaku1031.pocketop.text.NotShown;

/**
 * 게스트의 그림을 모니터 창의 어디에 얼마나 크게 두는지, 그래서 창의 픽셀이 게스트 화면의 어디인지. 크기가 같으면 그대로고, 다르면(다른 모니터로
 * 바꿔 꽂고 데스크탑이 아직 그 크기가 되지 않음) 비율을 지켜 가운데에 맞춘다. 순수 계산 (단위 시험)
 */
final class ScreenFit {
    /** 절대 자리의 칸 수: 게스트의 마우스는 화면의 크기와 상관없이 0~65535 다 ({@code InputRecord.MOVE}) */
    static final int UNITS = 65536;

    final int left, top;
    final float scale;
    private final int guestW, guestH;

    /**
     * @param guestW 게스트 화면의 너비 (px)
     * @param guestH 높이
     * @param w      모니터 창의 너비 (px)
     * @param h      높이
     */
    ScreenFit(int guestW, int guestH, int w, int h) {
        this.guestW = guestW;
        this.guestH = guestH;
        scale = Math.min(w / (float) guestW, h / (float) guestH);
        left = Math.round((w - guestW * scale) / 2);
        top = Math.round((h - guestH * scale) / 2);
    }

    /** 창의 가로 픽셀이 게스트 화면의 몇 번째 칸인지. 그림 밖이면 가장자리 */
    int x(int px) { return units(px - left, guestW); }

    int y(int px) { return units(px - top, guestH); }

    /** 창의 가로 픽셀이 게스트 화면의 어디쯤인지 (0~1). 그 픽셀의 가운데다 */
    double alongX(int px) { return (guest(px - left, guestW) + 0.5) / guestW; }

    double alongY(int px) { return (guest(px - top, guestH) + 0.5) / guestH; }

    private int guest(int px, int size) { return Math.max(0, Math.min(size - 1, (int) Math.floor((px + 0.5f) / scale))); }

    /** 게스트(libinput)는 칸 * 화면 크기 / 65536 으로 되돌린다: 픽셀의 가운데를 주면 반올림 없이 그 픽셀이 나온다 */
    private int units(int px, int size) { return (int) ((guest(px, size) * 2L + 1) * UNITS / (size * 2L)); }

    @NotShown("로그")
    @Override public String toString() { return guestW + "x" + guestH + " 를 " + scale + "배, (" + left + ", " + top + ") 에"; }
}
