package io.github.gjaku1031.pocketop.extension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.widget.Widget;

import org.json.JSONObject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 깔린 확장이 선언한 것을 읽기, 그 위젯을 엔진의 꼴로 */
class DeclaredTest {
    private static final String ID = "example.hello-widgets";

    @TempDir Path root;
    private Path home;
    private Fit.Ubuntu ubuntu = Fit.Ubuntu.BASE;
    private int changes;

    private final Declared declared = new Declared(new Declared.Port() {
        @Override public Map<String, Records.Entry> records() { return Records.read(home.toFile()); }
        @Override public PhoneRecords phone() { return DeclaredTest.this.phone(); }
        @Override public Fit.Ubuntu ubuntu() { return ubuntu; }
        @Override public File guestRoot() { return root.toFile(); }
        @Override public byte[] schema() { return Examples.bytes("extension-v1.schema.json"); }
    });

    @BeforeEach void home() throws IOException {
        home = Files.createDirectories(root.resolve("home/ubuntu"));
        Files.createDirectories(home.resolve(".local/state/pocketop/engine/records"));
        declared.addObserver(() -> changes++);
    }

    private static String dir(String id, String version) { return "/opt/pocketop/ext/" + id + "/" + version; }

    private void record(String id, String version, String state, String ubuntu) throws IOException {
        Files.writeString(home.resolve(".local/state/pocketop/engine/records/" + id + ".json"),
                new JSONObject(Map.of("id", id, "version", version, "state", state, "dir", dir(id, version), "ubuntu", ubuntu)).toString());
    }

    private void manifest(Map<String, Object> m, String id, String version) throws IOException {
        Path d = Files.createDirectories(root.resolve(dir(id, version).substring(1)));
        Files.writeString(d.resolve("extension.json"), new JSONObject(m).toString());
    }

    private void install() throws IOException {
        record(ID, "1.0.0", "installed", "base");
        manifest(Examples.one("widgets"), ID, "1.0.0");
    }

    private List<String> ids() { return declared.now().stream().map(Declared.Item::id).toList(); }

    @Test void 깔린_것만_읽고_달라졌을_때만_알린다() throws IOException {
        declared.refresh();
        assertEquals(List.of(), ids());
        assertEquals(0, changes);
        install();
        assertEquals(List.of(), ids(), "다시 읽기 전에는 쥔 목록");
        declared.refresh();
        declared.refresh();
        assertEquals(List.of(ID), ids());
        assertEquals("\u2068위젯 예제\u2069", declared.now().get(0).name());
        assertEquals(1, changes);
        Files.delete(home.resolve(".local/state/pocketop/engine/records/" + ID + ".json"));
        declared.refresh();
        assertEquals(List.of(), ids());
        assertEquals(2, changes);
    }

    @Test void 앱_기능을_가리키는_확장이_깔려_있는_동안_그_기능을_쓴다() throws IOException {
        AppFeatures.Feature f = AppFeatures.Feature.GAME_STREAMING;
        install();
        declared.refresh();
        assertEquals(List.of(), AppFeatures.users(declared, f, false), "가리키지 않는 확장");
        Map<String, Object> couch = Examples.set(Examples.one("game-streaming"), "/id", "example.couch");
        couch = Examples.set(couch, "/name", Examples.object("en", "Couch"));
        record("example.couch", "1.0.0", "installed", "desktop");
        manifest(couch, "example.couch", "1.0.0");
        declared.refresh();
        assertEquals(List.of("\u2068Couch\u2069"), AppFeatures.users(declared, f, false), "데스크탑이 없어 쉬어도 깔려 있는 것이다");
        Files.delete(home.resolve(".local/state/pocketop/engine/records/example.couch.json"));
        declared.refresh();
        assertEquals(List.of(), AppFeatures.users(declared, f, false));
    }

    @Test void 하다_만_것과_폴더가_없는_것은_빠진다() throws IOException {
        for (String state : List.of("installing", "updating", "switching", "removing")) {
            record(ID, "1.0.0", state, "base");
            manifest(Examples.one("widgets"), ID, "1.0.0");
            declared.refresh();
            assertEquals(List.of(), ids(), state);
        }
        record("example.gone", "1.0.0", "installed", "base");
        declared.refresh();
        assertEquals(List.of(), ids());
    }

