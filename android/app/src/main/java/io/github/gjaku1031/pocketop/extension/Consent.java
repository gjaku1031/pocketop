package io.github.gjaku1031.pocketop.extension;

import static io.github.gjaku1031.pocketop.extension.Manifest.map;
import static io.github.gjaku1031.pocketop.extension.Manifest.maps;
import static io.github.gjaku1031.pocketop.extension.Manifest.strings;
import static io.github.gjaku1031.pocketop.extension.UntrustedText.argv;
import static io.github.gjaku1031.pocketop.extension.UntrustedText.word;

import androidx.annotation.StringRes;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.notice.DeckRequest;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 설치 확인창의 글 (규격 3.3 의 표, 결정 18·33·68). manifest 에 적힌 권한과 명령을 빠짐없이 늘어놓는다.
 * 문구는 모두 앱의 것이다: 제작자가 쓴 설명은 넣지 않고, 테마의 이름만 따옴표 안에 보인다. 경로와 명령은 {@link UntrustedText} 를 거친다.
 * 안드로이드 화면을 쓰지 않는다 (단위 시험).
 */
final class Consent {
    /** 셸·로그인·데스크탑이 뜰 때 저절로 읽거나 돌리는 자리 */
    private static final List<String> LOGIN = List.of("~/.bashrc", "~/.bash_profile", "~/.bash_login", "~/.bash_logout", "~/.profile",
            "~/.zshrc", "~/.zshenv", "~/.zprofile", "~/.zlogin", "~/.config/fish", "~/.xprofile", "~/.xsessionrc", "~/.xinitrc", "~/.pam_environment",
            "~/.config/autostart", "~/.config/autostart-scripts", "~/.config/environment.d", "~/.config/plasma-workspace/env", "~/.config/plasma-workspace/shutdown",
            "/etc/profile", "/etc/profile.d", "/etc/bash.bashrc", "/etc/environment", "/etc/environment.d", "/etc/zsh", "/etc/fish",
            "/etc/xdg/autostart", "/etc/xdg/plasma-workspace", "/etc/X11/Xsession.d", "/etc/ld.so.preload");
    /** apt 가 무엇을 믿고 어디서 받을지 */
    private static final List<String> APT_SOURCES = List.of("/etc/apt/sources.list", "/etc/apt/sources.list.d", "/etc/apt/trusted.gpg",
            "/etc/apt/trusted.gpg.d", "/etc/apt/keyrings", "/usr/share/keyrings");

    private final Manifest m;
    private final List<DeckRequest.Group> groups = new ArrayList<>();

    private Consent(Manifest m) { this.m = m; }

    /** 폰 모달에 띄울 요청 */
    static DeckRequest request(Manifest m, Origin from) {
        String warning = from.kind() == Origin.Kind.OFFICIAL ? null
                : from.kind() == Origin.Kind.FILE ? Texts.get(R.string.ext_unchecked_file) : Texts.get(R.string.ext_unchecked, word(from.owner()));
        String name = UntrustedText.name(Manifest.localized(m.json().get("name"), Texts.locale().getLanguage()), m.id());
        String body = Texts.get(R.string.ext_install_body, m.id(), m.version());
        return DeckRequest.approve(Texts.get(R.string.ext_install_title, name), warning == null ? body : body + "\n" + warning,
                new DeckRequest.Checklist(warning, Texts.get(R.string.ext_full_access), groups(m)));
    }

    /** 확인창의 줄들, 규격의 표 차례. 빈 묶음은 없다 */
    static List<DeckRequest.Group> groups(Manifest m) {
        Consent c = new Consent(m);
        c.packages();
        c.files();
        c.scripts();
        c.themes();
        c.commands();
        return c.groups;
    }

    private void add(String title, List<String> lines, boolean loud) { if (!lines.isEmpty()) groups.add(new DeckRequest.Group(title, List.copyOf(lines), loud)); }
    private void add(@StringRes int title, List<String> lines, boolean loud) { add(Texts.get(title), lines, loud); }

    // ================= 깔고 쓰는 것 =================
    private void packages() {
        Map<String, Object> p = m.permissions();
        add(R.string.ext_apt, strings(p, "apt"), false);
        add(R.string.ext_script_packages, strings(p, "scriptPackages"), true);
        List<String> assets = new ArrayList<>(), uses = new ArrayList<>();
        long total = 0;
        for (Map<String, Object> a : m.items("assets")) {
            total += (Long) a.get("size");
            assets.add(a.get("name") + " (" + size((Long) a.get("size")) + ") " + a.get("url"));
        }
        add(Texts.get(R.string.ext_assets, size(total)), assets, false);
        if (Boolean.TRUE.equals(p.get("network"))) uses.add(Texts.get(R.string.ext_network));
        if (Boolean.TRUE.equals(p.get("camera"))) uses.add(Texts.get(R.string.ext_camera));
        if (Boolean.TRUE.equals(p.get("microphone"))) uses.add(Texts.get(R.string.ext_microphone));
        if (Boolean.TRUE.equals(p.get("adb"))) uses.add(Texts.get(R.string.ext_adb));
        add(R.string.ext_uses, uses, false);
    }

    /** 사람이 받을 크기: 1 MB 아래는 KB 로 올림 */
    private static String size(long bytes) {
        return bytes < 1_000_000 ? (bytes + 999) / 1000 + " KB" : String.format(java.util.Locale.ROOT, "%.1f MB", bytes / 1e6);
    }

