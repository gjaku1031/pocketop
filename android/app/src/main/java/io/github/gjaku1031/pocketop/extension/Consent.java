package io.github.gjaku1031.pocketop.extension;

import static io.github.gjaku1031.pocketop.extension.Manifest.map;
import static io.github.gjaku1031.pocketop.extension.Manifest.maps;
import static io.github.gjaku1031.pocketop.extension.Manifest.strings;
import static io.github.gjaku1031.pocketop.extension.UntrustedText.argv;
import static io.github.gjaku1031.pocketop.extension.UntrustedText.word;

import androidx.annotation.StringRes;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.notice.PocketopRequest;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 설치 확인창의 글 (규격 3.3 의 표, 결정 18·33·68). manifest 에 적힌 권한과 명령을 빠짐없이 늘어놓는다.
 * 문구는 모두 앱의 것이다: 제작자가 쓴 설명은 넣지 않고, 테마의 이름만 따옴표 안에 보인다. 경로와 명령은 {@link UntrustedText} 를 거친다.
 * 업데이트가 다시 물어야 하는지({@link #grown})도 이 줄들로 정한다: 보인 적 없는 것이 생기면 다시 묻는다.
 * 안드로이드 화면을 쓰지 않는다 (단위 시험).
 */
final class Consent {
    /**
     * 확인창 하나에 보일 확장 하나.
     *
     * @param before 깔려 있는 판. 새로 깔면 null
     * @param debug  debug 종류의 앱이다 ({@link AppFeatures#opens})
     */
    record Item(Manifest manifest, Origin from, String before, boolean debug) {
        /** 고장난 확장의 같은 판을 다시 깐다 (규격 5.5) */
        private boolean again() { return manifest.version().equals(before); }
        private String name() { return Consent.name(manifest); }
        private String about() {
            return before == null || again() ? Texts.get(R.string.ext_install_body, manifest.id(), manifest.version()) : Texts.get(R.string.ext_update_body, manifest.id(), before, manifest.version());
        }
        /** 확인 안 된 확장의 경고. 공식이면 null */
        private String warning() {
            return switch (from.kind()) {
                case OFFICIAL -> null;
                case FILE -> Texts.get(R.string.ext_unchecked_file);
                case MADE -> Texts.get(R.string.ext_unchecked_made);
                case REPOSITORY -> Texts.get(R.string.ext_unchecked, word(from.repository().owner));
            };
        }
    }

    /**
     * 파일 하나를 두는 것만으로 명령이 저절로 돌거나 우분투의 믿는 것이 바뀌는 자리. 닿으면 파일 목록과 따로 빨갛게 보인다.
     *
     * @param title 확인창의 제목
     */
    private record Spot(@StringRes int title, List<String> paths) {
        boolean touched(String path) { return paths.stream().anyMatch(s -> ManifestRules.covers(s, path) || ManifestRules.covers(path, s)); }
    }

    /** 셸·로그인·데스크탑·터미널이 뜰 때 저절로 읽거나 돌리는 자리 */
    private static final Spot LOGIN = new Spot(R.string.ext_login, List.of("~/.bashrc", "~/.bash_aliases", "~/.bash_profile", "~/.bash_login", "~/.bash_logout", "~/.profile",
            "~/.zshrc", "~/.zshenv", "~/.zprofile", "~/.zlogin", "~/.config/fish", "~/.xprofile", "~/.xsessionrc", "~/.xinitrc", "~/.pam_environment",
            "~/.config/autostart", "~/.config/autostart-scripts", "~/.config/environment.d", "~/.config/plasma-workspace/env", "~/.config/plasma-workspace/shutdown",
            "~/.config/ghostty/config", "~/.config/ghostty/config.ghostty",
            "/etc/profile", "/etc/profile.d", "/etc/bash.bashrc", "/etc/environment", "/etc/environment.d", "/etc/zsh", "/etc/fish",
            "/etc/xdg/autostart", "/etc/xdg/plasma-workspace", "/etc/X11/Xsession.d", "/etc/ld.so.preload"));
    /** 저절로 읽히거나 도는 자리 */
    static List<String> selfStarting() { return LOGIN.paths; }

    /** 때가 되면 도는 명령을 두는 자리 */
    private static final Spot CRON = new Spot(R.string.ext_cron, List.of("/etc/crontab", "/etc/anacrontab", "/etc/cron.d", "/etc/cron.hourly",
            "/etc/cron.daily", "/etc/cron.weekly", "/etc/cron.monthly", "/var/spool/cron"));
    /** apt 가 무엇을 믿고 어디서 받을지 */
    private static final Spot APT_SOURCES = new Spot(R.string.ext_apt_sources, List.of("/etc/apt/sources.list", "/etc/apt/sources.list.d",
            "/etc/apt/trusted.gpg", "/etc/apt/trusted.gpg.d", "/etc/apt/keyrings", "/usr/share/keyrings"));
    /** apt 를 쓸 때마다 돌 명령(DPkg::Pre-Invoke 등)과 서명을 볼지까지 정하는 자리 */
    private static final Spot APT_CONF = new Spot(R.string.ext_apt_conf, List.of("/etc/apt/apt.conf", "/etc/apt/apt.conf.d"));
    private static final Spot SUDO = new Spot(R.string.ext_sudo, List.of("/etc/sudoers", "/etc/sudoers.d"));
    /** 확인창에 보이는 차례 */
    private static final List<Spot> SPOTS = List.of(LOGIN, CRON, APT_SOURCES, APT_CONF, SUDO);

    private final Manifest m;
    private final boolean official, search, filed;
    private final List<PocketopRequest.Group> groups = new ArrayList<>();
    /** groups 가운데 줄끼리 견주어 "늘었다" 를 아는 것. 파일은 경로와 방식으로 따로 견주고, 받을 파일은 권한이 아니다 (규격 3.3) */
    private final List<PocketopRequest.Group> compared = new ArrayList<>();

    private Consent(Manifest m, boolean official, boolean search, boolean filed) { this.m = m; this.official = official; this.search = search; this.filed = filed; }

    /** 사람이 고른 확장의 이름 (화면에 보일 글) */
    static String name(Manifest m) { return UntrustedText.name(Manifest.localized(m.json().get("name"), Texts.locale().getLanguage()), m.id()); }

    /**
     * 폰 모달에 띄울 요청.
     *
     * @param root 사람이 고른 확장
     * @param with 함께 깔거나 올릴 것. 있으면 확장마다 머리 묶음을 하나 두어 어느 줄이 누구 것인지 가른다
     * @param open 사람이 연 프로그램이 닫힐 확장의 이름
     * @param agent 사람이 화면에서 고른 것이 아니라 Claude 가 청했다
     */
    static PocketopRequest request(Item root, List<Item> with, List<String> open, boolean agent) { return request(root, with, open, agent, List.of()); }

    /** @param adopted 이 확장이 이어받아 지울 깔린 확장의 이름 (#216). 설정과 파일을 넘겨받으므로 따로 묻지 않고 여기 보인다 */
    static PocketopRequest request(Item root, List<Item> with, List<String> open, boolean agent, List<String> adopted) {
        List<PocketopRequest.Group> groups = new ArrayList<>(groups(root));
        if (!adopted.isEmpty()) groups.add(0, new PocketopRequest.Group(Texts.get(R.string.ext_adopt_title), List.copyOf(adopted), false));
        if (!with.isEmpty()) {
            groups.add(0, head(root));
            for (Item i : with) {
                groups.add(head(i));
                groups.addAll(groups(i));
            }
        }
        String about = about(root.about(), open, agent), warning = root.warning();
        return PocketopRequest.approve(title(root), warning == null ? about : about + "\n" + warning, new PocketopRequest.Checklist(about, warning, Texts.get(R.string.ext_full_access), groups));
    }

    private static String title(Item i) { return Texts.get(i.before == null ? R.string.ext_install_title : i.again() ? R.string.ext_again_title : R.string.ext_update_title, i.name()); }

    /** 새로 허용받을 것은 없지만 열어 둔 프로그램이 닫히는 업데이트 (결정 71) */
    static PocketopRequest closing(Item root, List<String> open, boolean agent) {
        return PocketopRequest.act("ext-closing", title(root), about(root.about(), open, agent), Texts.get(root.again() ? R.string.market_again : R.string.market_update));
    }

    /** {@link #changed} 에 이름을 보일 파일의 수 */
    private static final int MAX_CHANGED = 12;

    /**
     * Claude 가 고쳐 올린, 새로 요구하는 권한이 없는 판 (ADR-0064): 본인 확인 없이 폰의 허용만 받는다.
     * 권한이 그대로여도 스크립트의 내용은 달라질 수 있어 바뀌는 파일의 이름을 보인다
     *
     * @param was 깔 때 폰에 남긴 앞의 묶음
     */
    static PocketopRequest changed(Item root, Bundle was, Bundle now, List<String> open) throws IOException {
        Map<String, String> before = was.contents(), after = now.contents();
        List<String> files = new ArrayList<>();
        after.forEach((path, content) -> {
            if (!before.containsKey(path)) files.add(Texts.get(R.string.ext_made_file_new, path));
            else if (!before.get(path).equals(content)) files.add(path);
        });
        for (String path : before.keySet()) if (!after.containsKey(path)) files.add(Texts.get(R.string.ext_made_file_gone, path));
        List<String> lines = files.size() <= MAX_CHANGED ? files : new ArrayList<>(files.subList(0, MAX_CHANGED));
        if (files.size() > MAX_CHANGED) lines.add(Texts.get(R.string.ext_made_more, files.size() - MAX_CHANGED));
        String about = about(root.about(), open, true);
        return PocketopRequest.allow(title(root), about + "\n" + root.warning(), new PocketopRequest.Checklist(about, root.warning(), Texts.get(R.string.ext_made_same),
                List.of(new PocketopRequest.Group(Texts.get(R.string.ext_made_changed), lines, false))));
    }

    /**
     * 우분투가 바뀐 뒤 깔려 있던 것을 다시 깔지 한 번에 묻는다 (규격 5.4). 하나씩 깔 때와 같이 권한과 명령을 모두 보인다.
     *
     * @param left 목록에서 내려가 빠진 것마다 한 줄
     */
    static PocketopRequest again(List<Item> all, List<String> left) {
        List<PocketopRequest.Group> groups = new ArrayList<>();
        for (Item i : all) {
            groups.add(head(i));
            groups.addAll(groups(i));
        }
        String about = String.join("\n", Stream.concat(Stream.of(Texts.get(R.string.ext_back_body)), left.stream()).collect(Collectors.toList())), warning = all.stream().map(Item::warning).filter(java.util.Objects::nonNull).findFirst().orElse(null);
        return PocketopRequest.approve(Texts.get(R.string.ext_back_title, all.size()), warning == null ? about : about + "\n" + warning,
                new PocketopRequest.Checklist(about, warning, Texts.get(R.string.ext_full_access), groups));
    }

    /** 제목 아래의 줄. 사람이 시키지 않은 확인창이 뜬 까닭과, 닫힐 프로그램이 있는 것을 알게 한다 */
    private static String about(String what, List<String> open, boolean agent) {
        if (agent) what += "\n" + Texts.get(R.string.ext_by_agent);
        return open.isEmpty() ? what : what + "\n" + Texts.get(R.string.ext_closes, String.join(", ", open));
    }

    /**
     * Claude 가 청한 제거의 요청 (규격 5.3 의 1). 바뀐 파일을 어떻게 할지는 여기서 사람이 고른다 ({@link PocketopRequest#option})
     *
     * @param version 깔린 판
     * @param purge   설정과 데이터도 지운다
     */
    static PocketopRequest removal(Extensions.Removal r, String name, String version, boolean purge) {
        List<PocketopRequest.Group> groups = new ArrayList<>();
        group(groups, R.string.ext_removal_dependents, r.dependents(), true);
        group(groups, R.string.ext_removal_orphans, r.orphans(), false);
        group(groups, purge ? R.string.ext_removal_data : R.string.ext_removal_data_kept, r.data(), purge);
        group(groups, R.string.ext_removal_changed, r.changed(), true);
        // 묶음이 없으면 폰 모달이 "제작자가 밝힌 권한이 없어요" 를 보인다: 무엇을 지우는지는 늘 한 줄 있다
        groups.add(0, new PocketopRequest.Group(Texts.get(R.string.ext_removal_this), List.of(r.id() + " " + version), false));
        String about = about(Texts.get(R.string.ext_install_body, r.id(), version), r.open().stream().map(o -> o.equals(r.id()) ? name : word(o)).collect(Collectors.toList()), true);
        return PocketopRequest.approve(Texts.get(R.string.ext_removal_title, name), about, new PocketopRequest.Checklist(about, purge ? Texts.get(R.string.ext_removal_purge) : null,
                Texts.get(R.string.ext_removal_always), groups), r.changed().isEmpty() ? null : Texts.get(R.string.ext_removal_keep));
    }

    private static void group(List<PocketopRequest.Group> to, @StringRes int title, List<String> names, boolean loud) {
        if (!names.isEmpty()) to.add(new PocketopRequest.Group(Texts.get(title), names.stream().map(UntrustedText::word).collect(Collectors.toList()), loud));
    }

    private static PocketopRequest.Group head(Item i) {
        return new PocketopRequest.Group(i.name(), i.warning() == null ? List.of(i.about()) : List.of(i.about(), i.warning()), i.warning() != null);
    }

    /** 권한이 늘었다 (규격 3.3): 새 판의 확인창에 옛 판에 없던 줄이 생겼다. 줄어든 것은 아니다. 명령은 한 글자만 달라도 늘어난 것이다 */
    static boolean grown(Manifest before, Manifest now) {
        Map<String, Set<String>> seen = new HashMap<>();
        for (PocketopRequest.Group g : of(before, true, true, false).compared) seen.computeIfAbsent(g.title(), t -> new HashSet<>()).addAll(g.lines());
        for (PocketopRequest.Group g : of(now, true, true, false).compared) if (!seen.getOrDefault(g.title(), Set.of()).containsAll(g.lines())) return true;
        List<Map<String, Object>> old = maps(before.permissions(), "files");
        return maps(now.permissions(), "files").stream().anyMatch(f -> old.stream().noneMatch(o -> holds(o, f)));
    }

    /** 옛 선언 o 를 허용했으면 새 선언 f 도 허용한 것인가: 같은 경로에 같은 방식, 또는 통째로 선언한 폴더의 안 */
    private static boolean holds(Map<String, Object> o, Map<String, Object> f) {
        String was = (String) o.get("path"), path = (String) f.get("path");
        return o.getOrDefault("mode", "own").equals(f.getOrDefault("mode", "own")) && (was.equals(path) || was.endsWith("/") && ManifestRules.covers(was, path));
    }

    /**
     * 확인창의 줄들, 규격의 표 차례. 빈 묶음은 없다
     *
     * @param official 공식 목록의 것이다. 아니면 적어 두어도 얻지 못하는 권한이 있다 ({@link Extensions#mayUseMcp})
     * @param search   적어 둔 검색창이 켜진다 ({@link AppFeatures#opens})
     */
    static List<PocketopRequest.Group> groups(Manifest m, boolean official, boolean search) { return groups(m, official, search, false); }

    /** @param filed 개발자 옵션에서 파일로 깐 것이다: MCP 는 개발자 옵션이 켜져 있는 동안 쓴다 ({@link Extensions#mayUseMcp}, #216) */
    static List<PocketopRequest.Group> groups(Manifest m, boolean official, boolean search, boolean filed) { return of(m, official, search, filed).groups; }
    private static List<PocketopRequest.Group> groups(Item i) { return groups(i.manifest, i.from.kind() == Origin.Kind.OFFICIAL, AppFeatures.opens(i.from.text(), i.debug), i.from.kind() == Origin.Kind.FILE); }

    private static Consent of(Manifest m, boolean official, boolean search, boolean filed) {
        Consent c = new Consent(m, official, search, filed);
        c.packages();
        c.files();
        c.scripts();
        c.themes();
        c.commands();
        return c;
    }

    private void show(String title, List<String> lines, boolean loud) { if (!lines.isEmpty()) groups.add(new PocketopRequest.Group(title, List.copyOf(lines), loud)); }
    private void show(@StringRes int title, List<String> lines, boolean loud) { show(Texts.get(title), lines, loud); }
    private void add(String title, List<String> lines, boolean loud) {
        show(title, lines, loud);
        compared.add(new PocketopRequest.Group(title, List.copyOf(lines), loud));
    }
    private void add(@StringRes int title, List<String> lines, boolean loud) { add(Texts.get(title), lines, loud); }

    /** 확인창의 MCP 줄: 어디서 띄운 것이 쓰는지, 공식도 파일에서 깐 것도 아니면 얻지 못한다는 것 */
    @StringRes private static int mcpLine(String mcp, boolean official, boolean filed) {
        if (Manifest.SERVERS.equals(mcp)) return official || filed ? R.string.ext_mcp_servers : R.string.ext_mcp_servers_official_only;
        return official ? R.string.ext_mcp_terminal : filed ? R.string.ext_mcp_terminal_file : R.string.ext_mcp_official_only;
    }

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
        show(Texts.get(R.string.ext_assets, size(total)), assets, false);
        if (Boolean.TRUE.equals(p.get("network"))) uses.add(Texts.get(R.string.ext_network));
        if (Boolean.TRUE.equals(p.get("camera"))) uses.add(Texts.get(R.string.ext_camera));
        if (Boolean.TRUE.equals(p.get("microphone"))) uses.add(Texts.get(R.string.ext_microphone));
        if (Boolean.TRUE.equals(p.get("adb"))) uses.add(Texts.get(R.string.ext_adb));
        add(R.string.ext_uses, uses, false);
        add(R.string.ext_mcp, m.mcp() == null ? List.of() : List.of(Texts.get(mcpLine(m.mcp(), official, filed))), official || filed);
        boolean asks = Fit.builtins(m).contains(AppFeatures.Feature.SEARCH_BOX.id);
        add(R.string.feature_search, !asks ? List.of() : List.of(Texts.get(search ? R.string.ext_search_opens : R.string.ext_search_official_only)), search);
    }

    /** 사람이 받을 크기: 1 MB 아래는 KB 로 올림 */
    private static String size(long bytes) {
        return bytes < 1_000_000 ? (bytes + 999) / 1000 + " KB" : String.format(java.util.Locale.ROOT, "%.1f MB", bytes / 1e6);
    }

    private void files() {
        List<String> home = new ArrayList<>(), system = new ArrayList<>(), paths = new ArrayList<>();
        for (Map<String, Object> f : maps(m.permissions(), "files")) {
            String path = (String) f.get("path");
            int mode = switch ((String) f.getOrDefault("mode", "own")) {
                case "block" -> R.string.ext_mode_block;
                case "restore" -> R.string.ext_mode_restore;
                case "keep" -> R.string.ext_mode_keep;
                default -> R.string.ext_mode_own;
            };
            (path.startsWith("~/") ? home : system).add(word(path) + " — " + Texts.get(mode));
            paths.add(path);
        }
        for (Map<String, Object> t : m.items("themes")) for (String path : strings(map(t.get("desktop")), "files")) paths.add(path);
        show(R.string.ext_home_files, home, false);
        show(R.string.ext_system_files, system, false);
        for (Spot s : SPOTS) show(s.title, paths.stream().filter(s::touched).map(UntrustedText::word).collect(Collectors.toList()), true);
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
