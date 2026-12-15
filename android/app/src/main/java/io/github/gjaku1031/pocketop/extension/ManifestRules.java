package io.github.gjaku1031.pocketop.extension;

import static io.github.gjaku1031.pocketop.extension.Manifest.map;
import static io.github.gjaku1031.pocketop.extension.Manifest.maps;
import static io.github.gjaku1031.pocketop.extension.Manifest.strings;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 스키마가 못 잡는 규칙 (규격 9장): 이름과 경로가 겹침, 우분투 없이 깔리는 확장의 제한, 설정 기본값, 배치가 가리키는 위젯.
 * 검사 도구(tools/ci/ext-manifest-check.py)의 cross() 와 규칙 이름까지 같은 답을 낸다. 한쪽을 고치면 다른 쪽과 invalid.json 을 같이 고친다.
 */
@NotShown("틀린 곳: 로그와 만든 확장을 고치는 Claude 가 읽는다 (ADR-0064)")
final class ManifestRules {
    /** 엔진과 앱의 자리, 게스트에 없는 것처럼 다뤄야 하는 자리. 홈은 '~' 로만 쓴다 */
    @android.annotation.SuppressLint("SdCardPath")   // 게스트 안의 이름이다
    private static final List<String> RESERVED = List.of("/opt/pocketop", "~/.config/pocketop", "~/.local/state/pocketop",
            "/proc", "/sys", "/dev", "/run", "/tmp", "/sdcard", "/storage", "/data", "/mnt", "/home", "/root");
    static final String ASSETS = "assets";
    /** KDE 가 막대 배치와 배경화면을 함께 두는 파일. 테마가 사본으로 되돌리면 입힌 뒤에 사람이 고친 막대까지 사라진다 (ADR-0051) */
    private static final String LAYOUT = "~/.config/plasma-org.kde.plasma.desktop-appletsrc";

    /** 파일 방식 keep 을 아는 첫 앱. 그 앞의 앱이 "업데이트해야 해요" 로 답하려면 확장이 이 판을 적어야 한다 (규격 7장) */
    private static final String KEEP_SINCE = "0.4.0";
    /** 설정 항목의 {@code desktop} 을 아는 첫 앱 */
    private static final String DESKTOP_SINCE = "0.5.0";
    /** 데스크탑 바탕의 위젯을 그리고 {@code widgetLayout} 을 아는 첫 앱 */
    private static final String WIDGETS_SINCE = "0.5.0";
    /** 설정 종류 keys 를 아는 첫 앱 */
    private static final String KEYS_SINCE = "0.5.0";
    /** {@code permissions.mcp} 의 {@code servers} 를 아는 첫 앱 (#210). 검사 도구의 mcp-servers-app-version 과 같다 */
    private static final String SERVERS_SINCE = "0.5.4";

    /**
     * 확장을 지운 뒤에도 남으면 위험한 자리. 저절로 도는 자리({@link Consent#selfStarting})에 더해 본다: 누가 들어올 수 있는지(ssh, gpg), 다른 프로그램이 뜰 때
     * 명령을 읽는 곳(git, Claude Code, tmux, 파이썬), 데스크탑이 불러오는 코드(KWin, Plasma). 검사 도구의 KEEP_NEVER 와 같다: 두 시험이 keep-never.json 을 읽는다
     */
    private static final List<String> KEEP_NEVER = List.of("~/.ssh", "~/.gnupg", "~/.gitconfig", "~/.config/git", "~/.claude", "~/.claude.json", "~/.tmux.conf", "~/.config/tmux",
            "~/.config/systemd", "~/.local/share/dbus-1", "~/.local/share/kwin", "~/.local/share/plasma", "~/.local/lib");

    /** 선언한 경로 하나. theme 은 테마의 것일 때 그 차례, 아니면 -1 */
    private record Declared(String at, String path, int theme) { }

    private final Manifest m;
    private final List<Problem> out = new ArrayList<>();

    private ManifestRules(Manifest m) { this.m = m; }

    /** 스키마를 통과한 manifest 에만 부른다. 비어 있으면 맞다 */
    static List<Problem> check(Manifest m) {
        ManifestRules r = new ManifestRules(m);
        r.names();
        r.others();
        r.ubuntu();
        r.paths();
        r.keeps();
        r.mcp();
        r.settings();
        r.widgets();
        r.scripts();
        return r.out;
    }

