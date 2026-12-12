package io.github.gjaku1031.pocketop.extension;

import io.github.gjaku1031.pocketop.guest.TarBuilder;

import java.io.ByteArrayOutputStream;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

/** 우분투 없는 폰. 엔진 대신 명령마다 정해 둔 셸 글이 돈다 (진짜 엔진은 tools/rootfs/ext-engine-test.sh) */
public final class FakeExtensionPort implements Extensions.Port {
    public static final Origin FILE = Origin.FILE;
    private final File dir;
    final FitTest.Phone phone = new FitTest.Phone();
    /** 엔진의 명령 → 셸 글 */
    final Map<String, String> engine = new HashMap<>(Map.of(
            "check", "echo '{\"ok\": true, \"result\": {}}'",
            "install", "echo '{\"ok\": true, \"result\": {\"id\": \"x\"}}'",
            "recover", "echo '{\"ok\": true, \"result\": {\"recovered\": []}}'"));
    /** 부른 차례 */
    final List<List<String>> calls = Collections.synchronizedList(new ArrayList<>());
    String other;
    int awake;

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

    static Extensions.Archive archive(TarBuilder tar) {
        ByteArrayOutputStream gz = new ByteArrayOutputStream();
        try (GZIPOutputStream out = new GZIPOutputStream(gz)) { tar.stream().transferTo(out); } catch (IOException e) { throw new java.io.UncheckedIOException(e); }
        return () -> new ByteArrayInputStream(gz.toByteArray());
    }

    @Override public Process start(List<String> args, File out) throws IOException {
        calls.add(List.copyOf(args));
        return new ProcessBuilder("/bin/sh", "-c", engine.get(args.get(0))).redirectErrorStream(true).redirectOutput(out).start();
    }

    @Override public byte[] schema() { return Examples.bytes("extension-v1.schema.json"); }
    @Override public Fit.Device device() { return phone; }
    @Override public Bundle.Images images() { return f -> null; }
    @Override public File work() { return new File(dir, "work/a"); }
    @Override public File guestHome() { return new File(dir, "home"); }
    @Override public String otherWork() { return other; }
    @Override public void writeOwnedFiles() { }
    @Override public Runnable awake() { awake++; return () -> awake--; }
}
