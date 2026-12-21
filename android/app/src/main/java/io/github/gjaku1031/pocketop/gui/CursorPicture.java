package io.github.gjaku1031.pocketop.gui;

/**
 * 밖에서 받은 커서 그림 한 장: 픽셀·기준점과, 그릴 크기. 우분투 데스크탑의 게스트 그림({@link GuestCursor})을
 * 커서 레이어가 그린다 ({@code CursorSprite}). 문라이트 스트림 PC 의 그림도 이 꼴이었으나 걷어냈다.
 * <p>
 * 그릴 크기(drawW × drawH)는 보통 픽셀 크기와 같다. 보내는 쪽이 큰 그림을 줄여 보냈으면 원래 크기를 함께 주고, 커서 레이어는
 * 원래 크기로 늘려 그린다.
 * <p>
 * 안드로이드 클래스를 쓰지 않는다 (단위 테스트). 비트맵으로 만드는 것은 커서 레이어.
 */
public class CursorPicture {
    public final int w, h, hotX, hotY;
    /** 그릴 크기 (배율 1). 줄여 보낸 그림이면 줄이기 전 크기, 아니면 w·h */
    public final int drawW, drawH;
    /** 알파를 곱하지 않은 ARGB (안드로이드 {@code Bitmap.createBitmap(int[] …)} 이 받는 꼴). 그림이 없으면 빈 배열 */
    private final int[] colors;

    /**
     * 그림 한 장을 만든다 (하위 클래스가 꼴을 확인한 뒤 부른다).
     *
     * @param w      픽셀 너비
     * @param h      픽셀 높이
     * @param hotX   기준점 x (픽셀, 왼쪽 위에서)
     * @param hotY   기준점 y
     * @param drawW  그릴 너비 (배율 1)
     * @param drawH  그릴 높이 (배율 1)
     * @param colors 알파를 곱하지 않은 ARGB, w × h 칸 (복사하지 않고 쥔다). 숨김이면 빈 배열
     */
    protected CursorPicture(int w, int h, int hotX, int hotY, int drawW, int drawH, int[] colors) {
        this.w = w;
        this.h = h;
        this.hotX = hotX;
        this.hotY = hotY;
        this.drawW = drawW;
        this.drawH = drawH;
        this.colors = colors;
    }

    /** @return 알파를 곱하지 않은 ARGB 픽셀 (고치지 말 것: 복사하지 않고 준다) */
    public int[] colors() { return colors; }

    /**
     * 이 그림을 배율 s 로 담는 레이어: {너비, 높이, 가리키는 자리 x, 가리키는 자리 y} (px). {@link io.github.gjaku1031.pocketop.ui.PocketopArrow#box} 와 같은 꼴이다:
     * 레이어의 왼쪽 위를 "커서 자리 − 가리키는 자리" 에 두면 기준점이 커서 자리에 온다. 기준점이 그림 밖이면 가장자리로 당긴다.
     * 그림이 없으면(숨김) 모두 0
     *
     * @param s 배율 (1 = 그릴 크기 그대로)
     * @return {너비, 높이, 가리키는 자리 x, 가리키는 자리 y} (px)
     */
    public int[] box(float s) {
        if (w <= 0 || h <= 0) return new int[]{0, 0, 0, 0};
        if (!(s > 0)) s = 1f;
        // 줄여 보낸 그림은 원래 크기로: 기준점도 같은 비율로 늘린다
        float sx = s * drawW / w, sy = s * drawH / h;
        int bw = Math.max(1, Math.round(w * sx)), bh = Math.max(1, Math.round(h * sy));
        int x = clamp(Math.round(hotX * sx), bw - 1), y = clamp(Math.round(hotY * sy), bh - 1);
        return new int[]{bw, bh, x, y};
    }

    private static int clamp(int v, int max) { return Math.max(0, Math.min(max, v)); }
}
