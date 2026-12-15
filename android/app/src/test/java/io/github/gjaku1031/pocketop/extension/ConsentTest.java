package io.github.gjaku1031.pocketop.extension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.notice.PocketopRequest;
import io.github.gjaku1031.pocketop.text.TestTexts;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/** 확인창은 manifest 에 적힌 권한과 명령을 빠짐없이 보인다 (규격 3.3) */
class ConsentTest {
    private static final Origin COMMUNITY = FakeExtensionPort.community("https://github.com/example/tiles");

    private static PocketopRequest request(Manifest m, Origin from) { return Consent.request(new Consent.Item(m, from, null, false), List.of(), List.of(), false); }

    private static Map<String, List<String>> lines(Map<String, Object> json) {
        Map<String, List<String>> out = new LinkedHashMap<>();
        for (PocketopRequest.Group g : Consent.groups(Examples.manifest(json), true, true)) assertNull(out.put(g.title(), g.lines()), "같은 제목이 둘: " + g.title());
        return out;
    }

    private static List<String> loud(Map<String, Object> json) {
        return Consent.groups(Examples.manifest(json), true, true).stream().filter(PocketopRequest.Group::loud).map(PocketopRequest.Group::title).toList();
    }

    @Test void 권한과_명령을_규격의_표_차례로_보인다() {
        Map<String, List<String>> want = new LinkedHashMap<>();
        want.put("apt 로 설치하는 패키지", List.of("openssh-client"));
        want.put("쓰는 것", List.of("네트워크"));
        want.put("홈 폴더의 파일", List.of("~/.ssh/config — 확장의 줄만 넣어요", "~/.bashrc — 확장의 줄만 넣어요"));
        want.put("로그인할 때 자동으로 실행", List.of("~/.bashrc"));
        want.put("자동으로 실행되는 명령", List.of("위젯 link, 보이는 동안 10초마다: pocketop-ssh status", "위젯 machine-load, 보이는 동안 30초마다: pocketop-ssh probe"));
        want.put("누르거나 설정을 바꾸면 실행되는 명령", List.of("타일 machines: pocketop-ssh machines", "위젯 link: pocketop-ssh machines",
                "위젯 machine-load: pocketop-ssh open-window", "설정 test 을(를) 누를 때: pocketop-ssh test-all"));
        want.put("터미널에 더하는 명령", List.of("pocketop-ssh"));
        Map<String, List<String>> got = lines(Examples.one("ssh"));
        assertEquals(want, got);
        assertEquals(List.copyOf(want.keySet()), List.copyOf(got.keySet()));
        assertEquals(List.of("로그인할 때 자동으로 실행", "자동으로 실행되는 명령"), loud(Examples.one("ssh")));
    }

    /** 폰에서 견줄 것: 예제 확장 hello 의 확인창은 이 줄들이다 (extensions/examples/hello) */
    @Test void 예제_확장_hello_의_확인창() throws Exception {
        Map<String, List<String>> want = new LinkedHashMap<>();
        want.put("apt 로 설치하는 패키지", List.of("figlet"));
        want.put("홈 폴더의 파일", List.of("~/.local/share/applications/hello-example.desktop — 새로 만들어요"));
        want.put("시스템 파일", List.of("/etc/profile.d/hello-example.sh — 새로 만들어요"));
        want.put("로그인할 때 자동으로 실행", List.of("/etc/profile.d/hello-example.sh"));
        want.put("스크립트 실행", List.of("설치할 때: install.sh"));
        want.put("자동으로 실행되는 명령", List.of("우분투가 켜질 때마다: hello-example started", "위젯 since, 보이는 동안 60초마다: hello-example since", "위젯 greeting, 보이는 동안 5초마다: hello-example greeting"));
        want.put("누르거나 설정을 바꾸면 실행되는 명령", List.of("타일 hello: hello-example show", "위젯 since: hello-example show"));
        want.put("터미널에 더하는 명령", List.of("hello-example"));
        assertEquals(want, lines(Manifest.map(StrictJson.parse(Files.readAllBytes(Path.of("../../extensions/examples/hello/extension.json"))))));
    }

