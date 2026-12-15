package io.github.gjaku1031.pocketop;

import io.github.gjaku1031.pocketop.extension.ExtensionSettings;
import io.github.gjaku1031.pocketop.extension.MutedTargets;
import io.github.gjaku1031.pocketop.input.KeyboardLayout;
import io.github.gjaku1031.pocketop.pacesetter.MonitorPacesetter.Pairing;
import io.github.gjaku1031.pocketop.pacesetter.PacesetterStatus;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.terminal.TermTheme;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.ui.PocketopColors;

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

    /** 왼쪽의 묶음 (기획서 3.2). 우분투의 줄은 {@link SettingsUbuntu} */
    enum Group {
        LOOK(R.string.settings_group_look), TERMINAL(R.string.home_phone_terminal), INPUT(R.string.settings_group_input),
        MONITOR(R.string.monitor_title), UBUNTU(R.string.settings_group_ubuntu),
        CONNECTION(R.string.settings_group_connection), ABOUT(R.string.settings_group_about);

        private final int title;
        Group(int title) { this.title = title; }
        String title() { return Texts.get(title); }
    }

    /**
     * 화면이 읽는 값.
     * @param stored   저장된 설정 (키 → 값). 저장된 적이 없는 키는 없다
     * @param themes   고를 수 있는 터미널 색 테마
     * @param devBuild 폰에서 시험하는 debug 종류인가
     * @param skip     '생체 확인 건너뛰기' 가 켜져 있다
     * @param version  앱의 판
     * @param update   업데이트 상태 한 줄
     * @param connection 저장된 설정이 아니라 폰에서 읽는 것
     * @param ubuntu   우분투 묶음의 값
     * @param keyboard 바깥 키보드에서 읽은 것
     * @param token    업데이트 토큰
     * @param theme    지금 테마의 이름
     * @param monitor  모니터 요약. 폰 화면 상태 모으기가 끼운다 ({@link #monitor(MonitorSummary)})
     * @param extensions 앱의 배경 사진과 확장이 더한 항목. 위와 같이 끼운다 ({@link #extensions(List)})
     */
    record Values(Map<String, ?> stored, List<TermTheme> themes, boolean devBuild, boolean skip, String version, String update, Connection connection,
            SettingsUbuntu.Ubuntu ubuntu, Keyboard keyboard, Token token, String theme, MonitorSummary monitor, List<ExtensionSettings.Shown> extensions) {
        static final Values NONE = new Values(Map.of(), List.of(), false, false, "", "", Connection.NONE, SettingsUbuntu.Ubuntu.NONE, Keyboard.NONE, Token.NONE, "");

        Values(Map<String, ?> stored, List<TermTheme> themes, boolean devBuild, boolean skip, String version, String update, Connection connection,
                SettingsUbuntu.Ubuntu ubuntu, Keyboard keyboard, Token token, String theme) {
            this(stored, themes, devBuild, skip, version, update, connection, ubuntu, keyboard, token, theme, MonitorSummary.NONE, List.of());
        }

        Values monitor(MonitorSummary m) { return new Values(stored, themes, devBuild, skip, version, update, connection, ubuntu, keyboard, token, theme, m, extensions); }
        Values extensions(List<ExtensionSettings.Shown> e) { return new Values(stored, themes, devBuild, skip, version, update, connection, ubuntu, keyboard, token, theme, monitor, e); }

        boolean developer() { return Boolean.TRUE.equals(stored.get(PocketopSettings.DEVELOPER)); }
        boolean serverAgents() { return developer() && Boolean.TRUE.equals(stored.get(PocketopSettings.SERVER_AGENTS)); }
    }

    /**
     * 업데이트 토큰 줄이 읽는 것 (#31). 토큰의 값은 읽지 않는다.
     * @param unneeded 저장소가 공개돼 쓰지 않는다
     * @param days    만료까지 남은 날 (모르면 null)
     * @param problem 마지막 확인이 토큰 때문에 안 된 까닭 (아니면 null)
     */
    record Token(boolean stored, boolean unneeded, Long days, String problem) {
        static final Token NONE = new Token(false, false, null, null);
    }

    /**
     * 연결과 권한 묶음이 읽는 것 (#18).
     * @param wireless  폰의 무선 디버깅이 켜져 있다 (Pocketop 이 쓰기로 했는지와 따로)
     * @param missing   아직 허용하지 않은 권한의 이름
     * @param inputFailure 켜 둔 '다른 앱을 열어도 모니터로' 가 되지 않는 까닭 ({@code shellinput.ShellInput#failure}). 없으면 null
     */
    record Connection(boolean wireless, Pairing pairing, List<String> missing, PacesetterStatus pacesetter, String inputFailure) {
        Connection(boolean wireless, Pairing pairing, List<String> missing, PacesetterStatus pacesetter) { this(wireless, pairing, missing, pacesetter, null); }

        static final Connection NONE = new Connection(false, Pairing.NONE, List.of(), PacesetterStatus.OFF);
    }

    /**
     * 키보드 배열 줄이 읽는 것 (#30).
     * @param readable 이 폰이 안드로이드의 물리 키보드 배열을 읽을 수 있다 (능력표의 키보드 배열 칸)
     * @param detected 읽어서 알아낸 배열. 바깥 키보드가 없거나 알아내지 못했으면 null
     */
    record Keyboard(boolean readable, KeyboardLayout detected) {
        static final Keyboard NONE = new Keyboard(false, null);
    }

    enum Kind { /** 홈과 같은 타일: 누르면 바로 뒤집는다 (결정 66) */ TILE, /** 누르면 고를 것이 뜬다 */ PICK, /** － 와 ＋ */ STEP, /** 켬·끔 */ SWITCH, /** 바로 한다 */ RUN, /** 다른 페이지로 */ OPEN, /** 보기만 */ INFO, /** 보기만, 값이 문제를 알린다 */ PROBLEM, /** 묶음을 설명하는 글 한 줄 (label) */ NOTE,
        /** 값 옆의 '변경 ▾' 단추: 값만으로는 바꿀 수 있는 줄인지 모른다 (#133) */ CHANGE, /** 값 옆의 '목록 보기' 단추: 고르지는 못한다 */ VIEW }

    /** @param value 지금 값 (없으면 null), sub 작은 설명 (없으면 null), on 스위치가 켜졌는지 */
    record Row(String id, Kind kind, String label, String value, String sub, boolean on) { }

    /** 고를 것 하나 */
    record Option(String value, String label, boolean on) { }

    /** 크래시 자동 보고가 무엇을 보내는지. 바로 아래가 켜는 스위치다 */
    static final String CRASH_NOTE = "crash_note";
    private static final String VERSION = "version", EXPORT = "export", LICENSES = "licenses", REPORT = "report", CRASHES = "crashes", UPDATE = "update", SKIP = "skip", EXTENSION_ADD = "extension_add",
            WIRELESS = "wireless", PAIR = "pair", PERMISSIONS = "permissions", GUIDE = "guide", TOKEN = "token", PACER_AGAIN = "pacesetter_again",
            PACER_STATE = "pacesetter_state", TERMINAL_NOTE = "terminal_note", MONITOR_STATE = "monitor_state", CABLE_HELP = "cable_help", MONITOR_NAME = "monitor_name", MONITOR_RESOLUTION = "monitor_resolution",
            /** 파일을 골라 부르는 줄: 줄의 이름이 곧 명령이다 */
            FONT_FILE = "font_import", THEME_FILE = "theme_import";
    /** 파일을 하나 골라 부르는 명령들 */
    static final List<String> FILE_COMMANDS = List.of(FONT_FILE, THEME_FILE);

    static List<Group> groups(Values v) {
        List<Group> out = new ArrayList<>();
        for (Group g : Group.values()) if (!rows(g, v).isEmpty()) out.add(g);
        return out;
    }

    static List<Row> rows(Group g, Values v) {
        List<Row> out = new ArrayList<>();
        switch (g) {
            case LOOK:
                out.add(new Row(PocketopSettings.THEME, Kind.OPEN, Texts.get(R.string.themes_title), v.theme, Texts.get(R.string.themes_sub), false));
                out.add(pick(PocketopSettings.PHONE_COLOR, null, v));
                out.addAll(SettingsExtensions.app(v.extensions));
                out.add(new Row(PocketopSettings.WIDGETS, Kind.OPEN, Texts.get(R.string.widgets_title), null, Texts.get(R.string.widgets_sub), false));
                out.add(pick(PocketopSettings.LANGUAGE, Texts.get(R.string.settings_language_sub), v));
                break;
            case TERMINAL:
                // 명령의 답은 묶음 없이 읽혀 "터미널 글꼴" 이라 하고, 여기서는 묶음이 말하므로 뗀다 (#137)
                out.add(new Row(TERMINAL_NOTE, Kind.NOTE, Texts.get(R.string.settings_terminal_note), null, null, false));
                out.add(steps(PocketopSettings.PHONE_TEXT_SIZE, Texts.get(R.string.settings_text_size), v));
                out.add(new Row(PocketopSettings.TERM_THEME, Kind.PICK, Texts.get(R.string.settings_term_theme), theme(v).label(), null, false));
                out.add(new Row(THEME_FILE, Kind.RUN, Texts.get(R.string.settings_theme_file), null, Texts.get(R.string.settings_theme_file_sub), false));
                out.add(pick(PocketopSettings.TERM_FONT, Texts.get(R.string.settings_term_font), null, v));
                out.add(pick(PocketopSettings.HANGUL_FONT, Texts.get(R.string.settings_hangul_font), null, v));
                out.add(new Row(FONT_FILE, Kind.RUN, Texts.get(R.string.settings_font_file), null, Texts.get(R.string.settings_font_file_sub), false));
                for (String key : List.of(PocketopSettings.LINE_HEIGHT, PocketopSettings.CELL_WIDTH)) out.add(steps(key, slider(key).label(), v));
                out.add(pick(PocketopSettings.CURSOR_SHAPE, Texts.get(R.string.settings_cursor_shape), null, v));
                out.add(pick(PocketopSettings.CURSOR_BLINK, Texts.get(R.string.settings_cursor_blink), null, v));
                break;
            case INPUT:
                out.add(keyboardLayout(v));
                out.add(pick(PocketopSettings.HANGUL_TOGGLE, null, v));
                for (String key : List.of(PocketopSettings.MOUSE_SPEED, PocketopSettings.CURSOR_SCALE)) out.add(steps(key, slider(key).label(), v));
                out.add(shellInput(v));
                break;
            case UBUNTU: out.addAll(SettingsUbuntu.rows(v.ubuntu)); break;
            case MONITOR: monitor(out, v); break;
            case CONNECTION: connection(out, v); break;
            case ABOUT:
                out.add(new Row(VERSION, Kind.INFO, Texts.get(R.string.settings_version), v.version, null, false));
                out.add(new Row(UPDATE, Kind.RUN, Texts.get(R.string.settings_update), v.update, Texts.get(R.string.settings_update_sub), false));
                out.add(pick(PocketopSettings.UPDATE_CHANNEL, Texts.get(R.string.settings_channel_sub), v));
                out.add(new Row(TOKEN, v.token.stored ? Kind.PICK : Kind.RUN, Texts.get(R.string.settings_token), token(v.token), Texts.get(R.string.settings_token_sub), false));
                out.add(new Row(EXPORT, Kind.RUN, Texts.get(R.string.settings_export), null, Texts.get(R.string.settings_export_sub), false));
                out.add(new Row(REPORT, Kind.OPEN, Texts.get(R.string.settings_report), null, Texts.get(R.string.settings_report_sub), false));
                out.add(new Row(CRASH_NOTE, Kind.NOTE, Texts.get(R.string.crash_notice), null, null, false));
                out.add(new Row(PocketopSettings.CRASH_REPORTS, Kind.SWITCH, Texts.get(R.string.setting_crash_reports), null, Texts.get(R.string.setting_crash_reports_sub), Boolean.TRUE.equals(v.stored.get(PocketopSettings.CRASH_REPORTS))));
                out.add(new Row(CRASHES, Kind.OPEN, Texts.get(R.string.crashes_title), null, Texts.get(R.string.crashes_sub), false));
                out.add(new Row(LICENSES, Kind.OPEN, Texts.get(R.string.settings_licenses), null, null, false));
                out.add(new Row(PocketopSettings.DEVELOPER, Kind.SWITCH, Texts.get(R.string.settings_developer), null, Texts.get(R.string.settings_developer_sub), v.developer()));
                // 결정 92: 개발자 옵션 안에만
                if (v.developer()) out.add(new Row(EXTENSION_ADD, Kind.RUN, Texts.get(R.string.settings_extension_add), null, Texts.get(R.string.settings_extension_add_sub), false));
                // #210: 켜면 폰 모달이 경고를 보이고 본인 확인을 받는다 (명령 server_agents_on)
                if (v.developer()) out.add(new Row(PocketopSettings.SERVER_AGENTS, Kind.SWITCH, Texts.get(R.string.settings_server_agents), null, Texts.get(R.string.settings_server_agents_sub), v.serverAgents()));
                if (v.developer() && v.devBuild)
                    out.add(new Row(SKIP, Kind.SWITCH, Texts.get(R.string.settings_skip), null, Texts.get(R.string.settings_skip_sub), v.skip));
                break;
            default: break;
        }
        out.addAll(SettingsExtensions.in(g, v.extensions));
        return out;
    }

    private static void monitor(List<Row> out, Values v) {
        MonitorSummary m = v.monitor;
        Connection c = v.connection;
        if (m.problem() != null) out.add(new Row(MONITOR_STATE, Kind.PROBLEM, Texts.get(R.string.monitor_state), m.problem(), null, false));
        if (!m.connected()) out.add(new Row(CABLE_HELP, Kind.OPEN, Texts.get(R.string.cable_help), null, m.plugged() ? Texts.get(R.string.cable_help_plugged) : null, false));
        out.add(new Row(MONITOR_NAME, Kind.INFO, Texts.get(R.string.monitor_name), m.connected() ? m.name() : Texts.get(R.string.monitor_not_connected), null, false));
        if (m.connected()) {
            out.add(new Row(MONITOR_RESOLUTION, Kind.INFO, Texts.get(R.string.monitor_resolution), m.resolution(), null, false));
            out.add(new Row(PocketopSettings.MONITOR_HZ, m.canPick() ? Kind.CHANGE : Kind.VIEW, MonitorSummary.rateLabel(), m.rateText(),
                    m.pickWaits() ? Texts.get(R.string.monitor_rate_note) : null, false));
        }
        // 기준 화면: 무선 디버깅을 쓰지 않으면 켜고 끌 것이 없고, 페어링 전에는 다시 걸어도 걸리지 않는다. 그때도 지금 상태와 할 일은 보인다
        boolean use = toggle(PocketopSettings.WIRELESS_USE, v).on;
        Row pacer = toggle(PocketopSettings.PACESETTER, v);
        if (use) out.add(new Row(pacer.id, pacer.kind, pacer.label, null, Texts.get(R.string.settings_pacesetter_sub), pacer.on));
        if (use && pacer.on && c.pairing == Pairing.PAIRED)
            out.add(new Row(PACER_AGAIN, Kind.RUN, Texts.get(R.string.settings_pacesetter_again), c.pacesetter.sub(), c.pacesetter.message(), false));
        else if (!use || pacer.on)
            out.add(new Row(PACER_STATE, Kind.INFO, Texts.get(R.string.monitor_pacesetter), c.pacesetter.sub(), c.pacesetter.message(), false));
        Row notices = toggle(PocketopSettings.MONITOR_NOTICES, v);
        out.add(new Row(notices.id, notices.kind, notices.label, null, Texts.get(R.string.settings_monitor_notices_sub), notices.on));
    }

    /** 쓸 수 없어도 켜고 끌 수 있다: 까닭이 풀리면 저절로 된다 */
    private static Row shellInput(Values v) {
        Row r = toggle(PocketopSettings.SHELL_INPUT, v);
        String why = shellInputUnable(v, r.on);
        return new Row(r.id, r.kind, r.label, null, why == null ? Texts.get(R.string.settings_shell_input_sub) : Texts.get(R.string.settings_shell_input_unable, why), r.on);
    }

    /** 입력 상주를 띄울 수 없는 까닭 (null = 쓸 수 있다). 차례는 {@code pacesetter.PhoneShell} 이 붙기 전에 보는 것과 같다: 먼저 풀 것이 먼저다 */
    private static String shellInputUnable(Values v, boolean on) {
        Connection c = v.connection;
        if (!toggle(PocketopSettings.WIRELESS_USE, v).on) return Texts.get(R.string.shell_not_used);
        if (!v.ubuntu.installed()) return Texts.get(R.string.pacer_todo_guest);
        if (c.pairing != Pairing.PAIRED) return Texts.get(R.string.pacer_todo_pair);
        if (!c.wireless) return Texts.get(R.string.pacer_todo_wireless);
        return on ? c.inputFailure : null;
    }

    private static void connection(List<Row> out, Values v) {
        Connection c = v.connection;
        out.add(new Row(WIRELESS, Kind.TILE, Texts.get(R.string.home_wireless), null, Texts.get(c.wireless ? R.string.home_wireless_on : R.string.home_wireless_off), c.wireless));
        Row use = toggle(PocketopSettings.WIRELESS_USE, v);
        // 끈 채로 안 되는 것의 까닭은 #20 의 능력표가 들어오면 그것을 보인다
        out.add(new Row(use.id, use.kind, use.label, null, Texts.get(use.on ? R.string.settings_wireless_use_on : R.string.settings_wireless_use_off), use.on));
        if (use.on) {
            int now = c.pairing == Pairing.PAIRED ? R.string.settings_pair_done : c.pairing == Pairing.LOST ? R.string.settings_pair_lost : R.string.settings_pair_none;
            out.add(new Row(PAIR, Kind.RUN, Texts.get(R.string.settings_pair), Texts.get(now), Texts.get(R.string.settings_pair_sub), false));
        }
        Row auto = toggle(PocketopSettings.AUTO_START, v);
        out.add(new Row(auto.id, auto.kind, auto.label, null, Texts.get(R.string.settings_auto_start_sub), auto.on));
        Row awake = toggle(PocketopSettings.KEEP_AWAKE, v);
        out.add(new Row(awake.id, awake.kind, awake.label, null, Texts.get(R.string.settings_keep_awake_sub), awake.on));
        Row asks = toggle(PocketopSettings.EXTENSION_ASKS, v);
        out.add(new Row(asks.id, asks.kind, asks.label, null, Texts.get(R.string.settings_extension_asks_sub), asks.on));
        refused(out, v, PocketopSettings.EXTENSIONS_BLOCKED, R.string.settings_extensions_blocked, R.string.settings_extensions_blocked_sub);
        refused(out, v, PocketopSettings.EXTENSIONS_MUTED, R.string.settings_extensions_muted, R.string.settings_extensions_muted_sub);
        Object targets = v.stored.get(PocketopSettings.EXTENSION_TARGETS_MUTED);
        for (MutedTargets.Target t : MutedTargets.read(targets == null ? "" : String.valueOf(targets)).all())
            out.add(new Row(PocketopSettings.EXTENSION_TARGETS_MUTED + "\n" + t.ext() + "\n" + t.target(), Kind.RUN, Texts.get(R.string.settings_targets_muted), t.ext() + ": " + t.shown(), Texts.get(R.string.settings_extensions_muted_sub), false));
        out.add(new Row(PERMISSIONS, Kind.OPEN, Texts.get(R.string.settings_permissions),
                c.missing.isEmpty() ? Texts.get(R.string.settings_permissions_ok) : Texts.get(R.string.settings_permissions_missing, String.join(", ", c.missing)), null, false));
        out.add(new Row(GUIDE, Kind.OPEN, Texts.get(R.string.settings_guide), null, null, false));
    }

    /** 사람이 막았거나 알림을 끈 확장들. 누르면 모두 푼다 */
    private static void refused(List<Row> out, Values v, String key, int label, int sub) {
        Object stored = v.stored.get(key);
        java.util.Set<String> ids = PocketopSettings.extensionIds(stored == null ? "" : String.valueOf(stored));
        if (!ids.isEmpty()) out.add(new Row(key, Kind.RUN, Texts.get(label), String.join(", ", ids), Texts.get(sub), false));
    }

    /** 알림을 끈 대상의 줄({@link Press.What#UNMUTE})이 무엇의 것인지 */
    static MutedTargets.Target mutedTarget(Row r) {
        String[] id = r.id.split("\n", 3);
        return new MutedTargets.Target(id[1], id[2]);
    }

    /** 따름이면 지금 무엇으로 정해졌는지까지 보인다: 고르지 않아도 맞는지 알 수 있게 */
    private static Row keyboardLayout(Values v) {
        Row r = pick(PocketopSettings.KEYBOARD_LAYOUT, null, v);
        Object stored = v.stored.get(PocketopSettings.KEYBOARD_LAYOUT);
        boolean follows = KeyboardLayout.of(stored == null ? null : String.valueOf(stored)) == null;
        String now = Texts.get(KeyboardLayout.effective(KeyboardLayout.AUTO, v.keyboard.detected).label);
        String value = !follows ? r.value : v.keyboard.readable ? Texts.get(R.string.settings_keyboard_layout_following, now) : now;
        return new Row(r.id, r.kind, r.label, value,
                Texts.get(v.keyboard.readable ? R.string.settings_keyboard_layout_sub : R.string.settings_keyboard_layout_sub_manual), false);
    }

    /** 확인이 토큰 때문에 안 되면 그 까닭이 먼저다: 넣은 토큰이 틀렸는지 여기서 안다 */
    private static String token(Token t) {
        if (t.problem != null) return t.problem;
        if (!t.stored) return Texts.get(R.string.settings_token_none);
        if (t.unneeded) return Texts.get(R.string.settings_token_unneeded);
        return t.days == null ? Texts.get(R.string.settings_token_set) : t.days < 0 ? Texts.get(R.string.upd_token_expired) : Texts.get(R.string.settings_token_days, t.days);
    }

    /** "on"/"off" 설정의 스위치 줄 */
    private static Row toggle(String key, Values v) {
        PocketopSettings.Choice c = (PocketopSettings.Choice) PocketopSettings.item(key);
        return new Row(key, Kind.SWITCH, c.label(), null, null, "on".equals(chosen(c, v)));
    }

    /** － 와 ＋ 로 바꾸는 줄 */
    private static Row steps(String key, String label, Values v) { return new Row(key, Kind.STEP, label, slider(key).format(number(key, v)), null, false); }

    private static Row pick(String key, String sub, Values v) { return pick(key, PocketopSettings.item(key).label(), sub, v); }

    private static Row pick(String key, String label, String sub, Values v) {
        PocketopSettings.Choice c = (PocketopSettings.Choice) PocketopSettings.item(key);
        String now = chosen(c, v), value = now;
        for (int n = 0; n < c.values.length; n++) if (c.values[n].equals(now)) value = c.label(n);
        if (key.equals(PocketopSettings.PHONE_COLOR) && PocketopColors.parse(now) != null) value = Texts.get(R.string.settings_pocketop_color_theme, now);   // 고를 것에 없는, 테마가 넣은 색
        return new Row(key, Kind.PICK, label, value, sub, false);
    }

    private static String chosen(PocketopSettings.Choice c, Values v) {
        Object s = v.stored.get(c.key);
        return s == null ? c.def : String.valueOf(s);
    }

    private static TermTheme theme(Values v) {
        Object s = v.stored.get(PocketopSettings.TERM_THEME);
        for (TermTheme t : v.themes) if (t.name.equals(s)) return t;
        return TermTheme.BUILT_IN.get(0);
    }

    private static PocketopSettings.Slider slider(String key) { return (PocketopSettings.Slider) PocketopSettings.item(key); }

    private static float number(String key, Values v) {
        Object s = v.stored.get(key);
        return s instanceof Number ? ((Number) s).floatValue() : slider(key).def;
    }

    /** {@link Kind#PICK} 줄의 고를 것 */
    static List<Option> options(String id, Values v) {
        if (SettingsUbuntu.replace(id)) return SettingsUbuntu.options();
        if (id.equals(TOKEN)) return List.of(new Option(TOKEN_SET, Texts.get(R.string.settings_token_again), false), new Option(TOKEN_CLEAR, Texts.get(R.string.settings_token_clear), false));
        List<Option> out = new ArrayList<>();
        if (id.equals(PocketopSettings.TERM_THEME)) {
            for (TermTheme t : v.themes) out.add(new Option(t.name, t.label(), t.name.equals(theme(v).name)));
            return out;
        }
        PocketopSettings.Choice c = (PocketopSettings.Choice) PocketopSettings.item(id);
        for (int n = 0; n < c.values.length; n++) out.add(new Option(c.values[n], c.label(n), c.values[n].equals(chosen(c, v))));
        return out;
    }

    // ================= 누름 → 할 일 =================
    /** 부를 명령과 인자. 명령이 아닌 것은 command 가 null 이고 what 으로 가른다 */
    record Press(What what, String command, Map<String, String> args) {
        enum What { NONE, COMMAND, OPTIONS, LICENSES, REPORT, /** 크래시 자동 보고를 켜고 끄기: 명령이 아니다 (ADR-0056) */ CRASH_REPORTS, CRASHES, WIDGETS, THEMES, SKIP, EXTENSION_ADD, WIRELESS, PERMISSIONS, GUIDE, UNBLOCK, /** 대상 하나의 알림을 켠다 ({@link #mutedTarget}) */ UNMUTE, /** 주사율 창 */ RATES, /** 케이블 안내 */ CABLE_HELP, REFRESH, BACKUP, RESTORE, /** 앱의 배경 사진과 확장이 더한 줄 ({@link ExtensionSettingPresses}) */ EXTENSION, /** 파일을 고른 뒤 command 를 부른다 */ FILE }

        static Press of(What w) { return new Press(w, null, Map.of()); }
        static Press command(String name, Map<String, String> args) { return new Press(What.COMMAND, name, args); }
    }

    static Press press(Row r) {
        if (SettingsExtensions.mine(r)) return Press.of(Press.What.EXTENSION);
        Press ubuntu = SettingsUbuntu.press(r);
        if (ubuntu != null) return ubuntu;
        if (r.id.startsWith(PocketopSettings.EXTENSION_TARGETS_MUTED)) return Press.of(Press.What.UNMUTE);
        switch (r.id) {
            case UPDATE: return Press.command(UPDATE_COMMAND, Map.of());
            case PocketopSettings.MONITOR_HZ: return Press.of(Press.What.RATES);
            case CABLE_HELP: return Press.of(Press.What.CABLE_HELP);
            case EXPORT: return Press.command("log_export", Map.of());
            case PocketopSettings.DEVELOPER: return Press.command(r.on ? "developer_off" : "developer_on", Map.of());
            case PocketopSettings.SERVER_AGENTS: return Press.command(r.on ? "server_agents_off" : "server_agents_on", Map.of());
            case LICENSES: return Press.of(Press.What.LICENSES);
            case REPORT: return Press.of(Press.What.REPORT);
            case PocketopSettings.CRASH_REPORTS: return Press.of(Press.What.CRASH_REPORTS);
            case CRASHES: return Press.of(Press.What.CRASHES);
            case PocketopSettings.WIDGETS: return Press.of(Press.What.WIDGETS);
            case PocketopSettings.THEME: return Press.of(Press.What.THEMES);
            case SKIP: return Press.of(Press.What.SKIP);
            case EXTENSION_ADD: return Press.of(Press.What.EXTENSION_ADD);
            case FONT_FILE: case THEME_FILE: return new Press(Press.What.FILE, r.id, Map.of());
            case TOKEN: return r.kind == Kind.PICK ? Press.of(Press.What.OPTIONS) : Press.command(TOKEN_SET, Map.of());
            case PACER_AGAIN: return Press.command(PACER_COMMAND, Map.of());
            case PocketopSettings.WIRELESS_USE: case PocketopSettings.AUTO_START: case PocketopSettings.MONITOR_NOTICES: case PocketopSettings.PACESETTER: case PocketopSettings.KEEP_AWAKE: case PocketopSettings.EXTENSION_ASKS: case PocketopSettings.SHELL_INPUT: return Press.command(SET, set(r.id, r.on ? "off" : "on"));
            case PocketopSettings.EXTENSIONS_BLOCKED: case PocketopSettings.EXTENSIONS_MUTED: return Press.of(Press.What.UNBLOCK);
            case PAIR: return Press.command(PAIR_COMMAND, Map.of());
            case WIRELESS: return Press.of(Press.What.WIRELESS);
            case PERMISSIONS: return Press.of(Press.What.PERMISSIONS);
            case GUIDE: return Press.of(Press.What.GUIDE);
            default: return Press.of(r.kind == Kind.PICK ? Press.What.OPTIONS : Press.What.NONE);
        }
    }

    /** 고른 값을 넣는 명령의 인자 ({@link #SET}) */
    static Map<String, String> set(String key, String value) { return Map.of("key", key, "value", value); }

    static final String SET = "settings_set";
    private static final String PAIR_COMMAND = "pacesetter_pair", PACER_COMMAND = "pacesetter_apply", TOKEN_SET = "update_token_set", TOKEN_CLEAR = "update_token_clear", UPDATE_COMMAND = "update_check";
    private static final java.util.Set<String> QUIET = java.util.Set.of(SET, PAIR_COMMAND, PACER_COMMAND, TOKEN_SET, TOKEN_CLEAR, UPDATE_COMMAND, FONT_FILE, THEME_FILE);

    /** 잘 된 답을 머리줄에 알리지 않는 명령: 바뀐 것이 줄에 보인다 */
    static boolean quiet(String command) { return QUIET.contains(command) || SettingsUbuntu.quiet(command); }

    /** 고를 것이 값이 아니라 할 일인 줄 (고른 표시가 없다) */
    static boolean actions(String id) { return id.equals(TOKEN) || SettingsUbuntu.replace(id); }

    /** 고른 것 ({@link #options}) 으로 부를 명령 */
    static Press choose(String id, String value) {
        if (id.equals(TOKEN)) return Press.command(value, Map.of());
        return SettingsUbuntu.replace(id) ? SettingsUbuntu.choose(value) : Press.command(SET, set(id, value));
    }

    /** － 나 ＋ 한 칸 (dir -1·1). 끝이면 그 자리다 */
    static Map<String, String> step(String key, int dir, Values v) {
        PocketopSettings.Slider s = slider(key);
        float to = Math.max(s.min, Math.min(s.max, number(key, v) + dir * s.step));
        // 0.05 씩 더하면 1.0999999 같은 값이 남는다
        return set(key, s.integer ? String.valueOf(Math.round(to)) : String.format(java.util.Locale.ROOT, "%.2f", to));
    }
}
