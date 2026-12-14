package io.github.gjaku1031.pocketop.extension;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

/** 규격의 스키마와 예제 (extensions/schema). 검사 도구(tools/ci/ext-manifest-check.py --selftest)와 같은 파일을 읽는다 */
final class Examples {
    private static final Path DIR = Path.of("../../extensions/schema");

    private Examples() { }

    static byte[] bytes(String file) {
        try { return Files.readAllBytes(DIR.resolve(file)); } catch (IOException e) { throw new UncheckedIOException(e); }
    }

    static Object json(String file) {
        try { return StrictJson.parse(bytes(file)); } catch (BadManifestException e) { throw new UncheckedIOException(e); }
    }

    static ManifestReader reader() {
        try { return new ManifestReader(bytes("extension-v1.schema.json")); } catch (BadManifestException e) { throw new UncheckedIOException(e); }
    }

    /** 이름 → manifest (새로 읽은 것이라 고쳐도 된다) */
    static Map<String, Map<String, Object>> all() {
        Map<String, Map<String, Object>> out = new TreeMap<>();
        try (Stream<Path> dirs = Files.list(DIR.resolve("examples"))) {
            for (Path d : dirs.filter(Files::isDirectory).toList()) out.put(d.getFileName().toString(), Manifest.map(json("examples/" + d.getFileName() + "/extension.json")));
        } catch (IOException e) { throw new UncheckedIOException(e); }
        return out;
    }

    static Map<String, Object> one(String name) { return all().get(name); }

    /** 모니터 검색창을 청하는 확장 */
    static Map<String, Object> searchBox() { return set(one("widgets"), "/settings", array(object("id", "s", "type", "builtin", "builtin", "search-box"))); }

    /** 통과하는 manifest 로 만든다 */
    static Manifest manifest(Map<String, Object> json) {
        try { return reader().full(json); } catch (BadManifestException e) { throw new UncheckedIOException(e); }
    }

    /** JSON 포인터의 자리에 값을 넣는다 ("-" 는 배열의 끝) */
    static Map<String, Object> set(Map<String, Object> doc, String pointer, Object value) {
        String last = pointer.substring(pointer.lastIndexOf('/') + 1).replace("~1", "/").replace("~0", "~");
        Object parent = parent(doc, pointer);
        if (parent instanceof List<?>) {
            @SuppressWarnings("unchecked") List<Object> l = (List<Object>) parent;
            if (last.equals("-")) l.add(value); else l.set(Integer.parseInt(last), value);
        } else Manifest.map(parent).put(last, value);
        return doc;
    }

    static Map<String, Object> remove(Map<String, Object> doc, String pointer) {
        String last = pointer.substring(pointer.lastIndexOf('/') + 1).replace("~1", "/").replace("~0", "~");
        Object parent = parent(doc, pointer);
        if (parent instanceof List<?> l) l.remove(Integer.parseInt(last)); else Manifest.map(parent).remove(last);
        return doc;
    }

    private static Object parent(Object doc, String pointer) {
        String[] parts = pointer.split("/");
        Object node = doc;
        for (int i = 1; i < parts.length - 1; i++) {
            String p = parts[i].replace("~1", "/").replace("~0", "~");
            node = node instanceof List<?> l ? l.get(Integer.parseInt(p)) : Manifest.map(node).get(p);
        }
        return node;
    }

    /** 고쳐도 되는 객체와 배열 */
    static Map<String, Object> object(Object... keysAndValues) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) m.put((String) keysAndValues[i], keysAndValues[i + 1]);
        return m;
    }

    static List<Object> array(Object... values) { return new ArrayList<>(List.of(values)); }
}
