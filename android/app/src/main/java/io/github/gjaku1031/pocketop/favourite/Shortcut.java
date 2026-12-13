package io.github.gjaku1031.pocketop.favourite;

import io.github.gjaku1031.pocketop.input.KeyboardLayout;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 모니터로 보낼 단축키 하나 (#157): 수식키 몇 개와 키 하나. {@code Ctrl+Shift+I} 처럼 적는다. 수식키만도 된다 ({@code Meta}: 시작 메뉴).
 * 잇달아 치는 조합(Ctrl+K 다음 Ctrl+S)은 없다.
 * <p>
 * 글자는 자리가 아니라 글자로 기억한다: 데스크탑은 자리(스캔코드)를 받아 제 배열로 풀므로 보낼 때의 배열에서 그 글자의 자리를 찾고,
 * 스트림 PC 로 가는 길(안드로이드 키코드)은 글자를 그대로 나르므로 미국 배열의 자리를 준다.
 * 안드로이드 클래스를 쓰지 않는다 (단위 시험).
 *
 * @param key 글자 하나(소문자)나 {@link #NAMED} 의 이름. 수식키만이면 빈 글
 */
public record Shortcut(Set<Mod> mods, String key) {
    /** 누르는 차례. 값은 리눅스 키 번호 (왼쪽 것) */
    enum Mod {
        CTRL("Ctrl", 29), SHIFT("Shift", 42), ALT("Alt", 56), META("Meta", 125);

        final String shown;
        final int scan;
        Mod(String shown, int scan) { this.shown = shown; this.scan = scan; }
    }

    /** 보기로 쓰는 글. 두 언어에서 같다 */
    public static final String EXAMPLE = "Ctrl+Shift+I";

    private static final Map<String, Mod> MODS = Map.ofEntries(Map.entry("ctrl", Mod.CTRL), Map.entry("control", Mod.CTRL), Map.entry("shift", Mod.SHIFT),
            Map.entry("alt", Mod.ALT), Map.entry("option", Mod.ALT), Map.entry("meta", Mod.META), Map.entry("win", Mod.META), Map.entry("windows", Mod.META),
            Map.entry("super", Mod.META), Map.entry("cmd", Mod.META), Map.entry("command", Mod.META), Map.entry("⌘", Mod.META));

    /** 이름 있는 키: 보일 이름 → 리눅스 키 번호 */
    private static final Map<String, Integer> NAMED = new LinkedHashMap<>();
    /** 달리 적는 이름 → {@link #NAMED} 의 이름 */
    private static final Map<String, String> ALSO = Map.of("escape", "Esc", "return", "Enter", "del", "Delete", "ins", "Insert", "pgup", "PageUp", "pgdn", "PageDown", "printscreen", "Print", "prtsc", "Print");

    static {
        NAMED.put("Esc", 1);
        NAMED.put("Backspace", 14);
        NAMED.put("Tab", 15);
        NAMED.put("Enter", 28);
        NAMED.put("Space", 57);
        NAMED.put("\\", 43);   // 배열의 글자 표에 이 자리가 없다
        for (int i = 1; i <= 10; i++) NAMED.put("F" + i, 58 + i);
        NAMED.put("F11", 87);
        NAMED.put("F12", 88);
        NAMED.put("Print", 99);
        NAMED.put("Home", 102);
        NAMED.put("Up", 103);
        NAMED.put("PageUp", 104);
        NAMED.put("Left", 105);
        NAMED.put("Right", 106);
        NAMED.put("End", 107);
        NAMED.put("Down", 108);
        NAMED.put("PageDown", 109);
        NAMED.put("Insert", 110);
        NAMED.put("Delete", 111);
    }

    /** 적은 글을 읽는다. 대소문자와 빈칸은 가리지 않는다. 읽을 수 없으면 null */
    public static Shortcut parse(String typed) {
        EnumSet<Mod> mods = EnumSet.noneOf(Mod.class);
        String key = "";
        for (String part : typed.strip().split("\\+", -1)) {
            String word = part.strip().toLowerCase(Locale.ROOT);
            if (word.isEmpty() || !key.isEmpty()) return null;   // 키는 맨 끝에 하나다
            Mod m = MODS.get(word);
            if (m != null) {
                if (!mods.add(m)) return null;
                continue;
            }
            key = key(word);
            if (key == null) return null;
        }
        return new Shortcut(Set.copyOf(mods), key);
    }

    private static String key(String word) {
        if (ALSO.containsKey(word)) return ALSO.get(word);
        for (String n : NAMED.keySet()) if (n.equalsIgnoreCase(word)) return n;
        if (word.length() != 1) return null;
        for (KeyboardLayout l : KeyboardLayout.values()) if (l.scan(word.charAt(0)) > 0) return word;
        return null;
    }

    /** 저장하고 보이는 꼴. 수식키의 차례는 늘 같다 */
    public String text() {
        List<String> parts = new ArrayList<>();
        for (Mod m : Mod.values()) if (mods.contains(m)) parts.add(m.shown);
        if (!key.isEmpty()) parts.add(key.length() == 1 ? key.toUpperCase(Locale.ROOT) : key);
        return String.join("+", parts);
    }

    /** 누르면 글자가 찍히지 않는 조합이다: Ctrl·Alt·Meta 가 들었거나 F1~F12 */
    public boolean command() {
        if (key.isEmpty()) return false;
        return mods.contains(Mod.CTRL) || mods.contains(Mod.ALT) || mods.contains(Mod.META) || key.length() > 1 && key.matches("F[0-9]+");
    }

    /**
     * 지금 누른 키가 이것인가. 수식키는 모두 꼭 같아야 한다
     * @param scan 누른 키의 리눅스 키 번호
     * @param layout 그 키보드의 배열
     */
    public boolean pressed(int scan, boolean ctrl, boolean shift, boolean alt, boolean meta, KeyboardLayout layout) {
        if (key.isEmpty() || ctrl != mods.contains(Mod.CTRL) || alt != mods.contains(Mod.ALT) || meta != mods.contains(Mod.META)) return false;
        List<Integer> scans = scans(layout);
        return scan == scans.get(scans.size() - 1) && shift == scans.contains(Mod.SHIFT.scan);
    }

    /**
     * 누르는 차례대로의 리눅스 키 번호. 떼는 것은 거꾸로다. Shift 를 눌러야 찍히는 글자(Ctrl+?)에는 Shift 를 더한다.
     * 숫자에는 더하지 않는다: 숫자에 Shift 가 드는 배열(프랑스)에서도 단축키는 그 자리를 그냥 친다
     * @param layout 받는 쪽이 자리를 푸는 배열
     */
    public List<Integer> scans(KeyboardLayout layout) {
        Set<Mod> held = EnumSet.noneOf(Mod.class);
        held.addAll(mods);
        int scan = 0;
        if (!key.isEmpty()) {
            Integer named = NAMED.get(key);
            char c = key.charAt(0);
            KeyboardLayout on = layout;
            // 그 배열에 없는 글자: 있는 배열(미국이 처음)의 자리라도 친다
            if (named == null && on.scan(c) == 0) for (KeyboardLayout l : KeyboardLayout.values()) if (l.scan(c) > 0) { on = l; break; }
            scan = named != null ? named : on.scan(c);
            if (named == null && on.shifted(c) && !Character.isDigit(c)) held.add(Mod.SHIFT);
        }
        List<Integer> out = new ArrayList<>();
        for (Mod m : Mod.values()) if (held.contains(m)) out.add(m.scan);
        if (scan > 0) out.add(scan);
        return out;
    }
}
