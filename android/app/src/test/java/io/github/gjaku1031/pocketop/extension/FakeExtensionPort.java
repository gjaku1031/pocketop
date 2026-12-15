package io.github.gjaku1031.pocketop.extension;

import io.github.gjaku1031.pocketop.catalog.Catalog;
import io.github.gjaku1031.pocketop.catalog.Repository;
import io.github.gjaku1031.pocketop.catalog.TestCatalog;
import io.github.gjaku1031.pocketop.guest.TarBuilder;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.zip.GZIPOutputStream;

/** 우분투 없는 폰. 엔진 대신 명령마다 정해 둔 셸 글이 돈다 (진짜 엔진은 tools/rootfs/ext-engine-test.sh) */
public final class FakeExtensionPort implements Extensions.Port {
    private final File dir;
    final FitTest.Phone phone = new FitTest.Phone();
    /** 엔진의 명령 → 셸 글 */
    final Map<String, String> engine = new HashMap<>(Map.of(
            "check", "echo '{\"ok\": true, \"result\": {}}'",
            "install", "echo '{\"ok\": true, \"result\": {\"id\": \"x\"}}'",
            "uninstall", "echo '{\"ok\": true, \"result\": {\"id\": \"x\"}}'",
            "plan-uninstall", "echo '{\"ok\": true, \"result\": {}}'",
            "theme-on", "echo '{\"ok\": true, \"result\": {}}'",
            "theme-changed", "echo '{\"ok\": true, \"result\": {\"changed\": []}}'",
            "theme-off", "echo '{\"ok\": true, \"result\": {}}'",
            "theme-wallpaper", "echo '{\"ok\": true, \"result\": {}}'",
            "recover", "echo '{\"ok\": true, \"result\": {\"recovered\": []}}'"));
    /** 부른 차례 */
    final List<List<String>> calls = Collections.synchronizedList(new ArrayList<>());
    /** 엔진의 명령과 프로그램 내리고 띄우기의 차례 */
    final List<String> events = Collections.synchronizedList(new ArrayList<>());
    /** 프로그램을 내리고 띄우는 쪽을 바꿔 끼운다 (ServicesTest) */
    Function<Collection<String>, Runnable> services = ids -> () -> { };
    final FakePocketop pocketop = new FakePocketop();
    String other;
    int awake;
    /** 엔진이 정말로 한 것처럼 게스트를 바꾼다. 부르기 바로 앞에 인자를 받는다 */
    java.util.function.Consumer<List<String>> acting = args -> { };
    /** 사람이 연 프로그램이 도는 확장 */
    Set<String> open = Set.of();
    /** 고장난 확장 */
    Set<String> broken = Set.of();
    /** 앱이 아는 목록. 처음에는 한 번도 받지 못한 것 */
    Catalog catalog;
    /** 앱에 실려 나오는 확장이 깔려 있다 */
    public boolean carried;

    public FakeExtensionPort(File dir) {
        this.dir = dir;
        TestCatalog none = new TestCatalog();
        catalog = none.catalog(new File(dir, "no-list"), List.of(none.key()), r -> { throw new AssertionError("목록만 받아야 함"); }, () -> 1);
        try {
            Files.createDirectories(mark().getParent());
            Files.createFile(mark());
        } catch (IOException e) { throw new java.io.UncheckedIOException(e); }
    }

    /** 엔진이 일한 적이 있는 우분투라는 표시 ({@link Records#settled}) */
    private Path mark() { return guestRoot().toPath().resolve("var/lib/pocketop/ext-engine"); }

    /** 우분투를 새로 깔았다. 홈을 남기면 기록도 남는다. 엔진의 recover 가 새 우분투를 제 것으로 적는다 */
    void freshUbuntu(boolean keepHome) throws IOException {
        Path kept = dir.toPath().resolve("kept-home");
        if (keepHome) Files.move(guestHome().toPath(), kept);
        io.github.gjaku1031.pocketop.guest.Trees.removeTree(guestRoot());
        Files.createDirectories(guestRoot().toPath());
        if (keepHome) Files.move(kept, guestHome().toPath());
        engine.put("recover", "mkdir -p '" + mark().getParent() + "'; : > '" + mark() + "'; echo '{\"ok\": true, \"result\": {\"recovered\": []}}'");
    }

    public List<String> commands() { synchronized (calls) { return calls.stream().map(c -> c.get(0)).toList(); } }

    /** 목록의 출처. 앱에서는 {@link Offer#receive} 만 만들 수 있다 */
    static final Origin OFFICIAL = new Origin(Origin.Kind.OFFICIAL, Repository.of("https://github.com/example/pocketop"));
    static Origin community(String url) { return new Origin(Origin.Kind.REPOSITORY, Repository.of(url)); }