    @Test void 깔린_뒤에_고쳐진_manifest_는_그_확장만_뺀다() throws IOException {
        install();
        Map<String, Object> bad = Examples.one("widgets");
        bad.put("id", "example.broken");
        Examples.set(bad, "/widgets/0/every", 1L);   // 규격보다 잦다
        record("example.broken", "1.0.0", "installed", "base");
        manifest(bad, "example.broken", "1.0.0");
        record("example.other", "1.0.0", "installed", "base");
        manifest(Examples.one("widgets"), "example.other", "1.0.0");   // 남의 id 를 적었다
        Map<String, Object> newer = Examples.one("widgets");
        newer.put("id", "example.newer");
        record("example.newer", "2.0.0", "installed", "base");
        manifest(newer, "example.newer", "2.0.0");   // 기록과 다른 판
        declared.refresh();
        assertEquals(List.of(ID), ids());
    }

    @Test void 선언한_위젯을_자리와_기기_언어의_이름으로() throws IOException {
        Map<String, Object> m = Examples.one("widgets");
        Examples.set(m, "/widgets/0/label/ko", "켜진\u202e 시간");
        record(ID, "1.0.0", "installed", "base");
        manifest(m, ID, "1.0.0");
        declared.refresh();
        List<Widget> all = DeclaredWidgets.of(declared);
        assertEquals(List.of("uptime", "disk", "load", "net", "power", "phone", "hosts", "desk-hosts"), all.stream().map(w -> w.id().substring(ID.length() + 1)).toList());
        assertEquals("\u2068켜진 시간\u2069", all.get(0).label(), "글의 방향을 뒤집는 글자는 빠진다");
        assertEquals(null, all.get(3).label());
        assertEquals(Widget.Slot.PHONE_TOP, all.get(3).slot());
        assertEquals(Widget.Slot.DESKTOP, all.get(7).slot());
        assertEquals(Widget.Shape.BARS, all.get(5).shape());
        assertEquals(new Widget.Builtin("phone-usage"), all.get(5).source());
        Widget.Command uptime = (Widget.Command) all.get(0).source(), net = (Widget.Command) all.get(3).source();
        assertEquals(List.of("hello-value", "uptime"), uptime.argv());
        assertEquals(60, uptime.everySec());
        assertEquals(30, net.everySec(), "적지 않으면 30초");
        assertEquals(Map.of(ID, "\u2068위젯 예제\u2069"), DeclaredWidgets.names(declared));
    }

    @Test void 쉬는_확장의_위젯은_명령을_돌리지_않는다() throws IOException {
        Map<String, Object> m = Examples.one("widgets");
        Examples.set(m, "/needs/ubuntu", "desktop");
        record(ID, "1.0.0", "installed", "desktop");
        manifest(m, ID, "1.0.0");
        declared.refresh();
        assertEquals(8, DeclaredWidgets.of(declared).size(), "자리는 남는다");
        assertTrue(DeclaredWidgets.of(declared).stream().noneMatch(w -> w.source() instanceof Widget.Command));
        ubuntu = Fit.Ubuntu.DESKTOP;
        declared.refresh();
        assertTrue(DeclaredWidgets.of(declared).stream().anyMatch(w -> w.source() instanceof Widget.Command));
        assertEquals(2, changes);
    }

    /** 엔진이 만드는 환경과 어긋나면 같은 확장의 서비스와 위젯이 다른 폴더를 본다 */
    @Test void 환경은_엔진의_것과_같은_이름과_PATH() throws IOException {
        install();
        declared.refresh();
        Map<String, String> env = ((Widget.Command) DeclaredWidgets.of(declared).get(0).source()).env();
        String source = Files.readString(Path.of("../../guest/rootfs/usr/local/lib/pocketop/ext_engine.py"));
        String made = source.substring(source.indexOf("env.update(POCKETOP_EXT_ID"));
        made = made.substring(0, made.indexOf("% (rec[\"dir\"], BIN)"));
        Matcher name = Pattern.compile("(POCKETOP_(?:EXT_[A-Z]+|API)|PATH)=").matcher(made);
        int found = 0;
        for (; name.find(); found++) assertTrue(env.containsKey(name.group(1)), name.group(1));
        assertEquals(env.size(), found);
        Matcher path = Pattern.compile("PATH=\"(.*?)\"").matcher(made);
        assertTrue(path.find());
        assertEquals(path.group(1).replaceFirst("%s", dir(ID, "1.0.0")).replaceFirst("%s", "/opt/pocketop/bin"), env.get("PATH"));
        assertEquals(dir(ID, "1.0.0"), env.get(DeclaredWidgets.FOLDER));
        assertEquals("/home/ubuntu/.config/pocketop/ext/" + ID, env.get("POCKETOP_EXT_CONFIG"));
        assertEquals("/home/ubuntu/.local/state/pocketop/ext/" + ID, env.get("POCKETOP_EXT_STATE"));
    }

