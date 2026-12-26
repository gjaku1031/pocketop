package io.github.gjaku1031.pocketop.command;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.settings.AskToTurnOn;
import io.github.gjaku1031.pocketop.settings.CommandLocked;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.settings.TermTheme;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 설정 명령: {@code settings_list·get·set·reset}.
 * 키는 {@link PocketopSettings#ITEMS}(슬라이더·선택)와 그 밖의 둘 — 색 테마 이름, 폰 터미널 글자 크기.
 * 값은 넣기 전에 범위·고를 값을 본다 (화면의 슬라이더는 잘라 넣지만 여기서는 틀린 값을 거절하고 범위를 알린다).
 * 화면 상태(웹 주소·배율)는 설정 값이 아니다.
 * 명령으로 바뀌지 않는 열쇠({@link CommandLocked}: 무선 디버깅 쓰기 등)는 화면 밖에서 온 set·reset 을 값과 상관없이 거절하고(끝 코드 6), reset-all 은 건너뛴다.
 * 켜려면 폰 허용이 필요한 열쇠({@link AskToTurnOn}: 입력 상주)는 화면 밖에서 온 set 이 켜는 값이면 폰 허용을 받는다. 끄기·reset(기본값 끔)은 그대로.
 * 저장된 값끼리 견주지 않는다: 설정 값은 켬인데 안드로이드에서 꺼 둔 무선 디버깅을 "같은 값" 쓰기로 다시 켜는 길이 생긴다.
 * 안드로이드 API 를 쓰지 않는다 (SettingsCommandsTest 가 가짜 {@link Port} 로 돌린다).
 */
public final class SettingsCommands {
    /** 설정 저장소와 화면. 운영은 SharedPreferences "pocketop" + PocketopActivity */
    public interface Port {
        /**
         * 저장된 값을 읽는다.
         *
         * @param key 설정 키
         * @return String·Integer·Float. 저장된 적이 없으면 null (기본값을 쓴다)
         */
        Object stored(String key);
        /**
         * 값을 저장한다.
         *
         * @param key   설정 키
         * @param value String·Integer·Float, null 이면 지워 기본값으로
         */
        void store(String key, Object value);
        /**
         * 바뀐 값을 살아 있는 화면·서비스에 반영한다.
         *
         * @param key 바뀐 설정 키
         */
        void applied(String key);
        /**
         * 이 폰에서 안 되는 설정인지 능력표로 본다.
         *
         * @param key 설정 키
         * @return 안 되면 그 까닭 (사용자 글), 되면 null
         */
        String unsupported(String key);
    }

    /** ITEMS 밖의 설정 키 */
    static final String[] EXTRA = {PocketopSettings.TERM_THEME};

    private SettingsCommands() { }

    /**
     * 설정 명령을 넣는다.
     *
     * @param cs   넣을 명령 코어
     * @param port 설정 저장소와 화면
     */
    public static void add(Commands cs, Port port) {
        cs.add(Command.of("settings_list", Texts.get(R.string.set_list_title)).fromServer().grade(Grade.ALWAYS)
                .desc(Texts.get(R.string.set_list_desc))
                .body(call -> {
                    StringBuilder sb = new StringBuilder();
                    for (String k : keys()) sb.append(line(port, k)).append('\n');
                    return Reply.ok(sb.toString().trim());
                }));
        cs.add(Command.of("settings_get", Texts.get(R.string.set_get_title)).fromServer().grade(Grade.ALWAYS)
                .desc(Texts.get(R.string.set_get_desc))
                .str("key", Texts.get(R.string.set_get_key))
                .body(call -> {
                    return Reply.ok(line(port, known(call.str("key"))));
                }));
        cs.add(Command.of("settings_set", Texts.get(R.string.set_set_title)).fromServer().grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.set_set_desc))
                .str("key", Texts.get(R.string.set_set_key))
                .str("value", Texts.get(R.string.set_set_value))
                .check(call -> {
                    serverKey(call);
                    return notHere(port, call);
                })
                .asksWhen(call -> turnsOn(port, call))
                .warn(call -> Texts.get(R.string.set_ask_turn_on, call.str("key"), call.str("value")))
                .inTurn()
                .body(call -> {
                    String k = known(call.str("key"));
                    screenOnly(call, k);
                    Object before = port.stored(k);
                    Object v = parse(port, k, call.str("value"));
                    ownCommand(call, k, v);
                    port.store(k, v);
                    port.applied(k);
                    return Reply.ok(label(k) + " (" + k + "): " + show(k, before) + " → " + show(k, v));
                }));
        cs.add(Command.of("settings_reset", Texts.get(R.string.set_reset_title)).fromServer().grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.set_reset_desc))
                .str("key", Texts.get(R.string.set_reset_key))
                .check(SettingsCommands::serverKey)
                .inTurn()
                .body(call -> {
                    String k = known(call.str("key"));
                    screenOnly(call, k);
                    Object before = port.stored(k);
                    if (keptOff(port, call, k)) return Reply.ok(Texts.get(R.string.set_kept_off, k));
                    port.store(k, null);
                    port.applied(k);
                    return Reply.ok(Texts.get(R.string.set_reset_one, label(k), k, show(k, before), show(k, null)));
                }));
        // 모두 되돌리기는 되돌릴 수 없는 일이라 폰 허용 뒤에 둔다 (ADR-0070 결정 3)
        cs.add(Command.of("settings_reset_all", Texts.get(R.string.set_reset_all_title)).cli("settings reset-all")
                .desc(Texts.get(R.string.set_reset_all_desc))
                .dangerous()
                .inTurn()
                .body(call -> {
                    List<String> changed = new ArrayList<>();
                    List<String> kept = new ArrayList<>();
                    List<String> keptOff = new ArrayList<>();
                    for (String k : keys()) {
                        if (port.stored(k) == null) continue;
                        if (locked(call, k)) { kept.add(k); continue; }
                        if (keptOff(port, call, k)) { keptOff.add(k); continue; }
                        port.store(k, null);
                        port.applied(k);
                        changed.add(k);
                    }
                    String done = changed.isEmpty() ? Texts.get(R.string.set_reset_nothing) : Texts.get(R.string.set_reset_done, changed.size(), String.join(", ", changed));
                    if (!kept.isEmpty()) done += "\n" + Texts.get(R.string.set_reset_kept_locked, String.join(", ", kept));
                    if (!keptOff.isEmpty()) done += "\n" + Texts.get(R.string.set_kept_off, String.join(", ", keptOff));
                    return Reply.ok(done);
                }));
    }

    /** 화면 밖에서 온 일이고 명령으로 바뀌지 않는 열쇠인가 */
    private static boolean locked(Call call, String key) { return !call.byHand() && CommandLocked.locked("pocketop", key); }

    /**
     * 화면 밖에서 온 {@code settings set} 이 켜려면 폰 허용이 필요한 열쇠를 켜는가 ({@link AskToTurnOn}). 폰 화면에서 사람이 켜는 것은 묻지 않는다.
     * 지금 값과 견주지 않는다: 이미 켜진 것을 "켬" 으로 쓰는 것도 묻는다 (저장소 값과 실제 상태가 어긋난 때 켜는 길이 되지 않게, 리뷰 B2 와 같은 까닭).
     * @param port 설정 저장소 (값 읽기)
     * @param call 이 부름
     * @return 폰 허용을 받아야 하면 true. 모르는 열쇠·틀린 값이면 {@link Call.BadArgs}
     */
    static boolean turnsOn(Port port, Call call) {
        if (call.byHand()) return false;
        String k = known(call.str("key"));
        return AskToTurnOn.listed("pocketop", k) && AskToTurnOn.rule(k).onCommand() == null
                && AskToTurnOn.turnsOn("pocketop", k, parse(port, k, call.str("value")));
    }

    /**
     * 이 폰에서 안 되는 설정을 켜는가. 끄는 값과 되돌리기는 받는다: 다른 폰에서 옮겨 온 켜진 값을 끌 수 있게.
     * 되는지 아직 모르면(셸이 답하기 전) 받는다.
     *
     * @return 켜지 못하는 까닭, 받아도 되면 null
     */
    private static String notHere(Port port, Call call) {
        String k = known(call.str("key")), why = port.unsupported(k);
        if (why == null || PocketopSettings.offValue(k).equals(String.valueOf(parse(port, k, call.str("value"))))) return null;
        return k + ": " + Texts.get(R.string.capability_setting_unsupported, why);
    }

    /** 화면 밖에서 명령으로 바뀌지 않는 열쇠를 건드리면 저장소에 닿기 전에 거절한다 ({@link Exit#NOT_A_COMMAND}) */
    /**
     * 서버(원격 통로)에서는 바꾸지 못하는 열쇠를 묻기 전에 거절한다 ({@code settings.ServerLocked}). 명령으로 안 바뀌는 열쇠는 몸통이 끝 6 으로 거절한다.
     * @param call 이 부름
     * @return 늘 null (거절은 {@link Call.BadArgs} 로, 끝 {@link Exit#NOT_FROM_SERVER})
     */
    private static String serverKey(Call call) {
        if (call.entrance() != Entrance.REMOTE) return null;
        String k = known(call.str("key"));
        if (io.github.gjaku1031.pocketop.settings.ServerLocked.locked(k) && !locked(call, k))
            throw new Call.BadArgs(Texts.get(R.string.set_not_from_server, k), Exit.NOT_FROM_SERVER);
        return null;
    }

    private static void screenOnly(Call call, String key) {
        if (!locked(call, key)) return;
        NotCommands.Item i = NotCommands.forSetting(key);
        throw new Call.BadArgs(i != null ? NotCommands.why(i) : NotCommands.why(key), Exit.NOT_A_COMMAND);
    }

    /**
     * 켜는 명령이 따로 있는 열쇠(카메라·마이크, {@link AskToTurnOn.Rule#onCommand})를 화면 밖에서 켜는 쓰기는 그 명령으로 안내하며 거절한다.
     * 그 명령은 폰 허용을 받고 서버에서는 안 된다. 끄는 값은 그대로 받는다.
     */
    private static void ownCommand(Call call, String key, Object value) {
        AskToTurnOn.Rule r = AskToTurnOn.rule(key);
        if (call.byHand() || r == null || r.onCommand() == null || !AskToTurnOn.turnsOn("pocketop", key, value)) return;
        throw new Call.BadArgs(Texts.get(R.string.cmd_media_use_command, key, r.onCommand()), Exit.USAGE);
    }

    /**
     * 화면 밖에서 온 되돌리기가 이 열쇠를 지우면(기본값) 꺼진 것이 켜지는가 ({@link AskToTurnOn#held}). 그러면 지금 값 그대로 둔다.
     * @param port 설정 저장소
     * @param call 이 부름
     * @param key  열쇠
     * @return 지우지 않고 둘 것이면 true
     */
    private static boolean keptOff(Port port, Call call, String key) {
        if (call.byHand()) return false;
        Map<String, Object> now = new java.util.HashMap<>();
        Object v = port.stored(key);
        if (v != null) now.put(key, v);
        return AskToTurnOn.held("pocketop", key, null, now);
    }

    /** @return 명령으로 다루는 설정 키 모두: {@link PocketopSettings#ITEMS} 의 차례에 {@code EXTRA} 를 붙인 것 */
    public static List<String> keys() {
        List<String> ks = new ArrayList<>();
        for (PocketopSettings.Item i : PocketopSettings.ITEMS) ks.add(i.key);
        ks.addAll(Arrays.asList(EXTRA));
        return ks;
    }

    private static PocketopSettings.Item item(String key) {
        for (PocketopSettings.Item i : PocketopSettings.ITEMS) if (i.key.equals(key)) return i;
        return null;
    }

    private static String known(String key) {
        if (keys().contains(key)) return key;
        // 대소문자만 다른 키는 받아 준다
        for (String k : keys()) if (k.equalsIgnoreCase(key)) return k;
        throw new Call.BadArgs(Texts.get(R.string.set_unknown, key, String.join(", ", keys())));
    }

    static String label(String key) {
        PocketopSettings.Item i = item(key);
        if (i != null) return i.label();
        switch (key) {
            case PocketopSettings.TERM_THEME: return Texts.get(R.string.set_theme);
            default: return Texts.get(R.string.set_phone_font);
        }
    }

    /** 넣을 수 있는 값 한 줄 */
    static String allowed(Port port, String key) {
        PocketopSettings.Item i = item(key);
        if (i instanceof PocketopSettings.Slider) {
            PocketopSettings.Slider s = (PocketopSettings.Slider) i;
            return num(s, s.min) + "~" + num(s, s.max) + s.unit + (s.integer ? " " + Texts.get(R.string.set_integer) : "");
        }
        if (i instanceof PocketopSettings.Choice) {
            PocketopSettings.Choice c = (PocketopSettings.Choice) i;
            StringBuilder sb = new StringBuilder();
            for (int n = 0; n < c.values.length; n++) sb.append(n > 0 ? " | " : "").append(c.values[n]).append("(").append(c.label(n)).append(")");
            if (c.custom()) sb.append(" | ").append(Texts.get(R.string.set_custom, String.valueOf(c.customMin), String.valueOf(c.customMax)));
            if (key.equals(PocketopSettings.PHONE_COLOR)) sb.append(" | ").append(Texts.get(R.string.set_hex_color));   // 직접 고른 색 (BackgroundColor#pick)
            return sb.toString();
        }
        return themeNames(port);   // TERM_THEME (EXTRA 는 이것 하나)
    }

    /** 이름 → 들어 있는 테마 */
    private static Map<String, TermTheme> themes(Port port) {
        Map<String, TermTheme> all = new LinkedHashMap<>();
        for (TermTheme t : TermTheme.BUILT_IN) all.put(t.name, t);
        return all;
    }

    private static String themeNames(Port port) { return themes(port).values().stream().map(TermTheme::label).collect(Collectors.joining(" | ")); }

    private static String num(PocketopSettings.Slider s, float v) { return s.integer ? String.valueOf((int) v) : trim(v); }

    private static String trim(float v) {
        String t = String.format(java.util.Locale.ROOT, "%.2f", v);
        return t.contains(".") ? t.replaceAll("0+$", "").replaceAll("\\.$", "") : t;
    }

    /** 기본값 (보일 글) */
    static String def(String key) {
        PocketopSettings.Item i = item(key);
        if (i instanceof PocketopSettings.Slider) return num((PocketopSettings.Slider) i, ((PocketopSettings.Slider) i).def);
        if (i instanceof PocketopSettings.Choice) return ((PocketopSettings.Choice) i).def;
        switch (key) {
            case PocketopSettings.TERM_THEME: return TermTheme.BUILT_IN.get(0).label();
            default: return Texts.get(R.string.set_phone_font_default);
        }
    }

    /** 저장된 값(없으면 기본값)을 보일 글로 */
    static String show(String key, Object stored) {
        if (stored == null) return def(key);
        if (stored instanceof Float) return trim((Float) stored);
        String s = String.valueOf(stored);
        if (key.equals(PocketopSettings.TERM_THEME) && s.equals(TermTheme.BUILT_IN.get(0).name)) return def(key);
        return s.isEmpty() ? def(key) : s;
    }

    private static String line(Port port, String key) {
        Object v = port.stored(key);
        String why = port.unsupported(key);
        return key + " = " + show(key, v) + " " + (v == null ? Texts.get(R.string.set_line_is_default) : Texts.get(R.string.set_line_default, def(key))) + " — " + label(key) + " [" + allowed(port, key) + "]"
                + (why == null ? "" : " · " + Texts.get(R.string.capability_setting_unsupported, why));
    }

    /** 글로 받은 값을 저장할 꼴로. 맞지 않으면 {@link Call.BadArgs} (범위·고를 값을 알린다) */
    static Object parse(Port port, String key, String text) {
        String t = text.trim();
        PocketopSettings.Item i = item(key);
        if (i instanceof PocketopSettings.Slider) {
            PocketopSettings.Slider s = (PocketopSettings.Slider) i;
            float f = number(key, t, s.unit);
            if (f < s.min - 1e-4f || f > s.max + 1e-4f) throw new Call.BadArgs(Texts.get(R.string.set_out_of_range, label(key), key, allowed(port, key), t));
            if (s.integer) return Math.round(f);
            return f;
        }
        if (i instanceof PocketopSettings.Choice) {
            PocketopSettings.Choice c = (PocketopSettings.Choice) i;
            String v = c.pick(t);
            if (v != null) return v;
            throw new Call.BadArgs(Texts.get(R.string.set_not_a_choice, label(key), key, allowed(port, key), t));
        }
        // TERM_THEME (EXTRA 는 이것 하나)
        for (TermTheme n : themes(port).values()) if (n.label().equalsIgnoreCase(t) || n.name.equalsIgnoreCase(t)) return n.name;
        throw new Call.BadArgs(Texts.get(R.string.set_unknown_theme, t, themeNames(port)));
    }

    private static float number(String key, String t, String unit) {
        String n = !unit.isEmpty() && t.endsWith(unit) ? t.substring(0, t.length() - unit.length()).trim() : t;
        try {
            float f = Float.parseFloat(n);
            if (!Float.isNaN(f) && !Float.isInfinite(f)) return f;
        } catch (NumberFormatException ignored) { }
        throw new Call.BadArgs(Texts.get(R.string.set_number, label(key), key, t));
    }
}