    /** 규격 1장의 가장 작은 확장을 담은 tar.gz (파일이 manifest 하나뿐이다) */
    static Offer.Archive example() {
        return archive(new TarBuilder().file("top/extension.json", 0644, """
                {"apiVersion": 1, "id": "example.top", "name": {"en": "Processes", "ko": "프로세스"}, "summary": {"en": "Open htop"},
                 "author": {"name": "Example Author"}, "version": "1.0.0", "license": "MIT", "minAppVersion": "1.0.0",
                 "platforms": ["arm64-v8a"], "needs": {"ubuntu": "base"}, "permissions": {"apt": ["htop"]},
                 "tiles": [{"id": "top", "icon": "nf:f080", "label": {"en": "Processes"}, "action": {"terminal": ["htop"]}}]}"""));
    }

    /** 파일로 넣은, 의존이 없는 묶음 하나 */
    /** 빈 gzip 조각 10만 개를 앞에 이어 붙인 것 */
    static byte[] emptyGzips(Offer.Archive then) throws IOException {
        java.io.ByteArrayOutputStream one = new java.io.ByteArrayOutputStream(), all = new java.io.ByteArrayOutputStream();
        new java.util.zip.GZIPOutputStream(one).close();
        for (int i = 0; i < 100_000; i++) one.writeTo(all);
        try (java.io.InputStream in = then.open()) { in.transferTo(all); }
        return all.toByteArray();
    }

    static Offer offer() { return Offer.file(example()); }

    /** 다른 패키지의 시험이 그것을 깐다 */
    public static Extensions.Result install(Extensions extensions) { return extensions.install(offer(), Set.of(), (id, from) -> null); }

    /** 그 manifest 하나만 든 저장소 */
    static Offer.Archive archive(Map<String, Object> json) { return archive(new TarBuilder().file("example-tiles-aaaaaaa/extension.json", 0644, new JSONObject(json).toString())); }

    /** 그 manifest 하나만 든 묶음. 목록의 출처면 목록이 그 묶음의 해시를 안다 */
    static Offer offer(Map<String, Object> json, Origin from) {
        Offer.Archive archive = archive(json);
        if (from == Origin.FILE) return Offer.file(archive);
        try {
            return Offer.listed(TestCatalog.entry(from.kind() == Origin.Kind.OFFICIAL, json, from.repository().toString(), "", digest(archive)), archive);
        } catch (JSONException e) { throw new IllegalStateException(e); }
    }

    /** 저장소의 맨 위가 묶음일 때의 묶음 해시. 셈이 규격대로인지는 BundleTest 와 OfferTest 가 본다 */
    static String digest(Offer.Archive archive) {
        try {
            return Offer.file(archive).receive(Files.createTempDirectory("bundle").toFile(), () -> false).digest();
        } catch (IOException e) { throw new java.io.UncheckedIOException(e); }
    }

    /** 가장 작은 확장의 manifest */
    public static Map<String, Object> manifest(String id, String version) {
        return Examples.object("apiVersion", 1L, "id", id, "name", Examples.object("en", id), "summary", Examples.object("en", "x"),
                "author", Examples.object("name", "Example Author"), "version", version, "license", "MIT", "minAppVersion", "1.0.0",
                "platforms", Examples.array("arm64-v8a"), "needs", Examples.object("ubuntu", "base"), "permissions", Examples.object());
    }

    /** 깔아 둔 것처럼 적는다: 엔진의 기록과, 앱이 폰에 남긴 묶음과 그 출처. 기록만 고친 것은 {@link #record} */
    public void installed(Map<String, Object> json, String origin) {
        record(json, origin, "installed");
        File from = new File(guestRoot(), "opt/pocketop/ext/" + json.get("id") + "/" + json.get("version"));
        try {
            String digest = Bundle.open(from).digest();
            new PhoneRecords(phone()).keep(digest, from);
            new PhoneRecords(phone()).came((String) json.get("id"), digest, Origin.recorded(origin));
        } catch (IOException e) { throw new java.io.UncheckedIOException(e); }
    }

    /** 진짜 엔진처럼: install 은 묶음을 제자리에 두고 적고, uninstall 은 둘 다 없앤다. 묶음 하나만 안다 */
    void act(List<String> args) {
        try {
            if (args.get(0).equals("uninstall")) {
                Files.delete(records().resolve(args.get(1) + ".json"));
                io.github.gjaku1031.pocketop.guest.Trees.removeTree(new File(guestRoot(), "opt/pocketop/ext/" + args.get(1)));
            }
            if (!args.get(0).equals("install")) return;
            Path from = Path.of(args.get(1));
            assertDigest(from, args.get(args.indexOf("--digest") + 1));
            Map<String, Object> json = Manifest.map(StrictJson.parse(Files.readAllBytes(from.resolve("extension.json"))));
            Path to = folder(json);
            Files.createDirectories(to.getParent());
            try (java.util.stream.Stream<Path> all = Files.walk(from)) {
                for (Path p : all.toList()) Files.copy(p, to.resolve(from.relativize(p).toString()), java.nio.file.StandardCopyOption.COPY_ATTRIBUTES);
            }
            write(json, args.get(args.indexOf("--origin") + 1), "installed");
        } catch (IOException e) { throw new java.io.UncheckedIOException(e); }
    }