    /** 사람이 그러자고 할 때 받아 두는 프로그램과 그 설정은 지워도 남는다고 보인다 (ADR-0057) */
    @Test void 지워도_남는_파일은_남는다고_보인다() {
        Map<String, Object> json = Examples.set(Examples.one("ssh"), "/permissions/files", Examples.array(Examples.object("path", "~/.ssh/config", "mode", "block"),
                Examples.object("path", "~/.config/example-tool/config.toml", "mode", "keep"), Examples.object("path", "~/.local/bin/example-tool", "mode", "keep"),
                Examples.object("path", "~/.claude/skills/example/")));
        assertEquals(List.of("~/.ssh/config — 확장의 줄만 넣어요",
                "~/.config/example-tool/config.toml — 만들거나 바꿀 수 있고, 확장을 지워도 남아요", "~/.local/bin/example-tool — 만들거나 바꿀 수 있고, 확장을 지워도 남아요",
                "~/.claude/skills/example/ — 새로 만들어요"), lines(Examples.set(json, "/minAppVersion", "0.4.0")).get("홈 폴더의 파일"));
    }

    @Test void 터미널에서_MCP_를_쓰는_것은_따로_눈에_띄게_보인다() {
        Map<String, Object> json = Examples.set(Examples.one("ssh"), "/permissions/mcp", "terminal");
        assertEquals(List.of("이 터미널에서 연 프로그램은 Pocketop 기능을 쓸 수 있어요"), lines(json).get("Pocketop 기능 (알림, 설정 등)"));
        assertTrue(loud(json).contains("Pocketop 기능 (알림, 설정 등)"));
        assertNull(lines(Examples.one("ssh")).get("Pocketop 기능 (알림, 설정 등)"));
    }

    /** 파일에서 깐 것은 개발자 옵션이 켜진 동안 쓴다 (#216). 목록 밖 저장소의 것은 깔지도 않지만 상세에는 쓰지 못한다고 보인다 */
    @Test void 공식이나_파일에서_깐_것이_아니면_MCP_를_쓰지_못한다고_보인다() {
        Manifest m = Examples.manifest(Examples.set(Examples.one("ssh"), "/permissions/mcp", "terminal"));
        String can = "이 터미널에서 연 프로그램은 Pocketop 기능을 쓸 수 있어요", filed = "개발자 옵션이 켜져 있는 동안 이 터미널에서 연 프로그램은 Pocketop 기능(알림, 설정 등)을 쓸 수 있어요",
                cannot = "요청했지만 공식 확장과 개발자 옵션에서 파일로 깐 확장만 쓸 수 있어요. 이 터미널에서 연 프로그램은 Pocketop 기능을 쓰지 못해요";
        assertEquals(List.of(new PocketopRequest.Group("Pocketop 기능 (알림, 설정 등)", List.of(can), true)), mcp(request(m, FakeExtensionPort.OFFICIAL)));
        assertEquals(List.of(new PocketopRequest.Group("Pocketop 기능 (알림, 설정 등)", List.of(filed), true)), mcp(request(m, Origin.FILE)));
        assertEquals(mcp(request(m, Origin.FILE)), mcp(Consent.again(List.of(new Consent.Item(m, Origin.FILE, null, false)), List.of())), "우분투가 바뀐 뒤 다시 깔 때도");
        assertEquals(List.of(new PocketopRequest.Group("Pocketop 기능 (알림, 설정 등)", List.of(cannot), false)), Consent.groups(m, false, false).stream().filter(g -> g.title().startsWith("Pocketop 기능")).toList());
    }