    // ================= 공식 확장만 켜는 기능 =================
    private PhoneRecords phone() { return new PhoneRecords(root.resolve("phone").toFile()); }

    /** 정식판과 debug 종류에서 검색창을 켜는 확장의 수 */
    private List<Integer> search() {
        declared.refresh();
        AppFeatures.Feature f = AppFeatures.Feature.SEARCH_BOX;
        return List.of(AppFeatures.users(declared, f, false).size(), AppFeatures.users(declared, f, true).size());
    }

    private void record(String origin, String digest) throws IOException {
        Files.writeString(home.resolve(".local/state/pocketop/engine/records/" + ID + ".json"),
                new JSONObject(Map.of("id", ID, "version", "1.0.0", "state", "installed", "dir", dir(ID, "1.0.0"), "ubuntu", "base", "origin", origin, "digest", digest)).toString());
    }

    /** 그 출처에서 깔았다: 설치 폴더, 남겨 둔 묶음, 게스트의 기록, 폰의 장부가 같은 말을 한다. 묶음의 해시를 준다 */
    private String installed(Map<String, Object> m, String origin) throws IOException {
        manifest(m, ID, "1.0.0");
        File from = root.resolve(dir(ID, "1.0.0").substring(1)).toFile();
        String digest = Bundle.open(from).digest();
        phone().keep(digest, from);
        phone().place(List.of(new PhoneRecords.Entry(ID, "1.0.0", origin, digest, false, "base", false, false)));
        record(origin, digest);
        return digest;
    }

    @Test void 검색창은_공식_확장만_켜고_파일은_debug_종류에서만() throws IOException {
        for (Map.Entry<String, List<Integer>> e : Map.of("official", List.of(1, 1), "file", List.of(0, 1), "https://github.com/example/hello", List.of(0, 0), "", List.of(0, 0)).entrySet()) {
            installed(Examples.searchBox(), e.getKey());
            assertEquals(e.getValue(), search(), "출처 '" + e.getKey() + "'");
        }
    }

    @Test void 게스트의_기록만_공식으로_고치면_검색창이_켜지지_않는다() throws IOException {
        String digest = installed(Examples.searchBox(), "file");
        assertEquals(List.of(0, 1), search());
        record("official", digest);
        assertEquals(List.of(0, 0), search(), "폰의 장부는 파일이라고 한다");
        record("file", digest);
        assertEquals(List.of(0, 1), search());
        record("official", "0".repeat(64));
        assertEquals(List.of(0, 0), search(), "장부에 없는 묶음");
    }

    @Test void 공식_확장도_깔_때_청하지_않은_검색창은_켜지_못한다() throws IOException {
        installed(Examples.one("widgets"), "official");
        manifest(Examples.searchBox(), ID, "1.0.0");   // 깔린 뒤에 설치 폴더의 것만 고쳤다
        assertEquals(List.of(0, 0), search());
        String digest = installed(Examples.searchBox(), "official");
        assertEquals(List.of(1, 1), search());
        Files.writeString(phone().bundle(digest).toPath().resolve("more"), "x");
        assertEquals(List.of(0, 0), search(), "남겨 둔 묶음이 그 묶음이 아니다");
    }

    @Test void 켜졌는지_볼_때마다_파일을_읽지_않는다() throws IOException {
        String digest = installed(Examples.searchBox(), "official");
        declared.refresh();
        io.github.gjaku1031.pocketop.guest.Trees.removeTree(phone().bundle(digest));
        assertEquals(1, AppFeatures.users(declared, AppFeatures.Feature.SEARCH_BOX, false).size(), "목록을 다시 읽기 전에는 쥔 답");
        assertEquals(List.of(0, 0), search());
    }
}