    private static void assertDigest(Path bundle, String digest) throws IOException {
        if (!Bundle.open(bundle.toFile()).digest().equals(digest)) throw new AssertionError("묶음과 해시가 다름: " + bundle);
    }

    private Path records() { return guestHome().toPath().resolve(".local/state/pocketop/engine/records"); }
    private Path folder(Map<String, Object> json) { return guestRoot().toPath().resolve("opt/pocketop/ext/" + json.get("id") + "/" + json.get("version")); }

    void record(Map<String, Object> json, String origin, String state) {
        try {
            Files.createDirectories(folder(json));
            Files.writeString(folder(json).resolve("extension.json"), new JSONObject(json).toString());
        } catch (IOException e) { throw new IllegalStateException(e); }
        write(json, origin, state);
    }

    private void write(Map<String, Object> json, String origin, String state) {
        try {
            String id = (String) json.get("id"), folder = "/opt/pocketop/ext/" + id + "/" + json.get("version");
            Path dir = folder(json), records = records();
            Files.createDirectories(records);
            JSONObject rec = new JSONObject().put("id", id).put("version", json.get("version")).put("state", state).put("origin", origin).put("dir", folder)
                    .put("digest", Bundle.open(dir.toFile()).digest())
                    .put("ubuntu", ((Map<?, ?>) json.get("needs")).get("ubuntu"));
            for (String k : List.of("depends", "conflicts", "services", "startup")) rec.put(k, new JSONArray((List<?>) json.getOrDefault(k, List.of())));
            Files.writeString(records.resolve(id + ".json"), rec.toString());
        } catch (IOException | JSONException e) { throw new IllegalStateException(e); }
    }

    static Offer.Archive archive(TarBuilder tar) {
        ByteArrayOutputStream gz = new ByteArrayOutputStream();
        try (GZIPOutputStream out = new GZIPOutputStream(gz)) { tar.stream().transferTo(out); } catch (IOException e) { throw new java.io.UncheckedIOException(e); }
        return () -> new ByteArrayInputStream(gz.toByteArray());
    }

    @Override public Process start(List<String> args, File out) throws IOException {
        calls.add(List.copyOf(args));
        events.add(args.get(0));
        acting.accept(args);
        return new ProcessBuilder("/bin/sh", "-c", engine.get(args.get(0))).redirectErrorStream(true).redirectOutput(out).start();
    }

    @Override public byte[] schema() { return Examples.bytes("extension-v1.schema.json"); }
    @Override public Fit.Device device() { return phone; }
    @Override public Bundle.Images images() { return f -> null; }
    @Override public File work() { return new File(dir, "work/a"); }
    /** 앱의 filesDir. 안의 자리도 앱과 같다: 백업이 이것을 담고 바꾼다 */
    File files() { return new File(dir, "files"); }
    /** 자산을 받는 길 (AssetsTest) */
    Assets.Source source = (pin, to, stop) -> { throw new IOException("망 없음"); };
    long free = 1L << 40;
    @Override public Assets.Source assets() { return (pin, to, stop) -> { events.add("get " + pin.name); source.download(pin, to, stop); }; }
    @Override public long free() { return free; }
    /** 서명된 공식 목록에 있는 묶음의 해시 */
    final Set<String> listed = new java.util.HashSet<>();
    @Override public boolean listed(String id, String version, String digest) { return listed.contains(digest); }
    @Override public File phone() { return new File(files(), PhoneRecords.DIR); }
    @Override public File guestRoot() { return new File(files(), "linuxfs"); }
    @Override public File guestHome() { return new File(guestRoot(), "root"); }
    @Override public String otherWork() { return other; }
    @Override public void writeOwnedFiles() { }
    @Override public boolean carried(AppFeatures.Feature f) { return carried; }
    @Override public void erase(AppFeatures.Feature f) { events.add("erase " + f.id); }
    /** {@link #removed} 로 알린 지운 확장들 */
    public final List<List<String>> removed = new ArrayList<>();
    @Override public void removed(List<String> ids) { removed.add(List.copyOf(ids)); }
    @Override public Themes.Phone pocketop() { return pocketop; }
    @Override public List<String> open(Collection<String> ids) { return ids.stream().filter(open::contains).toList(); }
    @Override public boolean broken(String id) { return broken.contains(id); }
    @Override public Runnable awake() { awake++; return () -> awake--; }
    @Override public Runnable hold(Collection<String> ids) {
        Runnable up = services.apply(ids);
        events.add("hold " + String.join(" ", ids));
        return () -> { events.add("up"); up.run(); };
    }
    @Override public Catalog.View catalog(boolean fresh) { return fresh ? catalog.refresh() : catalog.view(); }
}
