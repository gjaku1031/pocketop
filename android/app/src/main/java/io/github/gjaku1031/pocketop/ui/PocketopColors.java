package io.github.gjaku1031.pocketop.ui;

import java.util.EnumMap;

/**
 * 폰 화면의 색 한 벌: 고른 배경색에 앱의 처음 색을 얹고, 그 배경에서 읽히지 않는 것만 고친다.
 * <p>
 * 배경색은 사람이 설정에서 고르는 값({@code settings.BackgroundColor})이라 그대로 둔다. 배경과 글이 안 맞으면 글을 바꾸고,
 * 글과 그 뒤의 색이 {@link #READABLE} 을 넘지 못하면 뒤의 색을 배경에서 새로 만든다.
 * <p>
 * 허용 확인창과 알림 모달은 이 색을 쓰지 않는다 ({@link Palette} 그대로): 배경색 설정이 확인창의 글을 흐리게 하면 안 된다.
 * 안드로이드 클래스를 쓰지 않는다 (단위 시험).
 */
public final class PocketopColors {
    /** 색이 쓰이는 자리와 앱의 처음 색 */
    public enum Shade {
        BACKGROUND(Palette.CRUST), CARD(Palette.BASE), SELECTED(Palette.SURFACE1),
        /** 카드 위의 단추 */
        BUTTON(Palette.SURFACE0),
        TEXT(Palette.TEXT), SUBTEXT(0xFF7F849C),
        /** 긴 설명 글 */
        NOTE(Palette.SUBTEXT0),
        ACCENT(Palette.BLUE), OK(Palette.GREEN),
        /** 사용자가 할 일이 있음 */
        WARN(0xFFFAB387),
        /** 기다리는 중, 값이 높음 */
        CAUTION(Palette.YELLOW),
        BAD(Palette.RED), SPECIAL(Palette.MAUVE);

        final int plain;
        Shade(int plain) { this.plain = plain; }
    }

    /** 글과 그 뒤의 색의 명암비. 폰 화면의 글은 굵거나 커서 WCAG 의 큰 글 기준(3:1)이면 읽힌다 */
    static final double READABLE = 3;
    /** 바탕 위의 글은 작은 것도 있고, 여기서 만드는 카드 색이 {@link #READABLE} 을 지키려면 여유가 있어야 한다 */
    static final double READABLE_ON_BACKGROUND = 4.5;
    /** 표시 색(켜짐, 경고, 흐린 글)이 묻히지 않을 만큼 */
    static final double VISIBLE = 2.5;

    private static final Shade[] MARKS = {Shade.SUBTEXT, Shade.NOTE, Shade.ACCENT, Shade.OK, Shade.WARN, Shade.CAUTION, Shade.BAD, Shade.SPECIAL};

    private final EnumMap<Shade, Integer> all = new EnumMap<>(Shade.class);

    private PocketopColors() { }

    /**
     * 배경색에 맞춘 색 벌을 만든다: 앱의 처음 색에서 그 배경에 읽히지 않는 것만 바꾼다.
     *
     * @param background 지금의 배경 0xAARRGGBB (설정값)
     * @return 색 벌
     */
    public static PocketopColors of(int background) {
        PocketopColors c = new PocketopColors();
        for (Shade s : Shade.values()) c.all.put(s, s.plain);
        c.all.put(Shade.BACKGROUND, background);
        if (contrast(c.get(Shade.TEXT), background) < READABLE_ON_BACKGROUND)
            c.all.put(Shade.TEXT, contrast(0xFFFFFFFF, background) >= contrast(0xFF000000, background) ? 0xFFFFFFFF : 0xFF000000);
        c.surface(Shade.CARD, 0.06f);
        c.surface(Shade.BUTTON, 0.12f);
        c.surface(Shade.SELECTED, 0.16f);
        for (Shade s : MARKS) c.mark(s);
        return c;
    }

    /**
     * 그 쓰임의 색.
     *
     * @param s 쓰임 (글·카드 따위)
     * @return 색 0xAARRGGBB
     */
    public int get(Shade s) { return all.get(s); }

