package io.github.gjaku1031.pocketop;

import io.github.gjaku1031.pocketop.settings.DeckSettings;
import io.github.gjaku1031.pocketop.terminal.TermTheme;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 설정 화면에 무엇을 보이고 누르면 어느 명령을 부르는지 (#15, ADR-0035). 값의 범위와 저장은 명령 코어의 것이고 여기는 고를 것만 안다.
 * <p>
 * 항목을 더하려면 {@link #rows} 의 묶음에 줄 하나, 누름이 명령이면 {@link #press} 에 하나. 줄이 없는 묶음은 화면에 나오지 않는다.
 * 안드로이드 클래스를 쓰지 않는다 (단위 시험). 그리는 쪽은 {@link SettingsView}.
 */
final class SettingsPage {
    private SettingsPage() { }

    /** 왼쪽의 묶음 (기획서 3.2). 우분투는 #17, 연결과 권한은 #18 이 채운다 */
    enum Group {
        LOOK(R.string.settings_group_look), UBUNTU(R.string.settings_group_ubuntu),
        CONNECTION(R.string.settings_group_connection), ABOUT(R.string.settings_group_about);

        private final int title;
        Group(int title) { this.title = title; }
        String title() { return Texts.get(title); }
    }

    /**
     * 화면이 읽는 값.
     * @param stored   저장된 설정 (키 → 값). 저장된 적이 없는 키는 없다
     * @param themes   고를 수 있는 터미널 색 테마
     * @param devBuild 개발판인가
     * @param skip     '생체 확인 건너뛰기' 가 켜져 있다
     * @param version  앱의 판
     */
    record Values(Map<String, ?> stored, List<TermTheme> themes, boolean devBuild, boolean skip, String version) {
        static final Values NONE = new Values(Map.of(), List.of(), false, false, "");

        boolean developer() { return Boolean.TRUE.equals(stored.get(DeckSettings.DEVELOPER)); }
    }

    enum Kind { /** 누르면 고를 것이 뜬다 */ PICK, /** － 와 ＋ */ STEP, /** 켬·끔 */ SWITCH, /** 바로 한다 */ RUN, /** 다른 페이지로 */ OPEN, /** 보기만 */ INFO }

    /** @param value 지금 값 (없으면 null), sub 작은 설명 (없으면 null), on 스위치가 켜졌는지 */
    record Row(String id, Kind kind, String label, String value, String sub, boolean on) { }

    /** 고를 것 하나 */
    record Option(String value, String label, boolean on) { }

    private static final String VERSION = "version", EXPORT = "export", LICENSES = "licenses", SKIP = "skip";

    static List<Group> groups(Values v) {
        List<Group> out = new ArrayList<>();
        for (Group g : Group.values()) if (!rows(g, v).isEmpty()) out.add(g);
        return out;
    }

    static List<Row> rows(Group g, Values v) {
        List<Row> out = new ArrayList<>();
        switch (g) {
            case LOOK:
                out.add(pick(DeckSettings.DECK_COLOR, null, v));
                out.add(new Row(DeckSettings.PHONE_TEXT_SIZE, Kind.STEP, Texts.get(R.string.settings_text_size),
                        slider(DeckSettings.PHONE_TEXT_SIZE).format(number(DeckSettings.PHONE_TEXT_SIZE, v)), Texts.get(R.string.settings_text_size_sub), false));
                out.add(new Row(DeckSettings.TERM_THEME, Kind.PICK, Texts.get(R.string.settings_term_theme), theme(v).label(), null, false));
                out.add(pick(DeckSettings.LANGUAGE, Texts.get(R.string.settings_language_sub), v));
                break;
            case ABOUT:
                out.add(new Row(VERSION, Kind.INFO, Texts.get(R.string.settings_version), v.version, null, false));
                out.add(new Row(EXPORT, Kind.RUN, Texts.get(R.string.settings_export), null, Texts.get(R.string.settings_export_sub), false));
                out.add(new Row(LICENSES, Kind.OPEN, Texts.get(R.string.settings_licenses), null, null, false));
                out.add(new Row(DeckSettings.DEVELOPER, Kind.SWITCH, Texts.get(R.string.settings_developer), null, Texts.get(R.string.settings_developer_sub), v.developer()));
                if (v.developer() && v.devBuild)
                    out.add(new Row(SKIP, Kind.SWITCH, Texts.get(R.string.settings_skip), null, Texts.get(R.string.settings_skip_sub), v.skip));
                break;
            default: break;
        }
        return out;
    }

    private static Row pick(String key, String sub, Values v) {
        DeckSettings.Choice c = (DeckSettings.Choice) DeckSettings.item(key);
        String now = chosen(c, v), label = now;
        for (int n = 0; n < c.values.length; n++) if (c.values[n].equals(now)) label = c.label(n);
        return new Row(key, Kind.PICK, c.label(), label, sub, false);
    }

    private static String chosen(DeckSettings.Choice c, Values v) {
        Object s = v.stored.get(c.key);
        return s == null ? c.def : String.valueOf(s);
    }

    private static TermTheme theme(Values v) {
        Object s = v.stored.get(DeckSettings.TERM_THEME);
        for (TermTheme t : v.themes) if (t.name.equals(s)) return t;
        return TermTheme.BUILT_IN.get(0);
    }

    private static DeckSettings.Slider slider(String key) { return (DeckSettings.Slider) DeckSettings.item(key); }

    private static float number(String key, Values v) {
        Object s = v.stored.get(key);
        return s instanceof Number ? ((Number) s).floatValue() : slider(key).def;
    }

    /** {@link Kind#PICK} 줄의 고를 것 */
    static List<Option> options(String id, Values v) {
        List<Option> out = new ArrayList<>();
        if (id.equals(DeckSettings.TERM_THEME)) {
            for (TermTheme t : v.themes) out.add(new Option(t.name, t.label(), t.name.equals(theme(v).name)));
            return out;
        }
        DeckSettings.Choice c = (DeckSettings.Choice) DeckSettings.item(id);
        for (int n = 0; n < c.values.length; n++) out.add(new Option(c.values[n], c.label(n), c.values[n].equals(chosen(c, v))));
        return out;
    }

    // ================= 누름 → 할 일 =================
    /** 부를 명령과 인자. 명령이 아닌 것은 command 가 null 이고 what 으로 가른다 */
    record Press(What what, String command, Map<String, String> args) {
        enum What { NONE, COMMAND, OPTIONS, LICENSES, SKIP }

        static Press of(What w) { return new Press(w, null, Map.of()); }
        static Press command(String name, Map<String, String> args) { return new Press(What.COMMAND, name, args); }
    }

    static Press press(Row r) {
        switch (r.id) {
            case EXPORT: return Press.command("log_export", Map.of());
            case DeckSettings.DEVELOPER: return Press.command(r.on ? "developer_off" : "developer_on", Map.of());
            case LICENSES: return Press.of(Press.What.LICENSES);
            case SKIP: return Press.of(Press.What.SKIP);
            default: return Press.of(r.kind == Kind.PICK ? Press.What.OPTIONS : Press.What.NONE);
        }
    }

    /** 고른 값을 넣는 명령의 인자 ({@link #SET}) */
    static Map<String, String> set(String key, String value) { return Map.of("key", key, "value", value); }

    static final String SET = "settings_set";

    /** － 나 ＋ 한 칸 (dir -1·1). 끝이면 그 자리다 */
    static Map<String, String> step(String key, int dir, Values v) {
        DeckSettings.Slider s = slider(key);
        float to = Math.max(s.min, Math.min(s.max, number(key, v) + dir * s.step));
        return set(key, s.integer ? String.valueOf(Math.round(to)) : String.valueOf(to));
    }
}