    @Test void 검색창은_공식이_아니면_debug_종류에서만_켜진다고_보인다() {
        Manifest m = Examples.manifest(Examples.searchBox());
        String can = "모니터에 검색창을 띄워요. 떠 있는 동안 누른 키는 검색창이 받아요", cannot = "요청했지만 공식 확장만 쓸 수 있어요. 이 확장으로는 모니터 검색창과 클립보드 기록이 켜지지 않아요";
        assertEquals(List.of(new PocketopRequest.Group("모니터 검색창", List.of(can), true)), search(m, FakeExtensionPort.OFFICIAL, false));
        assertEquals(List.of(new PocketopRequest.Group("모니터 검색창", List.of(cannot), false)), search(m, Origin.FILE, false));
        assertEquals(List.of(new PocketopRequest.Group("모니터 검색창", List.of(can), true)), search(m, Origin.FILE, true));
        assertEquals(List.of(), search(Examples.manifest(Examples.one("ssh")), FakeExtensionPort.OFFICIAL, false));
        assertTrue(Consent.grown(Examples.manifest(Examples.one("widgets")), m), "나중 판이 더하면 다시 묻는다");
    }

    private static List<PocketopRequest.Group> search(Manifest m, Origin from, boolean debug) {
        return Consent.request(new Consent.Item(m, from, null, debug), List.of(), List.of(), false).list().groups().stream().filter(g -> g.title().equals("모니터 검색창")).toList();
    }

    private static List<PocketopRequest.Group> mcp(PocketopRequest r) { return r.list().groups().stream().filter(g -> g.title().startsWith("Pocketop 기능")).toList(); }

    @Test void 파일과_스크립트와_시작할_때_도는_명령() {
        Map<String, List<String>> got = lines(Examples.one("starter-mac"));
        assertEquals(List.of("/usr/share/plasma/desktoptheme/pocketop/ — 새로 만들어요"), got.get("시스템 파일"));
        assertEquals("~/.config/plasmashellrc — 바꾸고, 지울 때 되돌려요", got.get("홈 폴더의 파일").get(1));
        assertEquals(List.of("설치할 때: install.sh", "제거할 때: uninstall.sh", "설치·제거·되돌리기 뒤: reload.sh"), got.get("스크립트 실행"));
        assertEquals(List.of("데스크탑이 뜰 때마다: starter-mac-apply check"), got.get("자동으로 실행되는 명령"));
        assertEquals(List.of("설정 dock-autohide 을(를) 바꿀 때: starter-mac-apply dock", "설정 bar-height 을(를) 바꿀 때: starter-mac-apply bar"),
                got.get("누르거나 설정을 바꾸면 실행되는 명령"));
    }

    @Test void 테마가_고치는_파일과_스크립트는_테마의_이름과_함께() {
        Map<String, Object> json = Examples.set(Examples.one("theme-mac"), "/themes/0/desktop/files/-", "~/.config/autostart/x.desktop");
        Map<String, List<String>> got = lines(json);
        assertEquals("홈 폴더: ~/.config/kdeglobals", got.get("테마 \u2068mac 밝게\u2069 을(를) 입힐 때 바꾸는 파일").get(0));
        assertEquals(List.of("입힐 때: theme/apply.sh", "풀고 나서: theme/reload.sh"), got.get("테마 \u2068mac 밝게\u2069 을(를) 입히고 풀 때 스크립트 실행"));
        assertEquals(List.of("~/.config/autostart/x.desktop"), got.get("로그인할 때 자동으로 실행"));
    }

    @Test void 모니터_앱과_앱_기능과_저장소_밖_패키지() {
        Map<String, List<String>> got = lines(Examples.one("tiles"));
        assertEquals(List.of("타일 note: hello-note add", "타일 top: htop", "타일 term: foot --fullscreen", "타일 term (데스크탑이 떠 있을 때): foot"),
                got.get("누르거나 설정을 바꾸면 실행되는 명령"));
        assertEquals(List.of("game-streaming"), got.get("켜는 앱 기능"));
        assertEquals(List.of("ghostty"), got.get("스크립트가 설치하는 패키지 (우분투 저장소 밖)"));
    }

