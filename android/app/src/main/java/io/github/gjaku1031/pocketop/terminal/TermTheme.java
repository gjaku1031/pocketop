package io.github.gjaku1031.pocketop.terminal;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.text.Texts;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * 터미널 색 테마 (#229 "터미널 모양"): 글자·바탕·커서색과 16색 팔레트. 16~255 는 xterm 표준 계산이다.
 * 내장 몇 개({@link #BUILT_IN}) + 가져온 것(ghostty·kitty 테마 파일, {@link #parse}). 안드로이드 API 를 쓰지 않는다 (TermThemeTest).
 */
public final class TermTheme {
    public final String name;
    /** 0xRRGGBB */
    public final int fg, bg;
    /** -1 이면 글자색 */
    public final int cursor;
    /** 16칸, null 이면 libghostty 내장 팔레트 */
    private final int[] palette;

    public TermTheme(String name, int fg, int bg, int cursor, int[] palette) {
        this.name = name;
        this.fg = fg & 0xffffff;
        this.bg = bg & 0xffffff;
        this.cursor = cursor < 0 ? -1 : cursor & 0xffffff;
        this.palette = palette == null ? null : Arrays.copyOf(palette, 16);
    }

    /** 보일 이름. 내장 기본만 앱의 언어로 바뀐다: name 은 설정에 저장되는 열쇠라 언어와 상관없이 같다 */
    public String label() { return name.equals(DEFAULT) ? Texts.get(R.string.theme_default) : name; }

    public int[] palette16() { return palette == null ? null : palette.clone(); }

    /** 네이티브에 넘길 배열 {글자, 바탕, 커서, 팔레트 256칸} (팔레트가 없으면 앞의 셋만) */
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
     * ghostty 테마(`palette = 0=#45475a`, `background = 1e1e2e`, `foreground`, `cursor-color`)나
     * kitty 테마(`color0 #45475a`, `background`, `foreground`, `cursor`)를 읽는다. 바탕과 글자가 없으면 null.
     * 비어 있는 팔레트 칸은 내장 테마의 같은 칸(Pocketop 기본이면 xterm 기본 16색)으로 채운다
     */
    public static TermTheme parse(String name, String text) {
        Integer fg = null, bg = null;
        int cursor = -1;
        int[] pal = new int[16];
        boolean[] have = new boolean[16];
        boolean any = false;
        for (String raw : text.split("\r?\n")) {
            String l = raw.trim();
            if (l.isEmpty() || l.startsWith("#") || l.startsWith(";")) continue;
            String k, v;
            int eq = l.indexOf('=');
            if (eq > 0 && !l.substring(0, eq).trim().contains(" ")) { k = l.substring(0, eq).trim(); v = l.substring(eq + 1).trim(); }
            else {
                String[] p = l.split("\\s+", 2);
                if (p.length < 2) continue;
                k = p[0]; v = p[1].trim();
            }
            k = k.toLowerCase(Locale.ROOT);
            if (k.equals("palette")) {
                int e2 = v.indexOf('=');
                if (e2 < 0) continue;
                Integer idx = num(v.substring(0, e2)), c = color(v.substring(e2 + 1));
                if (idx != null && c != null && idx >= 0 && idx < 16) { pal[idx] = c; have[idx] = true; any = true; }
                continue;
            }
            if (k.startsWith("color") && k.length() <= 7) {
                Integer idx = num(k.substring(5)), c = color(v);
                if (idx != null && c != null && idx >= 0 && idx < 16) { pal[idx] = c; have[idx] = true; any = true; }
                continue;
            }
            Integer c = color(v);
            if (c == null) continue;
            switch (k) {
                case "background": bg = c; break;
                case "foreground": fg = c; break;
                case "cursor": case "cursor-color": cursor = c; break;
                default: break;
            }
        }
        if (fg == null || bg == null) return null;
        if (any) for (int i = 0; i < 16; i++) if (!have[i]) pal[i] = XTERM16[i];
        return new TermTheme(name, fg, bg, cursor, any ? pal : null);
    }

    /** xterm 기본 16색 (가져온 테마의 빈 칸 채우기) */
    static final int[] XTERM16 = hex("000000", "CD0000", "00CD00", "CDCD00", "0000EE", "CD00CD", "00CDCD", "E5E5E5",
            "7F7F7F", "FF0000", "00FF00", "FFFF00", "5C5CFF", "FF00FF", "00FFFF", "FFFFFF");

    private static Integer num(String s) {
        try { return Integer.parseInt(s.trim()); } catch (NumberFormatException e) { return null; }
    }

    /** "#1e1e2e", "1e1e2e", "#fff" */
    static Integer color(String s) {
        String v = s.trim();
        int sp = v.indexOf(' ');
        if (sp > 0) v = v.substring(0, sp);
        if (v.startsWith("#")) v = v.substring(1);
        if (v.matches("[0-9a-fA-F]{3}")) v = "" + v.charAt(0) + v.charAt(0) + v.charAt(1) + v.charAt(1) + v.charAt(2) + v.charAt(2);
        if (!v.matches("[0-9a-fA-F]{6}")) return null;
        return Integer.parseInt(v, 16);
    }

    // ----- 저장 (가져온 테마 목록) -----
    public JSONObject toJson() {
        try {
            JSONObject o = new JSONObject().put("name", name).put("fg", fg).put("bg", bg).put("cursor", cursor);
            if (palette != null) { JSONArray a = new JSONArray(); for (int c : palette) a.put(c); o.put("palette", a); }
            return o;
        } catch (JSONException e) { throw new IllegalStateException(e); }
    }

    public static String encode(List<TermTheme> ts) {
        JSONArray a = new JSONArray();
        for (TermTheme t : ts) a.put(t.toJson());
        return a.toString();
    }

    public static List<TermTheme> decode(String s) {
        List<TermTheme> out = new ArrayList<>();
        if (s == null || s.isEmpty()) return out;
        try {
            JSONArray a = new JSONArray(s);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                JSONArray p = o.optJSONArray("palette");
                int[] pal = null;
                if (p != null && p.length() == 16) { pal = new int[16]; for (int k = 0; k < 16; k++) pal[k] = p.getInt(k); }
                out.add(new TermTheme(o.getString("name"), o.getInt("fg"), o.getInt("bg"), o.optInt("cursor", -1), pal));
            }
        } catch (JSONException e) { return new ArrayList<>(); }
        return out;
    }

    /** 내장·가져온 것과 겹치지 않는 "앞 N" 이름 (지운 뒤 다시 가져와도 겹치지 않게) */
    public static String freeName(String prefix, List<TermTheme> imported) {
        for (int n = 1; ; n++) {
            String name = prefix + " " + n;
            boolean used = false;
            for (TermTheme t : imported) used |= t.name.equals(name);
            for (TermTheme t : BUILT_IN) used |= t.name.equals(name);
            if (!used) return name;
        }
    }

    /** 이름으로 찾기 (가져온 것이 먼저, 없으면 내장, 그래도 없으면 기본) */
    public static TermTheme find(List<TermTheme> imported, String name) {
        for (TermTheme t : imported) if (t.name.equals(name)) return t;
        for (TermTheme t : BUILT_IN) if (t.name.equals(name)) return t;
        return BUILT_IN.get(0);
    }
}
