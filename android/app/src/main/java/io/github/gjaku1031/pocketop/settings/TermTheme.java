package io.github.gjaku1031.pocketop.settings;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * 터미널 색 테마 ("터미널 모양", {@link PocketopSettings#TERM_THEME} 의 고를 값): 글자·바탕·커서색과 16색 팔레트. 16~255 는 xterm 표준 계산이다.
 * 들어 있는 몇 개({@link #BUILT_IN}) 가운데 고른다 (테마 파일 가져오기는 0.6.0 에서 없앴다, 결정 114). 안드로이드 API 를 쓰지 않는다 (TermThemeTest).
 */
public final class TermTheme {
    public final String name;
    /** 0xRRGGBB */
    public final int fg, bg;
    /** -1 이면 글자색 */
    public final int cursor;
    /** 16칸, null 이면 libghostty 내장 팔레트 */
    private final int[] palette;

    /**
     * 테마 하나. 색은 아래 24비트만 쓴다.
     *
     * @param name    설정에 저장되는 이름 (열쇠)
     * @param fg      글자색 0xRRGGBB
     * @param bg      바탕색 0xRRGGBB
     * @param cursor  커서 색 0xRRGGBB, 음수면 글자색
     * @param palette ANSI 16색 (앞의 16칸을 베낀다), null 이면 libghostty 내장 팔레트
     */
    public TermTheme(String name, int fg, int bg, int cursor, int[] palette) {
        this.name = name;
        this.fg = fg & 0xffffff;
        this.bg = bg & 0xffffff;
        this.cursor = cursor < 0 ? -1 : cursor & 0xffffff;
        this.palette = palette == null ? null : Arrays.copyOf(palette, 16);
    }

    /**
     * 보일 이름. 내장 기본만 앱의 언어로 바뀐다: name 은 설정에 저장되는 열쇠라 언어와 상관없이 같다
     *
     * @return 화면에 보일 이름
     */
    public String label() { return name.equals(DEFAULT) ? Texts.get(R.string.theme_default) : name; }

    /**
     * ANSI 16색의 사본.
     *
     * @return 16칸 0xRRGGBB 배열, 내장 팔레트를 쓰면 null
     */
    public int[] palette16() { return palette == null ? null : palette.clone(); }

    /**
     * 네이티브에 넘길 배열 {글자, 바탕, 커서, 팔레트 256칸} (팔레트가 없으면 앞의 셋만)
     *
     * @return {@link io.github.gjaku1031.pocketop.vt.GhosttyVt#setColors} 에 넘길 배열 (3칸 또는 259칸)
     */
    public int[] toNative() {
        if (palette == null) return new int[]{fg, bg, cursor};
        int[] out = new int[3 + 256];
        out[0] = fg; out[1] = bg; out[2] = cursor;
        for (int i = 0; i < 256; i++) out[3 + i] = i < 16 ? palette[i] : xterm(i);
        return out;
    }

    /** xterm 256색의 16~255: 6x6x6 색 정육면체 + 회색 24단 */
    static int xterm(int i) {
        if (i >= 232) { int v = 8 + (i - 232) * 10; return v << 16 | v << 8 | v; }
        int n = i - 16, r = n / 36, g = (n / 6) % 6, b = n % 6;
        return lvl(r) << 16 | lvl(g) << 8 | lvl(b);
    }

    private static int lvl(int x) { return x == 0 ? 0 : 55 + x * 40; }

    private static int[] hex(String... s) {
        int[] o = new int[s.length];
        for (int i = 0; i < s.length; i++) o[i] = Integer.parseInt(s[i], 16);
        return o;
    }

    /** 처음 것이 기본 (예전 Pocketop 과 같은 검정 바탕·밝은 회색 글자, 내장 팔레트) */
    @NotShown("설정에 저장되는 열쇠, 보일 때는 label()")
    private static final String DEFAULT = "Pocketop 기본";
    public static final List<TermTheme> BUILT_IN = Collections.unmodifiableList(Arrays.asList(
            new TermTheme(DEFAULT, 0xE6E6E6, 0x000000, -1, null),
            new TermTheme("Catppuccin Mocha", 0xCDD6F4, 0x1E1E2E, 0xF5E0DC, hex(
                    "45475A", "F38BA8", "A6E3A1", "F9E2AF", "89B4FA", "F5C2E7", "94E2D5", "BAC2DE",
                    "585B70", "F38BA8", "A6E3A1", "F9E2AF", "89B4FA", "F5C2E7", "94E2D5", "A6ADC8")),
            new TermTheme("Dracula", 0xF8F8F2, 0x282A36, 0xF8F8F2, hex(
                    "21222C", "FF5555", "50FA7B", "F1FA8C", "BD93F9", "FF79C6", "8BE9FD", "F8F8F2",
                    "6272A4", "FF6E6E", "69FF94", "FFFFA5", "D6ACFF", "FF92DF", "A4FFFF", "FFFFFF")),
            new TermTheme("Solarized Dark", 0x839496, 0x002B36, 0x93A1A1, hex(
                    "073642", "DC322F", "859900", "B58900", "268BD2", "D33682", "2AA198", "EEE8D5",
                    "002B36", "CB4B16", "586E75", "657B83", "839496", "6C71C4", "93A1A1", "FDF6E3")),
            new TermTheme("Solarized Light", 0x657B83, 0xFDF6E3, 0x586E75, hex(
                    "073642", "DC322F", "859900", "B58900", "268BD2", "D33682", "2AA198", "EEE8D5",
                    "002B36", "CB4B16", "586E75", "657B83", "839496", "6C71C4", "93A1A1", "FDF6E3")),
            new TermTheme("Gruvbox Dark", 0xEBDBB2, 0x282828, 0xEBDBB2, hex(
                    "282828", "CC241D", "98971A", "D79921", "458588", "B16286", "689D6A", "A89984",
                    "928374", "FB4934", "B8BB26", "FABD2F", "83A598", "D3869B", "8EC07C", "EBDBB2"))));

    /**
     * 이름으로 찾는다. 없으면(옛 판에서 가져온 테마의 이름 등) 기본
     * @param name 설정에 저장된 이름
     * @return 들어 있는 테마 하나
     */
    public static TermTheme find(String name) {
        for (TermTheme t : BUILT_IN) if (t.name.equals(name)) return t;
        return BUILT_IN.get(0);
    }

    /**
     * 이름이 들어 있는 테마의 것인지 본다 (가져온 설정의 테마가 이 판에 있는지).
     *
     * @param name 설정에 저장된 이름
     * @return 들어 있는 테마의 이름이다
     */
    public static boolean builtIn(String name) {
        for (TermTheme t : BUILT_IN) if (t.name.equals(name)) return true;
        return false;
    }
}