    /** 글이 안 읽히는 카드는 바탕에서 글 쪽으로 조금 옮긴 색으로 */
    private void surface(Shade s, float toText) {
        if (contrast(get(Shade.TEXT), get(s)) < READABLE) all.put(s, mix(get(Shade.BACKGROUND), get(Shade.TEXT), toText));
    }

    /** 표시 색이 카드나 바탕에 묻히면 보일 때까지 글 쪽으로 */
    private void mark(Shade s) {
        int from = get(s);
        for (float f = 0; f <= 1 && Math.min(contrast(get(s), get(Shade.CARD)), contrast(get(s), get(Shade.BACKGROUND))) < VISIBLE; f += 0.1f)
            all.put(s, mix(from, get(Shade.TEXT), f));
    }

    /**
     * 강조색으로 칠한 자리(배지, 큰 단추) 위의 글: 어두운 글과 흰 글 가운데 더 잘 읽히는 것
     *
     * @param fill 칠한 색
     * @return 글자색 (어두운 색 또는 흰색)
     */
    public static int ink(int fill) { return contrast(Palette.CRUST, fill) >= contrast(0xFFFFFFFF, fill) ? Palette.CRUST : 0xFFFFFFFF; }

    /** 떠 있는 창(ⓘ 말풍선)의 글 대비: 작은 글(14sp)도 읽히게 WCAG 기본 기준 */
    static final double POPUP_READABLE = 4.5;

    /**
     * 떠 있는 창(ⓘ 말풍선)의 면: 그 아래 카드(설정 줄)보다 글 쪽으로 한 단계 (어두운 바탕이면 밝게) 옮긴 색.
     * 글 대비 {@link #POPUP_READABLE} 을 지키는 가장 큰 걸음을 고르고, 글 쪽으로는 못 지키면 글의 반대쪽(더 어둡게·더 밝게)으로 옮긴다.
     * 어느 바탕(검정·남색·직접 고른 색)에서도 카드와 다르다.
     *
     * @param card 그 아래 카드 색
     * @param text 글자색
     * @return 면 색 0xAARRGGBB
     */
    public static int popup(int card, int text) {
        for (int step = 7; step >= 3; step--) {
            int p = mix(card, text, step * 0.02f);
            if (contrast(text, p) >= POPUP_READABLE) return p;
        }
        int away = contrast(0xFFFFFFFF, text) >= contrast(0xFF000000, text) ? 0xFFFFFFFF : 0xFF000000;
        for (int step = 2; step <= 20; step++) {
            int p = mix(card, away, step * 0.05f);
            if (contrast(text, p) >= POPUP_READABLE) return p;
        }
        return away;
    }

    /**
     * 떠 있는 창의 얇은 테두리: 면에서 글 쪽으로 더 옮긴 색
     *
     * @param popup {@link #popup} 의 면 색
     * @param text  글자색
     * @return 테두리 색 0xAARRGGBB
     */
    public static int popupEdge(int popup, int text) { return mix(popup, text, 0.3f); }

    static int mix(int a, int b, float f) {
        int out = 0xFF;
        for (int shift = 16; shift >= 0; shift -= 8) out = out << 8 | Math.round((a >> shift & 0xFF) * (1 - f) + (b >> shift & 0xFF) * f);
        return out;
    }

    /** WCAG 2 의 명암비 1~21 (배경색 설정과 같은 셈, {@code settings.BackgroundColor#contrast}) */
    static double contrast(int a, int b) { return io.github.gjaku1031.pocketop.settings.BackgroundColor.contrast(a, b); }

    /**
     * 배경만 다르다: 뷰는 그대로 두고 배경만 다시 칠하면 된다.
     *
     * @param o 견줄 앞의 색 벌
     * @return 배경 말고 색이 모두 같으면 참
     */
    public boolean sameButBackground(PocketopColors o) {
        for (Shade s : Shade.values()) if (s != Shade.BACKGROUND && get(s) != o.get(s)) return false;
        return true;
    }

    @Override public boolean equals(Object o) { return o instanceof PocketopColors && ((PocketopColors) o).all.equals(all); }
    @Override public int hashCode() { return all.hashCode(); }
}