    private static boolean touches(List<String> spots, String path) {
        return spots.stream().anyMatch(s -> ManifestRules.covers(s, path) || ManifestRules.covers(path, s));
    }

    private void files() {
        List<String> home = new ArrayList<>(), system = new ArrayList<>(), login = new ArrayList<>(), sources = new ArrayList<>();
        for (Map<String, Object> f : maps(m.permissions(), "files")) {
            String path = (String) f.get("path");
            int mode = "block".equals(f.get("mode")) ? R.string.ext_mode_block : "restore".equals(f.get("mode")) ? R.string.ext_mode_restore : R.string.ext_mode_own;
            (path.startsWith("~/") ? home : system).add(word(path) + " — " + Texts.get(mode));
            spots(path, login, sources);
        }
        for (Map<String, Object> t : m.items("themes")) for (String path : strings(map(t.get("desktop")), "files")) spots(path, login, sources);
        add(R.string.ext_home_files, home, false);
        add(R.string.ext_system_files, system, false);
        add(R.string.ext_login, login, true);
        add(R.string.ext_apt_sources, sources, true);
    }

    private static void spots(String path, List<String> login, List<String> sources) {
        if (touches(LOGIN, path)) login.add(word(path));
        if (touches(APT_SOURCES, path)) sources.add(word(path));
    }

    // ================= 스크립트 =================
    private void scripts() {
        List<String> out = new ArrayList<>();
        script(out, m.json(), "install", R.string.ext_when_install);
        script(out, m.json(), "uninstall", R.string.ext_when_uninstall);
        script(out, m.json(), "reload", R.string.ext_when_reload);
        add(R.string.ext_scripts, out, false);
    }

    private static void script(List<String> out, Map<String, Object> from, String key, @StringRes int when) {
        if (from.containsKey(key)) out.add(Texts.get(when, word((String) from.get(key))));
    }

    private void themes() {
        for (Map<String, Object> t : m.items("themes")) {
            String name = UntrustedText.name(Manifest.localized(t.get("name"), Texts.locale().getLanguage()), (String) t.get("id"));
            Map<String, Object> desktop = map(t.get("desktop"));
            List<String> files = new ArrayList<>(), scripts = new ArrayList<>();
            for (String path : strings(desktop, "files"))
                files.add(Texts.get(path.startsWith("~/") ? R.string.ext_theme_home : R.string.ext_theme_system, word(path)));
            script(scripts, desktop, "apply", R.string.ext_when_apply);
            script(scripts, desktop, "revert", R.string.ext_when_revert);
            add(Texts.get(R.string.ext_theme_files, name), files, false);
            add(Texts.get(R.string.ext_theme_scripts, name), scripts, false);
        }
    }

    // ================= 명령 =================
    private void commands() {
        List<String> auto = new ArrayList<>(), tap = new ArrayList<>(), builtin = new ArrayList<>();
        for (Map<String, Object> s : m.items("services"))
            auto.add(Texts.get(s.get("when").equals("desktop") ? R.string.ext_service_desktop : R.string.ext_service_base, argv(strings(s, "cmd"))));
        for (Map<String, Object> s : m.items("startup"))
            auto.add(Texts.get(s.get("when").equals("desktop") ? R.string.ext_startup_desktop : R.string.ext_startup_base, argv(strings(s, "cmd"))));
        for (Map<String, Object> t : m.items("tiles")) action(Texts.get(R.string.ext_tile, t.get("id")), map(t.get("action")), tap, builtin);
        for (Map<String, Object> w : m.items("widgets")) {
            Map<String, Object> source = map(w.get("source"));
            if (source.containsKey("cmd")) auto.add(Texts.get(R.string.ext_widget_every, w.get("id"), w.getOrDefault("every", 30L), argv(strings(source, "cmd"))));
            if (w.containsKey("tap")) action(Texts.get(R.string.ext_widget, w.get("id")), map(w.get("tap")), tap, builtin);
        }
        for (Map<String, Object> s : m.items("settings")) {
            if (s.containsKey("apply")) tap.add(Texts.get(R.string.ext_setting_apply, s.get("id"), argv(strings(s, "apply"))));
            if (s.containsKey("run")) tap.add(Texts.get(R.string.ext_setting_run, s.get("id"), argv(strings(s, "run"))));
            builtin(s, builtin);
        }
        add(R.string.ext_auto, auto, true);
        add(R.string.ext_on_tap, tap, false);
        add(R.string.ext_builtin, builtin, false);
        add(R.string.ext_commands, strings(m.json(), "commands"), false);
    }

    private static void action(String who, Map<String, Object> action, List<String> tap, List<String> builtin) {
        for (String kind : List.of("guest", "terminal"))
            if (action.containsKey(kind)) tap.add(Texts.get(R.string.ext_tap, who, argv(strings(action, kind))));
        Map<String, Object> monitor = map(action.get("monitor"));
        if (monitor.containsKey("cmd")) tap.add(Texts.get(R.string.ext_tap, who, argv(strings(monitor, "cmd"))));
        if (monitor.containsKey("desktop")) tap.add(Texts.get(R.string.ext_tap_desktop, who, argv(strings(monitor, "desktop"))));
        builtin(action, builtin);
    }

    private static void builtin(Map<String, Object> from, List<String> out) {
        String name = (String) from.get("builtin");
        if (name != null && !out.contains(name)) out.add(name);
    }
}
