package io.github.gjaku1031.pocketop.settings;

import java.util.Locale;
import java.util.Map;

/**
 * 폰 화면의 배경색 설정({@link PocketopSettings#PHONE_COLOR})의 값: 미리 둔 색 둘(검정·남색)과 사람이 직접 고른 {@code #rrggbb}.
 * <p>
 * 앱의 글과 아이콘은 밝은 색이라 배경이 밝으면 읽히지 않는다. 그래서 직접 고른 색이 너무 밝으면 막지 않고,
 * 그 색조와 채도를 지킨 채 글과의 명암비가 {@link #LEAST} 가 되는 가장 밝은 색으로 어둡게 맞춘다 ({@link #readable}).
 * 설정 창·명령·가져오기가 모두 이것을 지나므로 저장되는 색은 늘 읽히는 색이다.
 * 안드로이드 API 를 쓰지 않는다 (단위 시험).
 */
public final class BackgroundColor {
    /** 미리 둔 색의 값 이름. 남색이 처음 값이다 */
    public static final String BLACK = "black", NAVY = "navy";
    /** 앱 글의 처음 색 ({@code ui.Palette#TEXT} 와 같다. 시험이 둘을 견준다) */
    public static final int TEXT = 0xFFCDD6F4;
    /** 배경과 앱 글의 명암비 아랫한도: WCAG 의 보통 글 기준 */
    public static final double LEAST = 4.5;

    /**
     * 0.6.0 전에 고를 수 있던 미리 둔 색 → 같은 색의 {@code #rrggbb}. 고른 폰은 올려도 색이 바뀌지 않게 직접 고른 색으로 잇는다
     * ({@link PocketopSettings#carryPhoneColor})
     */
    static final Map<String, String> CARRIED = Map.of("graphite", "#161618", "forest", "#0c1712", "plum", "#1a0f1b");

    private BackgroundColor() { }

    /**
     * {@code #rrggbb} 글을 색으로 (대소문자 무시).
     *
     * @param hex 글 (null 이어도 된다)
     * @return 불투명한 색 0xFFRRGGBB, 꼴이 다르면 null
     */
    public static Integer parse(String hex) {
        return hex != null && hex.matches(PocketopSettings.HEX_COLOR) ? 0xFF000000 | Integer.parseInt(hex.substring(1), 16) : null;
    }

    /**
     * 색을 저장하는 글로.
     *
     * @param argb 색 (알파는 버린다)
     * @return 소문자 {@code #rrggbb}
     */
    public static String hex(int argb) { return String.format(Locale.ROOT, "#%06x", argb & 0xFFFFFF); }

    /**
     * 사람이나 명령이 준 {@code #RRGGBB} 를 저장할 값으로: 읽히게 맞춘 소문자 글.
     *
     * @param text 준 글 (앞뒤 빈칸은 뗀다, null 이어도 된다)
     * @return 저장할 {@code #rrggbb}, 꼴이 다르면 null
     */
    public static String pick(String text) {
        Integer c = parse(text == null ? null : text.trim());
        return c == null ? null : hex(readable(c));
    }

    /**
     * 앱 글이 읽히는 배경인지.
     *
     * @param argb 배경색
     * @return 앱 글과의 명암비가 {@link #LEAST} 이상이면 true
     */
    public static boolean readableAsIs(int argb) { return contrast(TEXT, argb | 0xFF000000) >= LEAST; }

    /**
     * 앱 글이 읽히는 배경으로 맞춘다. 이미 읽히면 그대로, 너무 밝으면 색조(H)와 채도(S)는 두고 밝기(L)만 내린다:
     * 명암비가 {@link #LEAST} 를 넘는 밝기 가운데 가장 밝은 것 (= 고른 색에 가장 가까운 것). 밝기를 내릴수록 명암비가 오르므로 반으로 나눠 찾는다.
     *
     * @param argb 고른 색 (알파는 버린다)
     * @return 불투명한 읽히는 색
     */
    public static int readable(int argb) {
        int c = argb | 0xFF000000;
        if (readableAsIs(c)) return c;
        float[] hsl = hsl(c);
        float lo = 0, hi = hsl[2];
        for (int i = 0; i < 24; i++) {
            float mid = (lo + hi) / 2;
            if (readableAsIs(rgb(hsl[0], hsl[1], mid))) lo = mid; else hi = mid;
        }
        return rgb(hsl[0], hsl[1], lo);   // lo 는 늘 읽힌다 (처음 0 은 검정)
    }

    /**
     * 저장된 배경색 값을 색으로: 미리 둔 이름이나 {@code #rrggbb}. 직접 고른 색은 읽히게 맞춰 준다 (손으로 고친 저장소, 옛 테마가 남긴 밝은 색).
     *
     * @param stored 저장된 값 (null 이어도 된다)
     * @param navy   남색과 모르는 값일 때의 색 (앱의 처음 바탕색)
     * @return 색 0xAARRGGBB
     */
    public static int color(String stored, int navy) {
        if (BLACK.equals(stored)) return 0xFF000000;
        String carried = stored == null ? null : CARRIED.get(stored);
        Integer c = parse(carried != null ? carried : stored);
        return c == null ? navy : readable(c);
    }

    /**
     * WCAG 2 의 명암비.
     *
     * @param a 색 하나
     * @param b 다른 색
     * @return 1~21
     */
    public static double contrast(int a, int b) {
        double x = luminance(a), y = luminance(b);
        return (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05);
    }

    /**
     * WCAG 2 의 상대 휘도.
     *
     * @param c 색 (알파는 보지 않는다)
     * @return 0(검정)~1(흰색)
     */
    public static double luminance(int c) { return 0.2126 * linear(c >> 16) + 0.7152 * linear(c >> 8) + 0.0722 * linear(c); }

    private static double linear(int channel) {
        double v = (channel & 0xFF) / 255.0;
        return v <= 0.04045 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);
    }

    /** RGB → {색조 0~360, 채도 0~1, 밝기 0~1} */
    static float[] hsl(int c) {
        float r = (c >> 16 & 0xFF) / 255f, g = (c >> 8 & 0xFF) / 255f, b = (c & 0xFF) / 255f;
        float max = Math.max(r, Math.max(g, b)), min = Math.min(r, Math.min(g, b)), l = (max + min) / 2, d = max - min;
        if (d == 0) return new float[]{0, 0, l};
        float s = d / (1 - Math.abs(2 * l - 1));
        float h = max == r ? ((g - b) / d % 6 + 6) % 6 : max == g ? (b - r) / d + 2 : (r - g) / d + 4;
        return new float[]{h * 60, Math.min(s, 1), l};
    }

    /** {@link #hsl} 의 거꾸로: 불투명한 0xFFRRGGBB */
    static int rgb(float h, float s, float l) {
        float c = (1 - Math.abs(2 * l - 1)) * s, x = c * (1 - Math.abs(h / 60 % 2 - 1)), m = l - c / 2;
        float r, g, b;
        if (h < 60) { r = c; g = x; b = 0; }
        else if (h < 120) { r = x; g = c; b = 0; }
        else if (h < 180) { r = 0; g = c; b = x; }
        else if (h < 240) { r = 0; g = x; b = c; }
        else if (h < 300) { r = x; g = 0; b = c; }
        else { r = c; g = 0; b = x; }
        return 0xFF000000 | channel(r + m) << 16 | channel(g + m) << 8 | channel(b + m);
    }

    private static int channel(float v) { return Math.max(0, Math.min(255, Math.round(v * 255))); }
}