    private void add(String at, String rule, String text) { out.add(new Problem(at, rule, text)); }

    private void names() {
        for (String field : List.of("tiles", "widgets", "themes", "settings", "services", "startup", "assets")) {
            String key = field.equals("assets") ? "name" : "id";
            Set<Object> seen = new HashSet<>();
            List<Map<String, Object>> items = m.items(field);
            for (int i = 0; i < items.size(); i++)
                if (!seen.add(items.get(i).get(key))) add("/" + field + "/" + i + "/" + key, "unique-id", items.get(i).get(key) + " 이(가) 두 번");
        }
        if (m.id().equals("pocketop") || m.id().startsWith("pocketop.")) add("/id", "reserved-id", "앱의 이름");
        for (Map.Entry<String, Object> e : map(m.json().get("name")).entrySet())
            if (UntrustedText.startsWithAppName((String) e.getValue())) add("/name/" + e.getKey(), "reserved-name", "앱의 이름으로 시작함");
    }

    private void others() {
        List<String> conflicts = strings(m.json(), "conflicts");
        Set<String> seen = new HashSet<>();
        List<Map<String, Object>> depends = m.items("depends");
        for (int i = 0; i < depends.size(); i++) {
            String id = (String) depends.get(i).get("id"), at = "/depends/" + i + "/id";
            if (id.equals(m.id())) add(at, "self-reference", "자기 자신에 의존");
            if (!seen.add(id)) add(at, "unique-id", id + " 이(가) 두 번");
            if (conflicts.contains(id)) add(at, "self-reference", id + " 에 의존하면서 충돌한다고 적음");
        }
        for (int i = 0; i < conflicts.size(); i++)
            if (conflicts.get(i).equals(m.id())) add("/conflicts/" + i, "self-reference", "자기 자신과 충돌");
    }

    private void ubuntu() {
        Map<String, Object> perms = m.permissions();
        List<String> apt = strings(perms, "apt"), scripted = strings(perms, "scriptPackages");
        if (m.ubuntu().equals("none")) {
            for (String k : List.of("install", "uninstall", "reload")) if (m.json().containsKey(k)) add("/" + k, "no-ubuntu", "우분투 없이 깔리는 확장");
            for (String k : List.of("apt", "scriptPackages", "files"))
                if (perms.get(k) instanceof List<?> l && !l.isEmpty()) add("/permissions/" + k, "no-ubuntu", "우분투 없이 깔리는 확장");
        } else if (!scripted.isEmpty() && !m.json().containsKey("install")) {
            add("/permissions/scriptPackages", "script-packages", "install 스크립트가 없음");
        }
        for (int i = 0; i < scripted.size(); i++)
            if (apt.contains(scripted.get(i))) add("/permissions/scriptPackages/" + i, "script-packages", scripted.get(i) + " 이(가) apt 에도 있음");
    }

    // ================= 경로 =================
    private void paths() {
        List<Declared> all = new ArrayList<>();
        List<Map<String, Object>> files = maps(m.permissions(), "files"), themes = m.items("themes");
        for (int i = 0; i < files.size(); i++) all.add(new Declared("/permissions/files/" + i + "/path", (String) files.get(i).get("path"), -1));
        List<String> data = strings(m.json(), "data");
        for (int i = 0; i < data.size(); i++) all.add(new Declared("/data/" + i, data.get(i), -1));
        for (int t = 0; t < themes.size(); t++) {
            List<String> own = strings(map(themes.get(t).get("desktop")), "files");
            for (int i = 0; i < own.size(); i++) all.add(new Declared("/themes/" + t + "/desktop/files/" + i, own.get(i), t));
        }
        for (int i = 0; i < all.size(); i++) {
            Declared d = all.get(i);
            String why = reserved(d.path);
            if (why != null) add(d.at, "reserved-path", why);
            if (d.theme >= 0 && d.path.equals(LAYOUT)) add(d.at, "theme-layout", "막대 배치가 든 파일. 배경화면은 desktop.wallpaper 로");
            for (Declared o : all.subList(0, i)) {
                // 두 테마가 같은 파일을 적는 것은 된다: 한 번에 한 테마만 입는다
                if (d.theme >= 0 && o.theme >= 0 && d.theme != o.theme) continue;
                if (covers(d.path, o.path) || covers(o.path, d.path)) add(d.at, "path-overlap", o.at + " 의 " + o.path + " 와(과) 겹침");
            }
        }
    }

