package io.github.gjaku1031.pocketop.connectrace;

import java.util.Locale;

/**
 * 디스플레이 HAL 이 알려 준 모드 하나 ({@code IDisplayConfig.getDisplayAttributes}). 번호(config index)는 따로 든다:
 * 번호는 연결마다 달라질 수 있어 (조사 4.2) 걸기 전에 늘 이 값으로 다시 확인한다.
 */
record HalMode(int width, int height, int vsyncNs, boolean yuv) {
    double hz() { return vsyncNs > 0 ? 1e9 / vsyncNs : 0; }

    boolean sameSize(HalMode o) { return width == o.width && height == o.height; }

    String describe() { return String.format(Locale.ROOT, "%dx%d %.2fHz%s", width, height, hz(), yuv ? " YUV" : ""); }
}
