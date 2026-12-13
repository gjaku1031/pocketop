package io.github.gjaku1031.pocketop.extension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import java.math.BigInteger;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/** 검사 도구(tools/ci/ext-manifest-check.py --selftest)와 같은 예제로 같은 답을 내는지 (규격 9장) */
class ManifestReaderTest {
    private final ManifestReader reader = Examples.reader();

    @TestFactory Stream<DynamicTest> 맞는_예제는_통과한다() {
        Map<String, Map<String, Object>> all = Examples.all();
        assertEquals(7, all.size());
        return all.entrySet().stream().map(e -> DynamicTest.dynamicTest(e.getKey(), () -> {
            assertEquals(e.getValue().get("id"), reader.head(e.getValue()).id());
            assertEquals(e.getValue(), reader.full(e.getValue()).json());
        }));
    }

    @TestFactory Stream<DynamicTest> 틀린_예제는_그_규칙에_그_자리에서만_걸린다() {
        List<Map<String, Object>> cases = Manifest.maps(Examples.object("all", Examples.json("examples/invalid.json")), "all");
        assertTrue(cases.size() >= 90, "틀린 예제가 줄었다: " + cases.size());
        return cases.stream().map(c -> DynamicTest.dynamicTest((String) c.get("name"), () -> {
            Map<String, Object> doc = Examples.one((String) c.get("base"));
            Manifest.map(c.get("set")).forEach((at, v) -> Examples.set(doc, at, v));
            for (String at : Manifest.strings(c, "remove")) Examples.remove(doc, at);
            List<Problem> problems = assertThrows(BadManifestException.class, () -> reader.full(doc)).problems;
            String at = (String) c.get("at"), below = at.equals("/") ? "/" : at + "/";
            assertTrue(problems.stream().anyMatch(p -> p.rule().equals(c.get("rule")) && (p.at().equals(at) || p.at().startsWith(below))), problems.toString());
            assertTrue(problems.stream().allMatch(p -> p.rule().equals(c.get("rule"))), problems.toString());
        }));
    }

    /** 지운 확장의 코드가 계속 도는 길이 되는 자리 (ADR-0057). 확인창이 자동 실행이라 보이는 자리에 하나를 더하면 여기서 걸려 검사 도구도 같이 고치게 된다 */
    @Test void 저절로_도는_자리와_위험한_자리에는_지워도_남는_파일을_둘_수_없다() {
        List<String> never = new ArrayList<>();
        for (Object p : (List<?>) Examples.json("examples/keep-never.json")) never.add((String) p);
        for (String path : never) for (String file : List.of(path, path + "/one")) {
            Map<String, Object> json = Examples.set(Examples.remove(Examples.one("ssh"), "/data"), "/permissions/files", List.of(Examples.object("path", file, "mode", "keep")));
            assertEquals(List.of("keep-place"), assertThrows(BadManifestException.class, () -> reader.full(json), file).problems.stream().map(Problem::rule).toList(), file);
        }
        assertEquals(new java.util.TreeSet<>(never), new java.util.TreeSet<>(ManifestRules.keepNever()));
        for (String fine : List.of("~/.local/bin/herdr", "~/.config/herdr/config.toml", "~/.sshx", "~/.config/autostarted"))
            assertFalse(ManifestRules.neverKeeps(fine), fine);
    }

    @Test void 판을_가르는_항목만_먼저_읽는다() throws Exception {
        Map<String, Object> future = Examples.object("apiVersion", 7L, "id", "ssh", "name", Examples.object("en", "Machines"), "version", "9.0.0",
                "minAppVersion", "4.2.0", "permissions", "꼴이 바뀐 항목", "새 항목", List.of());
        ManifestReader.Head h = reader.head(future);
        assertEquals(BigInteger.valueOf(7), h.apiVersion());
        assertEquals("4.2.0", h.minAppVersion());
        assertThrows(BadManifestException.class, () -> reader.full(future));
        for (String k : List.of("apiVersion", "id", "name", "version", "minAppVersion")) {
            Map<String, Object> broken = Examples.one("ssh");
            broken.remove(k);
            assertThrows(BadManifestException.class, () -> reader.head(broken), k);
        }
        for (Object json : new Object[] {null, "글", List.of(), 1L}) assertThrows(BadManifestException.class, () -> reader.head(json));
        assertThrows(BadManifestException.class, () -> reader.head(Examples.set(Examples.one("ssh"), "/apiVersion", 1.0)));
    }

    /** 검사기가 모르는 규칙을 스키마에 더하면 조용히 지나가지 않는다 */
    @Test void 스키마의_모르는_키워드는_읽을_때_실패한다() {
        for (Map<String, Object> bad : List.of(Examples.object("minContains", 1L), Examples.object("properties", Examples.object("a", Examples.object("format", "uri"))),
                Examples.object("type", "null")))
            assertThrows(IllegalArgumentException.class, () -> new ManifestSchema(bad), bad.toString());
    }

    /** 상한 안의 256 KiB 로 검사를 오래 붙들 수 없다 */
    @Test void 일부러_부풀린_manifest_도_바로_거절한다() {
        List<Object> many = new ArrayList<>();
        for (int i = 0; i < 60_000; i++) many.add("a" + i);
        for (String at : List.of("/permissions/apt", "/conflicts", "/data", "/tiles"))
            assertTimeoutRejected(Examples.set(Examples.one("ssh"), at, many));
        assertTimeoutRejected(Examples.set(Examples.one("ssh"), "/id", "a-".repeat(120_000)));
        assertTimeoutRejected(Examples.set(Examples.one("ssh"), "/license", "a ".repeat(120_000)));
        assertTimeoutRejected(Examples.set(Examples.one("ssh"), "/permissions/files/0/path", "/a".repeat(120_000)));
    }

    private void assertTimeoutRejected(Map<String, Object> doc) {
        org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(Duration.ofSeconds(5), () -> { assertThrows(BadManifestException.class, () -> reader.full(doc)); });
    }

    @Test void 판_범위의_뜻은_표와_같다() {
        ManifestSchema schema = new ManifestSchema(Examples.json("extension-v1.schema.json"));
        for (Map<String, Object> row : Manifest.maps(Examples.object("all", Examples.json("examples/ranges.json")), "all")) {
            String range = (String) row.get("range");
            assertEquals(List.of(), schema.checkField("depends", Examples.array(Examples.object("id", "x2", "version", range))));
            for (String v : Manifest.strings(row, "yes")) assertTrue(Versions.satisfies(v, range), v + " 은(는) " + range);
            for (String v : Manifest.strings(row, "no")) assertFalse(Versions.satisfies(v, range), v + " 은(는) " + range + " 밖");
        }
        assertTrue(Versions.compare("1.10.0", "1.9.9") > 0);
        assertEquals(0, Versions.compare("1.2.3", "1.2.3"));
        assertTrue(Versions.compare("1.0.0", "99999999999999999999.0.0") < 0);
    }
}
