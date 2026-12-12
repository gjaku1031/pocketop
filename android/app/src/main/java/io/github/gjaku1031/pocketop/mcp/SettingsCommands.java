package io.github.gjaku1031.pocketop.mcp;

import io.github.gjaku1031.pocketop.settings.DeckSettings;
import io.github.gjaku1031.pocketop.terminal.TermTheme;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 설정 명령 (#301 기능 표 "전체 설정 값 → MCP settings.* (+reset)"): {@code settings_list·get·set·reset}.
 * 키는 {@link DeckSettings#ITEMS}(슬라이더·선택)와 그 밖의 둘 — 색 테마 이름, 폰 터미널 글자 크기.
 * 값은 넣기 전에 범위·고를 값을 본다 (화면의 슬라이더는 잘라 넣지만 여기서는 틀린 값을 거절하고 범위를 알린다).
 * 화면 상태(웹 주소·배율)는 설정 값이 아니다.
 * 안드로이드 API 를 쓰지 않는다 (SettingsCommandsTest 가 가짜 {@link Port} 로 돌린다).
 */
public final class SettingsCommands {
    /** 설정 저장소와 화면. 운영은 SharedPreferences "deck" + DeckActivity */
    public interface Port {
        /** 저장된 값 (String·Integer·Float). 저장된 적이 없으면 null = 기본값 */
        Object stored(String key);
        /** 값을 저장한다 (null 이면 지워 기본값으로) */
        void store(String key, Object value);
        /** 바뀐 값을 살아 있는 화면·서비스에 반영한다 */
        void applied(String key);
        /** 고른 터미널 글꼴 파일(files/font.ttf)이 있는지 */
        boolean hasUserFont();
        /** 가져온 색 테마들 */
        List<TermTheme> importedThemes();
    }

    /** ITEMS 밖의 설정 키 */
    static final String[] EXTRA = {DeckSettings.TERM_THEME};

    private SettingsCommands() { }

    public static void add(Commands cs, Port port) {
        cs.add(Command.of("settings_list", "설정 목록")
                .desc("Pocketop 설정의 모든 키와 지금 값·기본값·넣을 수 있는 값을 보여 준다. 설정을 바꾸기 전에 먼저 부른다.")
                .readOnly()
                .body(call -> {
                    StringBuilder sb = new StringBuilder();
                    for (String k : keys()) sb.append(line(port, k)).append('\n');
                    return Reply.ok(sb.toString().trim());
                }));
        cs.add(Command.of("settings_get", "설정 보기")
                .desc("Pocketop 설정 하나의 지금 값·기본값·넣을 수 있는 값.")
                .str("key", "설정 키 (settings_list 의 키)")
                .readOnly()
                .body(call -> {
                    return Reply.ok(line(port, known(call.str("key"))));
                }));
        cs.add(Command.of("settings_set", "설정 바꾸기")
                .desc("Pocketop 설정 하나를 바꾼다. 바로 화면에 반영된다. 넣을 수 있는 값은 settings_get 으로 본다. 되돌리려면 settings_reset.")
                .str("key", "설정 키")
                .str("value", "새 값 (숫자는 숫자 그대로, 선택 항목은 값 이름)")
                .body(call -> {
                    String k = known(call.str("key"));
                    Object before = port.stored(k);
                    Object v = parse(port, k, call.str("value"));
                    port.store(k, v);
                    port.applied(k);
                    return Reply.ok(label(k) + " (" + k + "): " + show(k, before) + " → " + show(k, v));
                }));
        cs.add(Command.of("settings_reset", "설정 기본값으로")
                .desc("Pocketop 설정을 기본값으로 되돌린다. key 를 주면 그 설정만, 안 주면 모든 설정을 (문라이트 PC 는 그대로).")
                .optStr("key", "설정 키 (비우면 전부)")
                .body(call -> {
                    if (call.has("key") && !call.str("key").isEmpty()) {
                        String k = known(call.str("key"));
                        Object before = port.stored(k);
                        port.store(k, null);
                        port.applied(k);
                        return Reply.ok(label(k) + " (" + k + "): " + show(k, before) + " → 기본값 " + show(k, null));
                    }
                    List<String> changed = new ArrayList<>();
                    for (String k : keys()) {
                        if (port.stored(k) == null) continue;
                        port.store(k, null);
                        port.applied(k);
                        changed.add(k);
                    }
                    return Reply.ok(changed.isEmpty() ? "모든 설정이 이미 기본값이에요" : "기본값으로 되돌린 설정 " + changed.size() + "개: " + String.join(", ", changed));
                }));
    }

    static List<String> keys() {
        List<String> ks = new ArrayList<>();
        for (DeckSettings.Item i : DeckSettings.ITEMS) ks.add(i.key);
        ks.addAll(Arrays.asList(EXTRA));
        return ks;
    }

    private static DeckSettings.Item item(String key) {
        for (DeckSettings.Item i : DeckSettings.ITEMS) if (i.key.equals(key)) return i;
        return null;
    }

    private static String known(String key) {
        if (keys().contains(key)) return key;
        // 대소문자만 다른 키는 받아 준다
        for (String k : keys()) if (k.equalsIgnoreCase(key)) return k;
        throw new Call.BadArgs("모르는 설정 키: " + key + " — 있는 키: " + String.join(", ", keys()));
    }

    static String label(String key) {
        DeckSettings.Item i = item(key);
        if (i != null) return i.label;
        switch (key) {
            case DeckSettings.TERM_THEME: return "터미널 색 테마";
            default: return "폰 터미널 글자 크기";
        }
    }

    /** 넣을 수 있는 값 한 줄 */
    static String allowed(Port port, String key) {
        DeckSettings.Item i = item(key);
        if (i instanceof DeckSettings.Slider) {
            DeckSettings.Slider s = (DeckSettings.Slider) i;
            return num(s, s.min) + "~" + num(s, s.max) + s.unit + (s.integer ? " (정수)" : "");
        }
        if (i instanceof DeckSettings.Choice) {
            DeckSettings.Choice c = (DeckSettings.Choice) i;
            StringBuilder sb = new StringBuilder();
            for (int n = 0; n < c.values.length; n++) sb.append(n > 0 ? " | " : "").append(c.values[n]).append("(").append(c.labels[n]).append(")");
            if (c.custom()) sb.append(" | 커스텀: ").append(c.customMin).append("~").append(c.customMax).append(" 정수");
            return sb.toString();
        }
        return String.join(" | ", themeNames(port));   // TERM_THEME (EXTRA 는 이것 하나)
    }

    private static List<String> themeNames(Port port) {
        List<String> names = new ArrayList<>();
        for (TermTheme t : port.importedThemes()) names.add(t.name);
        for (TermTheme t : TermTheme.BUILT_IN) if (!names.contains(t.name)) names.add(t.name);
        return names;
    }

    private static String num(DeckSettings.Slider s, float v) { return s.integer ? String.valueOf((int) v) : trim(v); }

    private static String trim(float v) {
        String t = String.format(java.util.Locale.ROOT, "%.2f", v);
        return t.contains(".") ? t.replaceAll("0+$", "").replaceAll("\\.$", "") : t;
    }

    /** 기본값 (보일 글) */
    static String def(String key) {
        DeckSettings.Item i = item(key);
        if (i instanceof DeckSettings.Slider) return num((DeckSettings.Slider) i, ((DeckSettings.Slider) i).def);
        if (i instanceof DeckSettings.Choice) return ((DeckSettings.Choice) i).def;
        switch (key) {
            case DeckSettings.TERM_THEME: return TermTheme.BUILT_IN.get(0).name;
            default: return "(모니터 글자 크기)";
        }
    }

    /** 저장된 값(없으면 기본값)을 보일 글로 */
    static String show(String key, Object stored) {
        if (stored == null) return def(key);
        if (stored instanceof Float) return trim((Float) stored);
        String s = String.valueOf(stored);
        return s.isEmpty() ? def(key) : s;
    }

    private static String line(Port port, String key) {
        Object v = port.stored(key);
        return key + " = " + show(key, v) + (v == null ? " (기본값)" : " (기본값 " + def(key) + ")") + " — " + label(key) + " [" + allowed(port, key) + "]";
    }

    /** 글로 받은 값을 저장할 꼴로. 맞지 않으면 {@link Call.BadArgs} (범위·고를 값을 알린다) */
    static Object parse(Port port, String key, String text) {
        String t = text.trim();
        DeckSettings.Item i = item(key);
        if (i instanceof DeckSettings.Slider) {
            DeckSettings.Slider s = (DeckSettings.Slider) i;
            float f = number(key, t, s.unit);
            if (f < s.min - 1e-4f || f > s.max + 1e-4f) throw new Call.BadArgs(label(key) + " (" + key + ") 은 " + allowed(port, key) + " 이에요: " + t);
            if (s.integer) return Math.round(f);
            return f;
        }
        if (i instanceof DeckSettings.Choice) {
            DeckSettings.Choice c = (DeckSettings.Choice) i;
            String v = c.pick(t);
            if (v != null) {
                if (key.equals(DeckSettings.TERM_FONT) && v.equals("file") && !port.hasUserFont())
                    throw new Call.BadArgs("고른 글꼴 파일이 아직 없어요. 먼저 font_import 로 ttf·otf 파일을 가져오세요");
                return v;
            }
            throw new Call.BadArgs(label(key) + " (" + key + ") 에 넣을 수 있는 값: " + allowed(port, key) + " — 받은 값: " + t);
        }
        // TERM_THEME (EXTRA 는 이것 하나)
        for (String n : themeNames(port)) if (n.equalsIgnoreCase(t)) return n;
        throw new Call.BadArgs("모르는 색 테마: " + t + " — 있는 테마: " + String.join(" | ", themeNames(port)));
    }

    private static float number(String key, String t, String unit) {
        String n = !unit.isEmpty() && t.endsWith(unit) ? t.substring(0, t.length() - unit.length()).trim() : t;
        try {
            float f = Float.parseFloat(n);
            if (!Float.isNaN(f) && !Float.isInfinite(f)) return f;
        } catch (NumberFormatException ignored) { }
        throw new Call.BadArgs(label(key) + " (" + key + ") 은 숫자여야 해요: " + t);
    }
}
