package io.github.gjaku1031.pocketop.ui;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 폰 화면의 색 한 벌 (규격 3.7). 테마가 적은 색에, 적지 않은 것은 앱의 처음 색을 채운다.
 * <p>
 * 글은 어떤 테마에서도 읽힌다. 테마는 색을 몇 개만 적을 수 있어서, 밝은 바탕에 어두운 글만 적으면 처음 색인 어두운 타일 위의 글이 사라진다.
 * 그 화면에서는 테마를 풀 줄도 찾지 못한다. 그래서 글과 그 뒤의 색이 {@link #READABLE} 을 넘지 못하면 뒤의 색을 바탕에서 새로 만든다.
 * 바탕은 사람이 설정에서도 고르는 값이라 그대로 두고, 바탕과 글이 안 맞으면 글을 바꾼다.
 * <p>
 * 허용 확인창과 알림 모달은 이 색을 쓰지 않는다 ({@link Palette} 그대로): 테마가 확인창의 글을 숨길 수 있으면 안 된다.
 * 안드로이드 클래스를 쓰지 않는다 (단위 시험).
 */
public final class PocketopColors {
    /** 색이 쓰이는 자리. 앱의 처음 색이 서로 다른 자리 둘이 테마에서는 한 이름일 수 있다 */
    public enum Shade {
        BACKGROUND("background", Palette.CRUST),
        /** 0 = 칠하지 않음. 처음 모습의 머리줄은 바탕이 비치고 타일에는 테두리가 없다 */
        BAR("bar", 0), BORDER("border", 0),
        CARD("card", Palette.BASE), SELECTED("selected", Palette.SURFACE1),
        /** 카드 위의 단추 */
        BUTTON("selected", Palette.SURFACE0),
        TEXT("text", Palette.TEXT), SUBTEXT("subtext", 0xFF7F849C),
        /** 긴 설명 글 */
        NOTE("subtext", Palette.SUBTEXT0),
        ACCENT("accent", Palette.BLUE), OK("ok", Palette.GREEN),
        /** 사용자가 할 일이 있음 */
        WARN("warn", 0xFFFAB387),
        /** 기다리는 중, 값이 높음 */
        CAUTION("warn", Palette.YELLOW),
        BAD("bad", Palette.RED), SPECIAL("special", Palette.MAUVE);

        /** 규격의 이름 */
        final String word;
        final int plain;
        Shade(String word, int plain) { this.word = word; this.plain = plain; }
    }

    /** 글과 그 뒤의 색의 명암비. 폰 화면의 글은 굵거나 커서 WCAG 의 큰 글 기준(3:1)이면 읽힌다 */
    static final double READABLE = 3;
    /** 바탕 위의 글은 작은 것도 있고, 여기서 만드는 카드 색이 {@link #READABLE} 을 지키려면 여유가 있어야 한다 */
    static final double READABLE_ON_BACKGROUND = 4.5;
    /** 표시 색(켜짐, 경고, 흐린 글)이 묻히지 않을 만큼 */
    static final double VISIBLE = 2.5;

    /** 배경 그림은 글이 읽히더라도 이만큼은 가라앉힌다 (기획서 8.7) */
    private static final float VEIL = 0.5f;
    private static final Shade[] MARKS = {Shade.SUBTEXT, Shade.NOTE, Shade.ACCENT, Shade.OK, Shade.WARN, Shade.CAUTION, Shade.BAD, Shade.SPECIAL};

    /** 알리는 색은 테마가 적은 것도 보이게 고친다: 마켓의 "확인하지 않은 확장" 같은 글을 테마가 숨길 수 있으면 안 된다 */
    private static final Set<Shade> ALARMS = EnumSet.of(Shade.WARN, Shade.CAUTION, Shade.BAD);

    private final EnumMap<Shade, Integer> all = new EnumMap<>(Shade.class);

    private PocketopColors() { }

    /**
     * 테마가 적은 색으로 화면 색 벌을 만든다. 읽히지 않는 글자색은 읽히게 바꾸고 적지 않은 색은 채운다.
     *
     * @param declared   테마가 적은 색: 규격의 이름 → 0xAARRGGBB. {@code background} 는 보지 않는다
     * @param background 지금의 바탕 (설정값)
     * @return 색 벌
     */
    public static PocketopColors of(Map<String, Integer> declared, int background) {
        PocketopColors c = new PocketopColors();
        for (Shade s : Shade.values()) c.all.put(s, declared.getOrDefault(s.word, s.plain));
        c.all.put(Shade.BACKGROUND, background);
        if (contrast(c.get(Shade.TEXT), background) < READABLE_ON_BACKGROUND)
            c.all.put(Shade.TEXT, contrast(0xFFFFFFFF, background) >= contrast(0xFF000000, background) ? 0xFFFFFFFF : 0xFF000000);
        c.surface(Shade.CARD, 0.06f);
        c.surface(Shade.BUTTON, 0.12f);
        c.surface(Shade.SELECTED, 0.16f);
        if (c.get(Shade.BAR) != 0 && contrast(c.get(Shade.TEXT), c.get(Shade.BAR)) < READABLE) c.all.put(Shade.BAR, 0);
        for (Shade s : MARKS) if (!declared.containsKey(s.word) || ALARMS.contains(s)) c.mark(s);
        return c;
    }

    /**
     * 적었지만 읽히지 않아 {@link #of} 가 바꿔 쓰는 색의 이름 (예제 colors.json)
     *
     * @param declared   테마가 적은 색
     * @param background 지금의 바탕
     * @return 바뀐 색의 이름들
     */
    public static List<String> fixed(Map<String, Integer> declared, int background) {
        PocketopColors c = of(declared, background);
        List<String> out = new ArrayList<>();
        for (Shade s : List.of(Shade.TEXT, Shade.BAR, Shade.CARD, Shade.SELECTED, Shade.WARN, Shade.BAD)) if (declared.containsKey(s.word) && c.get(s) != declared.get(s.word)) out.add(s.word);
        return out;
    }

    /**
     * 그 쓰임의 색.
     *
     * @param s 쓰임 (글·막대·카드 따위)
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

    /**
     * 배경 그림에 바탕색을 덮는 정도 (0~1). 그림 위의 글이 바탕색 위에서만큼은 읽히게 하되, 적어도 {@link #VEIL} 은 덮는다
     *
     * @param low  그림의 색마다 가장 작은 값을 모은 것. 그림의 모든 점은 low 와 high 사이에 있다
     * @param high 색마다 가장 큰 값
     */
    float veil(int low, int high) {
        float f = VEIL;
        while (f < 1 && !readableOn(mix(low, get(Shade.BACKGROUND), f), mix(high, get(Shade.BACKGROUND), f))) f += 0.05f;
        return Math.min(f, 1);
    }

    private boolean readableOn(int low, int high) {
        if (!apart(get(Shade.TEXT), low, high, READABLE_ON_BACKGROUND)) return false;
        for (Shade s : MARKS) if (!apart(get(s), low, high, Math.min(VISIBLE, contrast(get(s), get(Shade.BACKGROUND))))) return false;
        return true;
    }

    /** low 와 high 사이의 어느 색과도 명암비가 least 를 넘는가 */
    private static boolean apart(int c, int low, int high, double least) {
        double l = luminance(c);
        return !(l > luminance(low) && l < luminance(high)) && Math.min(contrast(c, low), contrast(c, high)) >= least;
    }

    static int mix(int a, int b, float f) {
        int out = 0xFF;
        for (int shift = 16; shift >= 0; shift -= 8) out = out << 8 | Math.round((a >> shift & 0xFF) * (1 - f) + (b >> shift & 0xFF) * f);
        return out;
    }

    /** WCAG 2 의 명암비 1~21 */
    static double contrast(int a, int b) {
        double x = luminance(a), y = luminance(b);
        return (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05);
    }

    private static double luminance(int c) { return 0.2126 * linear(c >> 16) + 0.7152 * linear(c >> 8) + 0.0722 * linear(c); }

    private static double linear(int channel) {
        double v = (channel & 0xFF) / 255.0;
        return v <= 0.04045 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);
    }

    // ================= 저장하는 글 =================
    /**
     * {@code "#rrggbb"} → 색. 꼴이 다르면 null
     *
     * @param hex 글
     * @return 불투명한 색, 또는 null
     */
    public static Integer parse(String hex) { return hex != null && hex.matches(io.github.gjaku1031.pocketop.settings.PocketopSettings.HEX_COLOR) ? 0xFF000000 | Integer.parseInt(hex.substring(1), 16) : null; }

    /**
     * {@code "card=#ffffff text=#1d1d1f"} → 이름과 색. 읽을 수 없는 토막은 뺀다
     *
     * @param saved 저장된 글 (null 은 안 된다)
     * @return 이름 → 색 (적힌 차례)
     */
    public static Map<String, Integer> read(String saved) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (String part : saved.split(" ")) {
            int at = part.indexOf('=');
            Integer c = at < 0 ? null : parse(part.substring(at + 1));
            if (c != null) out.put(part.substring(0, at), c);
        }
        return out;
    }

    /**
     * {@link #read} 가 읽는 글
     *
     * @param colors 이름 → 색
     * @return 저장할 글
     */
    public static String write(Map<String, Integer> colors) {
        StringBuilder b = new StringBuilder();
        colors.forEach((name, c) -> b.append(b.length() == 0 ? "" : " ").append(name).append('=').append(Palette.hex(c)));
        return b.toString();
    }

    boolean sameButBackground(PocketopColors o) {
        for (Shade s : Shade.values()) if (s != Shade.BACKGROUND && get(s) != o.get(s)) return false;
        return true;
    }

    @Override public boolean equals(Object o) { return o instanceof PocketopColors && ((PocketopColors) o).all.equals(all); }
    @Override public int hashCode() { return all.hashCode(); }
}