    @Test void 받을_크기와_서비스() {
        Map<String, List<String>> got = lines(Examples.one("wallpaper"));
        assertEquals(List.of("dunes.jpg (2.5 MB) https://example.com/pocketop-wallpapers/releases/download/v1.0.0/dunes.jpg",
                "harbour.jpg (3.0 MB) https://example.com/pocketop-wallpapers/releases/download/v1.0.0/harbour.jpg"), got.get("받을 파일 (모두 5.5 MB)"));
        assertEquals(List.of("우분투가 켜져 있는 동안: wallpaper-rotate"), got.get("자동으로 실행되는 명령"));
    }

    @Test void 저절로_도는_자리와_apt_와_sudo_의_설정은_품는_폴더로_적어도_드러난다() {
        for (String path : List.of("/etc/profile.d/x.sh", "/etc/profile.d/", "/etc/xdg/", "~/.config/fish/conf.d/a.fish", "~/.profile", "~/.bash_aliases", "/etc/ld.so.preload",
                "~/.config/ghostty/config", "~/.config/ghostty/config.ghostty", "~/.config/ghostty/"))
            assertTrue(lines(file(path)).containsKey("로그인할 때 자동으로 실행"), path);
        for (String path : List.of("/etc/apt/sources.list.d/a.list", "/etc/apt/keyrings/a.gpg", "/etc/apt/trusted.gpg.d/"))
            assertTrue(lines(file(path)).containsKey("apt 저장소 추가"), path);
        for (String path : List.of("/etc/cron.d/x", "/etc/cron.daily/", "/var/spool/cron/crontabs/ubuntu", "/etc/crontab"))
            assertEquals(List.of("정해진 때에 자동으로 실행 (cron)"), loud(file(path)), path);
        for (String path : List.of("/etc/apt/apt.conf.d/70-example", "/etc/apt/apt.conf"))
            assertEquals(List.of("apt 설정 변경 (apt 를 쓸 때마다 명령을 돌릴 수 있어요)"), loud(file(path)), path);
        assertEquals(List.of("sudo 설정 변경"), loud(file("/etc/sudoers.d/x")));
        assertEquals(List.of("apt 저장소 추가", "apt 설정 변경 (apt 를 쓸 때마다 명령을 돌릴 수 있어요)"), loud(file("/etc/apt/")));
        Map<String, List<String>> plain = lines(file("/etc/profile-x"));
        assertEquals(List.of("시스템 파일"), List.copyOf(plain.keySet()));
    }

    private static Map<String, Object> file(String path) {
        Map<String, Object> json = bare();
        return Examples.set(json, "/permissions/files", Examples.array(Examples.object("path", path)));
    }

    /** 스키마에 명령이나 스크립트를 적는 자리가 늘면 확인창에도 늘려야 한다. 여기가 어긋나면 Consent 부터 고친다 */
    @Test void 스키마에서_명령을_적는_자리는_모두_알고_있다() {
        TreeSet<String> argv = new TreeSet<>(), scripts = new TreeSet<>();
        refs(Examples.json("extension-v1.schema.json"), "", "#/$defs/argv", argv);
        refs(Examples.json("extension-v1.schema.json"), "", "#/$defs/bundlePath", scripts);
        assertEquals(List.of("action.guest", "action.monitor.cmd", "action.monitor.desktop", "action.terminal", "services.cmd", "setting.apply",
                "setting.run", "startup.cmd", "widgets.source.cmd"), List.copyOf(argv));
        assertEquals(List.of("install", "reload", "themes.desktop.apply", "themes.desktop.revert", "uninstall"), List.copyOf(scripts));
    }