    /** 지워도 남는 파일 (ADR-0057): 홈에만, 이 방식을 아는 앱에만 */
    private void mcp() {
        if (Manifest.SERVERS.equals(m.mcp()) && Versions.compare((String) m.json().get("minAppVersion"), SERVERS_SINCE) < 0)
            add("/minAppVersion", "mcp-servers-app-version", "permissions.mcp 의 servers 는 " + SERVERS_SINCE + " 부터");
    }

    private void keeps() {
        List<Map<String, Object>> files = maps(m.permissions(), "files");
        for (int i = 0; i < files.size(); i++) {
            if (!"keep".equals(files.get(i).get("mode"))) continue;
            if (!((String) files.get(i).get("path")).startsWith("~/")) add("/permissions/files/" + i + "/path", "keep-in-home", "지워도 남는 파일은 홈(~/) 아래에만");
            else if (neverKeeps((String) files.get(i).get("path"))) add("/permissions/files/" + i + "/path", "keep-place", "지운 뒤에도 남으면 저절로 돌거나 길을 열어 두는 자리");
            if (Versions.compare((String) m.json().get("minAppVersion"), KEEP_SINCE) < 0) add("/minAppVersion", "keep-app-version", "keep 은 " + KEEP_SINCE + " 부터");
        }
    }

    static boolean neverKeeps(String path) {
        return keepNever().stream().anyMatch(p -> covers(p, path) || covers(path, p));
    }

    /** keep 으로 둘 수 없는 홈 안의 자리 모두 */
    static List<String> keepNever() {
        List<String> out = new ArrayList<>(KEEP_NEVER);
        for (String p : Consent.selfStarting()) if (p.startsWith("~/")) out.add(p);
        return out;
    }

    private static String bare(String path) { return path.endsWith("/") ? path.substring(0, path.length() - 1) : path; }

    /** 경로 a 가 b 와 같거나 b 를 품는가 (끝의 '/' 는 폴더 표시일 뿐) */
    static boolean covers(String a, String b) { return bare(a).equals(bare(b)) || bare(b).startsWith(bare(a) + "/"); }

    /** 선언할 수 없는 까닭, 없으면 null */
    private static String reserved(String path) {
        boolean folder = path.endsWith("/");
        for (String r : RESERVED) {
            if (covers(r, path)) return r + " 아래는 선언할 수 없음";
            if (folder && covers(path, r)) return r + " 을(를) 품는 폴더는 통째로 선언할 수 없음";
        }
        return folder && !path.startsWith("~/") && bare(path).lastIndexOf('/') == 0 ? "맨 위 폴더는 통째로 선언할 수 없음" : null;
    }

    // ================= 설정·위젯·스크립트 =================
    private void settings() {
        List<Map<String, Object>> settings = m.items("settings");
        boolean wallpaper = false;
        for (int i = 0; i < settings.size(); i++) {
            Map<String, Object> s = settings.get(i);
            String at = "/settings/" + i;
            switch ((String) s.get("type")) {
                case "choice": {
                    List<Object> values = column(s, "value");
                    if (new HashSet<>(values).size() != values.size()) add(at + "/choices", "setting-default", "같은 value 가 두 번");
                    if (!values.contains(s.get("default"))) add(at + "/default", "setting-default", "기본값이 choices 에 없음");
                    break;
                }
                case "number": {
                    // 스키마가 ±100만 안으로 묶은 정수라 long 이다
                    long min = (Long) s.get("min"), max = (Long) s.get("max"), def = (Long) s.get("default");
                    if (min >= max) add(at + "/max", "setting-default", "max 는 min 보다 커야 함");
                    else if (def < min || def > max) add(at + "/default", "setting-default", "기본값이 min·max 밖");
                    else if ((def - min) % (Long) s.getOrDefault("step", 1L) != 0) add(at + "/default", "setting-default", "기본값이 step 에 맞지 않음");
                    break;
                }
                case "keys":
                    if (KeyPairs.of((String) s.get("default")) == null) add(at + "/default", "setting-default", "같은 키가 두 번이거나 짝지을 수 없는 키");
                    if (Versions.compare((String) m.json().get("minAppVersion"), KEYS_SINCE) < 0) add("/minAppVersion", "keys-app-version", "설정 종류 keys 는 " + KEYS_SINCE + " 부터");
                    break;
                case "text": {
                    String def = (String) s.get("default");
                    if (def.codePointCount(0, def.length()) > (Long) s.getOrDefault("maxLength", 256L))
                        add(at + "/default", "setting-default", "기본값이 maxLength 보다 김");
                    break;
                }
                case "image": {
                    List<Object> images = column(s, "image");
                    if (new HashSet<>(images).size() != images.size()) add(at + "/choices", "setting-default", "같은 image 가 두 번");
                    if (s.containsKey("desktop") && Versions.compare((String) m.json().get("minAppVersion"), DESKTOP_SINCE) < 0)
                        add("/minAppVersion", "desktop-app-version", "설정 항목의 desktop 은 " + DESKTOP_SINCE + " 부터");
                    if (!s.containsKey("pocketop")) break;
                    if (wallpaper) add(at + "/pocketop", "single-wallpaper", "폰 화면 배경 항목이 둘");
                    wallpaper = true;
                    break;
                }
                default: break;
            }
        }
    }

