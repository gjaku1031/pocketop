package io.github.gjaku1031.pocketop.notify;

import java.util.Base64;

/**
 * 알림에 보낸 쪽이 붙인 그림 한 장: 푼 점들. 남이 준 그림이라 풀기 전에 {@link #png} 로 바이트와 가로·세로를 본다.
 * 푸는 일은 {@link Notifier.Phone#decode} 가 한다. 안드로이드 API 를 쓰지 않는다 (PictureTest).
 *
 * @param width  가로 (점)
 * @param height 세로 (점)
 * @param argb   점들, 윗줄부터 0xAARRGGBB (알파를 곱하지 않은 값)
 */
public record Picture(int width, int height, int[] argb) {
    /** PNG 의 바이트 상한. {@link #MAX_SIDE} 안의 아이콘은 보통 수십 KB 안이다. 우분투 쪽 pocketop 의 ICON_BYTES 와 같다 (PictureTest 가 견준다) */
    public static final int MAX_BYTES = 64 << 10;
    /** 가로·세로의 상한 (점). 홈 타일의 게스트 그림과 같다. 푼 점은 많아야 1MB */
    public static final int MAX_SIDE = 512;
    /** {@link #MAX_BYTES} 를 base64 로 적은 글자 수 */
    public static final int MAX_TEXT = (MAX_BYTES + 2) / 3 * 4;

    private static final byte[] HEAD = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n', 0, 0, 0, 13, 'I', 'H', 'D', 'R'};

    /**
     * 받은 글을 PNG 바이트로 되돌리고, 풀어도 되는 크기인지 머리만 읽어 본다.
     *
     * @param base64 PNG 내용의 base64
     * @return PNG 바이트. base64 가 아니거나 PNG 가 아니거나 상한을 넘으면 null
     */
    static byte[] png(String base64) {
        if (base64.length() > MAX_TEXT) return null;
        byte[] b;
        try { b = Base64.getDecoder().decode(base64); } catch (IllegalArgumentException e) { return null; }
        if (b.length > MAX_BYTES || b.length < HEAD.length + 8) return null;
        for (int i = 0; i < HEAD.length; i++) if (b[i] != HEAD[i]) return null;
        return side(b, HEAD.length) && side(b, HEAD.length + 4) ? b : null;
    }

    /** at 의 네 바이트(큰 자리부터)가 1~{@link #MAX_SIDE} 인가 */
    private static boolean side(byte[] b, int at) {
        int n = (b[at] & 255) << 24 | (b[at + 1] & 255) << 16 | (b[at + 2] & 255) << 8 | b[at + 3] & 255;
        return n > 0 && n <= MAX_SIDE;
    }

    /**
     * 긴 변이 box 에 들게 맞춘 그림. 그리는 쪽이 늘리거나 줄이지 않고 그대로 놓게 한다: 픽셀 그림이 흐려지지 않는다.
     * 크면 덮는 넓이의 평균으로 줄이고, 작으면 점을 정수 배로 키운다 (넘지 않는 가장 큰 배).
     *
     * @param box 긴 변의 상한 (점, 1 이상)
     * @return 맞춘 그림
     */
    public Picture fit(int box) {
        int big = Math.max(width, height);
        if (big <= box) {
            int k = box / big, w = width * k;
            int[] out = new int[w * height * k];
            for (int i = 0; i < out.length; i++) out[i] = argb[i / w / k * width + i % w / k];
            return new Picture(w, height * k, out);
        }
        int w = Math.max(1, Math.round((float) width * box / big)), h = Math.max(1, Math.round((float) height * box / big));
        int[] out = new int[w * h];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) out[y * w + x] = mean((double) x * width / w, (double) (x + 1) * width / w, (double) y * height / h, (double) (y + 1) * height / h);
        return new Picture(w, h, out);
    }

    /** 네모 [x0,x1)×[y0,y1) 이 덮는 점들의 평균. 색은 알파만큼만 친다 (투명한 점의 색이 가장자리에 배지 않게) */
    private int mean(double x0, double x1, double y0, double y1) {
        double a = 0, r = 0, g = 0, b = 0, all = 0;
        for (int y = (int) y0; y < height && y < y1; y++) for (int x = (int) x0; x < width && x < x1; x++) {
            double part = (Math.min(x + 1, x1) - Math.max(x, x0)) * (Math.min(y + 1, y1) - Math.max(y, y0));
            int p = argb[y * width + x];
            double pa = part * (p >>> 24);
            all += part;
            a += pa;
            r += pa * (p >> 16 & 255);
            g += pa * (p >> 8 & 255);
            b += pa * (p & 255);
        }
        if (a == 0) return 0;
        return (int) Math.round(a / all) << 24 | (int) Math.round(r / a) << 16 | (int) Math.round(g / a) << 8 | (int) Math.round(b / a);
    }
}