    private static void refs(Object node, String at, String ref, TreeSet<String> out) {
        if (node instanceof List<?> l) for (Object sub : l) refs(sub, at, ref, out);
        if (!(node instanceof Map<?, ?> m)) return;
        if (ref.equals(m.get("$ref"))) out.add(at);
        for (Map.Entry<?, ?> e : m.entrySet()) {
            boolean names = e.getKey().equals("properties") || e.getKey().equals("$defs");
            if (names) for (Map.Entry<?, ?> f : ((Map<?, ?>) e.getValue()).entrySet()) refs(f.getValue(), at.isEmpty() ? "" + f.getKey() : at + "." + f.getKey(), ref, out);
            else refs(e.getValue(), at, ref, out);
        }
    }

    @Test void 제작자가_쓴_설명은_넣지_않는다() {
        for (Map<String, Object> json : Examples.all().values()) {
            PocketopRequest r = request(Examples.manifest(json), FakeExtensionPort.OFFICIAL);
            String all = r.body() + r.list();
            List<String> written = new ArrayList<>();
            for (String field : List.of("summary", "description")) for (Object t : Manifest.map(json.get(field)).values()) written.add((String) t);
            written.add((String) Manifest.map(json.get("author")).get("name"));
            for (String t : written) assertFalse(all.contains(t), t);
        }
    }

    @Test void 확인_안_된_확장은_경고와_소유자를_보인다() {
        Manifest m = Examples.manifest(Examples.one("widgets"));
        PocketopRequest official = request(m, FakeExtensionPort.OFFICIAL), community = request(m, COMMUNITY), file = request(m, Origin.FILE);
        assertEquals(PocketopRequest.Kind.APPROVE, official.kind());
        assertEquals("\u2068위젯 예제\u2069 확장을 설치할까요?", official.title());
        assertEquals("example.hello-widgets · 1.0.0", official.body());
        assertEquals("example.hello-widgets · 1.0.0", community.list().about(), "폰 모달에도 판이 보인다");
        assertNull(official.list().warning());
        assertTrue(community.list().warning().startsWith("확인 안 됨") && community.list().warning().endsWith("저장소 소유자: example"));
        assertTrue(community.body().endsWith(community.list().warning()), "생체 확인 창과 모니터에도");
        assertTrue(file.list().warning().startsWith("확인 안 됨"));
        for (PocketopRequest r : List.of(official, community, file)) assertTrue(r.list().always().contains("모든 권한") && r.list().always().contains("폰 셸"));
    }

    @Test void 기기_언어가_영어면_한글이_없다() {
        TestTexts.use("en");
        for (Map<String, Object> json : Examples.all().values()) {
            String all = request(Examples.manifest(json), COMMUNITY).toString();
            assertFalse(all.matches("(?s).*[ㄱ-ㅎㅏ-ㅣ가-힣].*"), all);
        }
    }

    // ================= 업데이트와 여럿 =================
    @Test void 여럿이면_확장마다_머리를_두고_확인_안_된_것을_가린다() {
        Manifest a = Examples.manifest(Examples.one("ssh")), b = Examples.manifest(Examples.one("widgets"));
        PocketopRequest r = Consent.request(new Consent.Item(a, FakeExtensionPort.OFFICIAL, "0.9.0", false), List.of(new Consent.Item(b, COMMUNITY, null, false)), List.of(), false);
        assertTrue(r.title().endsWith("확장을 업데이트할까요?"), r.title());
        assertEquals("ssh · 0.9.0 → " + a.version(), r.list().about());
        List<PocketopRequest.Group> groups = r.list().groups();
        int second = 1 + Consent.groups(a, true, true).size();
        assertEquals(List.of(r.list().about()), groups.get(0).lines());
        assertEquals(Consent.groups(a, true, true), groups.subList(1, second));
        assertEquals("example.hello-widgets · 1.0.0", groups.get(second).lines().get(0));
        assertTrue(groups.get(second).loud() && groups.get(second).lines().get(1).startsWith("확인 안 됨"));
        assertEquals(Consent.groups(b, false, false), groups.subList(second + 1, groups.size()));
    }