    private static List<Object> column(Map<String, Object> setting, String key) {
        List<Object> out = new ArrayList<>();
        for (Map<String, Object> c : maps(setting, "choices")) out.add(c.get(key));
        return out;
    }

    private void widgets() {
        Map<String, Object> slots = new HashMap<>();
        List<Map<String, Object>> widgets = m.items("widgets"), themes = m.items("themes");
        for (int i = 0; i < widgets.size(); i++) {
            Map<String, Object> w = widgets.get(i);
            slots.put((String) w.get("id"), w.get("slot"));
            if (map(w.get("source")).containsKey("builtin") && w.containsKey("every")) add("/widgets/" + i + "/every", "widget-every", "앱에 든 원천에는 쓸 수 없음");
        }
        List<Object> depends = new ArrayList<>();
        for (Map<String, Object> d : m.items("depends")) depends.add(d.get("id"));
        for (int t = 0; t < themes.size(); t++) layout("/themes/" + t + "/pocketop/widgets/", map(map(themes.get(t).get("pocketop")).get("widgets")), slots, depends);
        layout("/widgetLayout/", map(m.json().get("widgetLayout")), slots, depends);
        if ((m.json().containsKey("widgetLayout") || slots.containsValue("desktop")) && Versions.compare((String) m.json().get("minAppVersion"), WIDGETS_SINCE) < 0)
            add("/minAppVersion", "widgets-app-version", "바탕의 위젯과 widgetLayout 은 " + WIDGETS_SINCE + " 부터");
    }

    /** 자리마다 적은 위젯이 이 확장의 그 자리의 것이거나, 앱이나 의존하는 확장의 것인지 */
    private void layout(String where, Map<String, Object> layout, Map<String, Object> slots, List<Object> depends) {
        for (String slot : layout.keySet()) {
            List<String> order = strings(layout, slot);
            for (int i = 0; i < order.size(); i++) {
                String at = where + slot + "/" + i;
                String owner = order.get(i).substring(0, order.get(i).indexOf('/')), name = order.get(i).substring(owner.length() + 1);
                if (owner.equals(m.id())) {
                    if (!slots.containsKey(name)) add(at, "layout-reference", "위젯 " + name + " 이(가) 없음");
                    else if (!slot.equals(slots.get(name))) add(at, "layout-reference", "위젯 " + name + " 의 자리는 " + slots.get(name));
                } else if (!owner.equals("pocketop") && !depends.contains(owner)) {
                    add(at, "layout-reference", owner + " 에 의존하지 않음");
                }
            }
        }
    }

    private void scripts() {
        for (String k : List.of("install", "uninstall", "reload", "icon")) inBundle("/" + k, m.json().get(k));
        List<Map<String, Object>> tiles = m.items("tiles"), themes = m.items("themes");
        for (int i = 0; i < tiles.size(); i++) inBundle("/tiles/" + i + "/icon", tiles.get(i).get("icon"));
        for (int t = 0; t < themes.size(); t++)
            for (String k : List.of("apply", "revert")) inBundle("/themes/" + t + "/desktop/" + k, map(themes.get(t).get("desktop")).get(k));
    }

    private void inBundle(String at, Object path) {
        if (path != null && isAsset((String) path)) add(at, "script-in-bundle", "받은 자산이 아니라 묶음 안의 파일이어야 함");
    }

    /** 묶음 경로가 받은 자산을 가리키는가 */
    static boolean isAsset(String path) { return path.equals(ASSETS) || path.startsWith(ASSETS + "/"); }
}
