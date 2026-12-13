package io.github.gjaku1031.pocketop.extension;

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
            "recover", "echo '{\"ok\": true, \"result\": {\"recovered\": []}}'"));
    /** 부른 차례 */
    final List<List<String>> calls = Collections.synchronizedList(new ArrayList<>());
    /** 엔진의 명령과 프로그램 내리고 띄우기의 차례 */
    final List<String> events = Collections.synchronizedList(new ArrayList<>());
    /** 프로그램을 내리고 띄우는 쪽을 바꿔 끼운다 (ServicesTest) */
    Function<Collection<String>, Runnable> services = ids -> () -> { };
    String other;
    int awake;
    /** 고장난 확장 */
    Set<String> broken = Set.of();

    public FakeExtensionPort(File dir) { this.dir = dir; }

    public List<String> commands() { synchronized (calls) { return calls.stream().map(c -> c.get(0)).toList(); } }

    /** 규격 1장의 가장 작은 확장을 담은 tar.gz (파일이 manifest 하나뿐이다) */
    public static Extensions.Archive example() {
        return archive(new TarBuilder().file("extension.json", 0644, """
                {"apiVersion": 1, "id": "example.top", "name": {"en": "Processes", "ko": "프로세스"}, "summary": {"en": "Open htop"},
                 "author": {"name": "Example Author"}, "version": "1.0.0", "license": "MIT", "minAppVersion": "1.0.0",
                 "platforms": ["arm64-v8a"], "needs": {"ubuntu": "base"}, "permissions": {"apt": ["htop"]},
                 "tiles": [{"id": "top", "icon": "nf:f080", "label": {"en": "Processes"}, "action": {"terminal": ["htop"]}}]}"""));
    }

    /** 아무것도 묻지 않는 설치: 의존이 없는 묶음 하나 */
    public static Extensions.Offer offer() { return new Extensions.Offer(example(), Origin.FILE); }

    /** 그 manifest 하나만 든 묶음 */
    static Extensions.Offer offer(Map<String, Object> json, Origin from) {
        return new Extensions.Offer(archive(new TarBuilder().file("extension.json", 0644, new JSONObject(json).toString())), from);
    }

    /** 가장 작은 확장의 manifest */
    static Map<String, Object> manifest(String id, String version) {
        return Examples.object("apiVersion", 1L, "id", id, "name", Examples.object("en", id), "summary", Examples.object("en", "x"),
                "author", Examples.object("name", "Example Author"), "version", version, "license", "MIT", "minAppVersion", "1.0.0",
                "platforms", Examples.array("arm64-v8a"), "needs", Examples.object("ubuntu", "base"), "permissions", Examples.object());
    }

    /** 엔진이 깔아 둔 것처럼 적는다 */
    void installed(Map<String, Object> json, String origin) { record(json, origin, "installed"); }

    void record(Map<String, Object> json, String origin, String state) {
        try {
            String id = (String) json.get("id"), folder = "/opt/pocketop/ext/" + id + "/" + json.get("version");
            Path dir = guestRoot().toPath().resolve(folder.substring(1)), records = guestHome().toPath().resolve(".local/state/pocketop/engine/records");
            Files.createDirectories(dir);
            Files.writeString(dir.resolve("extension.json"), new JSONObject(json).toString());
            Files.createDirectories(records);
            JSONObject rec = new JSONObject().put("id", id).put("version", json.get("version")).put("state", state).put("origin", origin).put("dir", folder)
                    .put("digest", Bundle.open(dir.toFile()).digest())
                    .put("ubuntu", ((Map<?, ?>) json.get("needs")).get("ubuntu"));
            for (String k : List.of("depends", "conflicts", "services", "startup")) rec.put(k, new JSONArray((List<?>) json.getOrDefault(k, List.of())));
            Files.writeString(records.resolve(id + ".json"), rec.toString());
        } catch (IOException | JSONException e) { throw new IllegalStateException(e); }
    }

    static Extensions.Archive archive(TarBuilder tar) {
        ByteArrayOutputStream gz = new ByteArrayOutputStream();
        try (GZIPOutputStream out = new GZIPOutputStream(gz)) { tar.stream().transferTo(out); } catch (IOException e) { throw new java.io.UncheckedIOException(e); }
        return () -> new ByteArrayInputStream(gz.toByteArray());
    }

    @Override public Process start(List<String> args, File out) throws IOException {
        calls.add(List.copyOf(args));
        events.add(args.get(0));
        return new ProcessBuilder("/bin/sh", "-c", engine.get(args.get(0))).redirectErrorStream(true).redirectOutput(out).start();
    }

    @Override public byte[] schema() { return Examples.bytes("extension-v1.schema.json"); }
    @Override public Fit.Device device() { return phone; }
    @Override public Bundle.Images images() { return f -> null; }
    @Override public File work() { return new File(dir, "work/a"); }
    @Override public File guestRoot() { return new File(dir, "root"); }
    @Override public File guestHome() { return new File(dir, "home"); }
    @Override public String otherWork() { return other; }
    @Override public void writeOwnedFiles() { }
    @Override public boolean broken(String id) { return broken.contains(id); }
    @Override public Runnable awake() { awake++; return () -> awake--; }
    @Override public Runnable hold(Collection<String> ids) {
        Runnable up = services.apply(ids);
        events.add("hold " + String.join(" ", ids));
        return () -> { events.add("up"); up.run(); };
    }
}