    private static boolean grown(String example, String pointer, Object value) {
        return Consent.grown(Examples.manifest(Examples.one(example)), Examples.manifest(Examples.set(Examples.one(example), pointer, value)));
    }

    @Test void 같거나_줄어든_권한은_늘지_않은_것이다() {
        for (Map.Entry<String, Map<String, Object>> e : Examples.all().entrySet())
            assertFalse(Consent.grown(Examples.manifest(e.getValue()), Examples.manifest(Examples.set(Examples.one(e.getKey()), "/version", "99.0.0"))), e.getKey());
        assertFalse(Consent.grown(Examples.manifest(Examples.one("ssh")), Examples.manifest(Examples.remove(Examples.one("ssh"), "/permissions/apt"))));
        assertFalse(grown("ssh", "/summary/en", "Other words"));
    }

    @Test void 확인창에_없던_것이_생기면_늘어난_것이다() {
        assertTrue(grown("ssh", "/permissions/apt/-", "curl"), "패키지");
        assertTrue(grown("ssh", "/permissions/microphone", true), "쓰는 것");
        assertTrue(grown("ssh", "/permissions/mcp", "terminal"), "터미널의 MCP");
        assertTrue(grown("widgets", "/widgets/0/source", Examples.object("cmd", Examples.array("other"))), "저절로 도는 명령");
        assertTrue(grown("starter-mac", "/startup/0/cmd/0", "starter-mac-apply2"), "명령은 한 글자만 달라도");
        assertTrue(grown("starter-mac", "/services", Examples.array(Examples.object("id", "x", "cmd", Examples.array("x"), "when", "base"))), "서비스");
        assertTrue(grown("theme-mac", "/themes/0/desktop/files/-", "~/.config/other"), "테마가 고치는 파일");
    }

    /** 위젯을 뺀 예제 */
    private static Map<String, Object> bare() { return Examples.remove(Examples.remove(Examples.one("widgets"), "/widgets"), "/widgetLayout"); }

    private static boolean files(String before, String now) {
        Map<String, Object> a = bare(), b = bare();
        return Consent.grown(Examples.manifest(Examples.set(a, "/permissions/files", decls(before))), Examples.manifest(Examples.set(b, "/permissions/files", decls(now))));
    }

    /** "/경로 방식" 을 쉼표로 */
    private static List<Object> decls(String text) {
        List<Object> out = new ArrayList<>();
        for (String one : text.split(", ")) {
            Map<String, Object> f = Examples.object("path", one.split(" ")[0]);
            if (one.contains(" ")) f.put("mode", one.split(" ")[1]);
            if (one.endsWith("block")) f.put("comment", "#");
            out.add(f);
        }
        return out;
    }

    @Test void 파일은_옛_선언이_품지_않거나_방식이_달라지면_늘어난_것이다() {
        assertFalse(files("/usr/share/a/, /etc/b", "/etc/b"));
        assertFalse(files("/usr/share/a/", "/usr/share/a/one, /usr/share/a/two/"), "허용한 폴더의 안");
        assertFalse(files("/etc/profile.d/a/", "/etc/profile.d/a/x.sh"), "로그인 자리도 이미 보였다");
        assertTrue(files("/usr/share/a/one", "/usr/share/a/"), "폴더로 넓어짐");
        assertTrue(files("/usr/share/a", "/usr/share/ab"));
        assertTrue(files("/etc/b", "/etc/b, /etc/c"));
        assertTrue(files("~/.x block", "~/.x restore"), "방식이 달라짐");
        assertTrue(files("~/.x restore", "~/.x keep"), "되돌린다던 파일이 남게 됨");
        assertFalse(files("~/.x keep", "~/.x keep"));
        assertTrue(files("/usr/share/a/", "/usr/share/a/one restore"), "폴더 안이라도 방식이 다름");
    }
}
