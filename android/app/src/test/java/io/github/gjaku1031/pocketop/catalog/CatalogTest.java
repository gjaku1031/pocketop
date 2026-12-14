package io.github.gjaku1031.pocketop.catalog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** 목록 받기의 규칙 (#37): 확인되지 않은 공식 목록은 쓰지 않고 마지막 것을 지킨다 */
class CatalogTest {
    private static final String HOME = "https://github.com/example/pocketop", ALICE = "https://github.com/alice/pocketop-note";

    /** 올라와 있는 파일을 손으로 정하는 가짜 */
    private static final class FakeSource implements CatalogSource {
        String head = "c1";
        final Map<String, byte[]> files = new HashMap<>();
        final Map<String, String> tags = new HashMap<>();
        IOException broken, brokenCommunity;
        int downloads;

        @Override public String head() throws IOException {
            if (broken != null) throw broken;
            return head;
        }
        @Override public byte[] file(String commit, String name) throws IOException {
            downloads++;
            if (brokenCommunity != null && name.equals(Catalog.COMMUNITY)) throw brokenCommunity;
            return files.get(name);
        }
        @Override public Map<String, String> tags(Repository r) { return tags; }
        @Override public String tip(Repository r) { return "f".repeat(40); }
        @Override public InputStream archive(Repository r, String commit) { throw new AssertionError("목록만 받아야 함"); }

        void publish(String commit, byte[] index, byte[] signature, byte[] community) {
            head = commit;
            files.put(Catalog.INDEX, index);
            files.put(Catalog.SIGNATURE, signature);
            files.put(Catalog.COMMUNITY, community);
        }
    }

    @TempDir Path tmp;
    private final FakeSource source = new FakeSource();
    private final TestSigner ci = new TestSigner(1);
    private long now = 5_000;

    private Catalog open() { return new Catalog(source, new CatalogCache(cacheFile()), List.of(ci.publicKey()), () -> now); }
    private File cacheFile() { return tmp.resolve("catalog/lists").toFile(); }

    private static JSONObject entry(String id, String version, String repository) throws JSONException {
        return new JSONObject().put("id", id).put("version", version).put("repository", repository).put("path", "extensions/x")
                .put("commit", "a".repeat(40)).put("sha256", "b".repeat(64)).put("tag", "v" + version)
                .put("manifest", new JSONObject().put("id", id).put("version", version));
    }

    private static byte[] list(JSONObject... entries) throws JSONException { return utf8(new JSONObject().put("format", 1).put("extensions", new JSONArray(entries))); }

    private static byte[] utf8(JSONObject o) { return o.toString().getBytes(StandardCharsets.UTF_8); }

    private static String ids(List<ExtensionEntry> entries) { return entries.stream().map(e -> e.id + " " + e.version).collect(Collectors.joining(", ")); }

    private static void problem(CatalogFailure.Reason want, Catalog.View v) { assertEquals(want, assertInstanceOf(CatalogFailure.class, v.problem).reason); }

    private void publish(String commit, long signedAt, JSONObject... entries) throws JSONException {
        byte[] index = list(entries);
        source.publish(commit, index, ci.index(index, signedAt), list(entry("alice.note", "1.0.0", ALICE)));
    }

    @Test void 서명이_맞으면_받아들이고_다시_열어도_남아_있다() throws Exception {
        publish("c1", 100, entry("ssh", "1.0.0", HOME));
        Catalog.View v = open().refresh();
        assertNull(v.problem);
        assertEquals("ssh 1.0.0", ids(v.official()));
        assertEquals("alice.note 1.0.0", ids(v.community()));
        assertTrue(v.official().get(0).official);

        Catalog.View again = open().view();   // 망 없이 캐시만
        assertEquals("ssh 1.0.0", ids(again.official()));
        assertEquals("alice.note 1.0.0", ids(again.community()));
        assertEquals(5_000, again.checkedAt);
        assertEquals(100, again.signedAt);
    }

    /**
     * CI 가 올리는 그대로를 읽는지. test/resources/catalog 의 셋은 tools/ci/ext-index.py 가 시험용 저장소(ext-index-test.py)로 만들고
     * 진짜 minisign 이 한 번 쓰고 버린 키로 서명한 것이다. 목록의 꼴을 바꾸면 새로 만들어 넣는다.
     */
    @Test void CI_가_만든_목록을_읽는다() throws Exception {
        source.publish("c1", resource("index.json"), resource("index.json.minisig"), resource("community.json"));
        Catalog.View v = new Catalog(source, new CatalogCache(cacheFile()), List.of("RWS8046+Wi0Metj2etVMCahrsS9T7U89/BRO5aX7CJvVWPeBOx3Tb1Bk"), () -> now).refresh();
        assertNull(v.problem);
        assertEquals("alice.note 1.10.0", ids(v.official()));
        assertEquals(1797000000, v.signedAt);
        ExtensionEntry e = v.official().get(0);
        assertEquals("https://github.com/alice/note", e.repository.toString());
        assertEquals("x/note", e.path);
        assertEquals("MIT", e.manifest.getString("license"));
        assertEquals(Catalog.Standing.Kind.UPDATE, standing(v, "alice.memo", "1.0.0", "https://github.com/alice/memo", false));
        assertEquals("It sent keys away.", v.standing("bob.spy", ExtVersion.of("1.0.0"), Repository.of("https://github.com/bob/tools"), true).removed.reason.getString("en"));

        List<ExtensionEntry> community = ExtensionList.parse(resource("community.json"), false).extensions;
        assertEquals("alice.note 1.10.0", ids(community));
        assertEquals("v1.10.0", community.get(0).tag);
        assertEquals(e.sha256, community.get(0).sha256);
    }

    private static byte[] resource(String name) throws IOException {
        try (InputStream in = CatalogTest.class.getResourceAsStream("/catalog/" + name)) { return in.readAllBytes(); }
    }

    /** 완료 조건 1 */
    @Test void 서명이_틀린_목록은_거부하고_캐시를_쓴다() throws Exception {
        publish("c1", 100, entry("ssh", "1.0.0", HOME));
        open().refresh();

        byte[] evil = list(entry("ssh", "9.9.9", "https://github.com/mallory/evil"));
        source.publish("c2", evil, new TestSigner(2).index(evil, 200), null);   // 남의 키
        now = 9_000;
        Catalog c = open();
        Catalog.View v = c.refresh();
        problem(CatalogFailure.Reason.SIGNATURE, v);
        assertEquals("ssh 1.0.0", ids(v.official()));
        assertEquals(5_000, v.checkedAt);

        source.publish("c3", evil, ci.index(list(), 200), null);   // 우리 키지만 다른 내용의 서명
        v = c.refresh();
        problem(CatalogFailure.Reason.SIGNATURE, v);
        assertEquals("ssh 1.0.0", ids(v.official()));

        source.publish("c4", evil, null, null);   // 서명 파일이 없음
        v = c.refresh();
        problem(CatalogFailure.Reason.SIGNATURE, v);
        assertEquals("ssh 1.0.0", ids(v.official()));
        assertEquals("ssh 1.0.0", ids(open().view().official()));   // 거부한 것이 캐시에 남지 않는다
    }

    @Test void 거부한_커밋은_다음에_다시_받아_본다() throws Exception {
        byte[] index = list(entry("ssh", "1.0.0", HOME));
        source.publish("c1", index, new TestSigner(2).index(index, 1), null);
        Catalog c = open();
        problem(CatalogFailure.Reason.SIGNATURE, c.refresh());
        source.publish("c1", index, ci.index(index, 1), null);
        assertEquals("ssh 1.0.0", ids(c.refresh().official()));
    }

    @Test void 같은_커밋이면_다시_받지_않는다() throws Exception {
        publish("c1", 100, entry("ssh", "1.0.0", HOME));
        Catalog c = open();
        c.refresh();
        int before = source.downloads;
        now = 8_000;
        assertEquals(8_000, c.refresh().checkedAt);
        assertEquals(before, source.downloads);
    }

    @Test void 서명이_맞아도_옛_목록이면_거부한다() throws Exception {
        publish("c2", 200, entry("ssh", "2.0.0", HOME));
        Catalog c = open();
        c.refresh();
        publish("c1", 100, entry("ssh", "1.0.0", HOME));
        Catalog.View v = c.refresh();
        problem(CatalogFailure.Reason.ROLLED_BACK, v);
        assertEquals("ssh 2.0.0", ids(v.official()));
    }

    @Test void 우리_키로_서명했어도_다른_파일의_서명이면_거부한다() throws Exception {
        byte[] index = list(entry("ssh", "1.0.0", HOME));
        source.publish("c1", index, ci.sign(index, "timestamp:100\tfile:community.json"), null);
        Catalog.View v = open().refresh();
        problem(CatalogFailure.Reason.SIGNATURE, v);
        assertNull(v.official);
    }

    @Test void 앱에_키가_없으면_공식_목록을_받지_않는다() throws Exception {
        publish("c1", 100, entry("ssh", "1.0.0", HOME));
        Catalog.View v = new Catalog(source, new CatalogCache(cacheFile()), List.of(), () -> now).refresh();
        problem(CatalogFailure.Reason.SIGNATURE, v);
        assertTrue(v.official().isEmpty());
        assertEquals("alice.note 1.0.0", ids(v.community()));   // 커뮤니티는 서명과 상관없다
    }

    @Test void 망이_없으면_마지막_목록과_그_까닭을_준다() throws Exception {
        publish("c1", 100, entry("ssh", "1.0.0", HOME));
        open().refresh();
        source.broken = new UnknownHostException("api.example.com");
        Catalog.View v = open().refresh();
        assertSame(source.broken, v.problem);
        assertEquals("ssh 1.0.0", ids(v.official()));
    }

    @Test void 커뮤니티_목록을_받지_못해도_공식_목록은_새것을_쓴다() throws Exception {
        publish("c1", 100, entry("ssh", "1.0.0", HOME));
        Catalog c = open();
        c.refresh();
        publish("c2", 200, entry("ssh", "2.0.0", HOME));
        source.brokenCommunity = new CatalogFailure(CatalogFailure.Reason.SERVER, "너무 큰 답");
        Catalog.View v = c.refresh();
        assertSame(source.brokenCommunity, v.problem);
        assertEquals("ssh 2.0.0", ids(v.official()));
        assertEquals("alice.note 1.0.0", ids(v.community()));   // 마지막으로 받은 것
        assertEquals("ssh 2.0.0", ids(open().view().official()));

        source.brokenCommunity = null;   // 다 받지 못한 커밋이라 다음에 다시 받는다
        assertNull(c.refresh().problem);
    }

    @Test void 캐시_파일이_바뀌었으면_쓰지_않는다() throws Exception {
        publish("c1", 100, entry("ssh", "1.0.0", HOME));
        open().refresh();
        byte[] b = Files.readAllBytes(cacheFile().toPath());
        String s = new String(b, StandardCharsets.ISO_8859_1).replace("1.0.0", "6.6.6");
        Files.write(cacheFile().toPath(), s.getBytes(StandardCharsets.ISO_8859_1));
        Catalog c = open();
        assertNull(c.view().official);
        assertEquals("ssh 1.0.0", ids(c.refresh().official()));   // 커밋이 같아도 다시 받는다

        Files.write(cacheFile().toPath(), new byte[]{1, 2, 3});
        assertNull(open().view().official);
    }

    @Test void 모르는_꼴의_목록이면_마지막_것을_지킨다() throws Exception {
        publish("c1", 100, entry("ssh", "1.0.0", HOME));
        Catalog c = open();
        c.refresh();
        byte[] future = utf8(new JSONObject().put("format", 2).put("extensions", new JSONArray()));
        source.publish("c2", future, ci.index(future, 200), null);
        Catalog.View v = c.refresh();
        problem(CatalogFailure.Reason.FORMAT, v);
        assertEquals("ssh 1.0.0", ids(v.official()));
    }

    @Test void 읽지_못하는_항목만_뺀다() throws Exception {
        publish("c1", 100, entry("ssh", "1.0.0", HOME), entry("bad", "1.0", HOME), entry("up", "1.0.0", HOME).put("path", "../x"),
                entry("short", "1.0.0", HOME).put("commit", "abc"), entry("ssh", "2.0.0", HOME),
                entry("liar", "1.0.0", HOME).put("manifest", new JSONObject().put("id", "liar").put("version", "2.0.0")), entry("vnc", "1.0.0", HOME));
        assertEquals("ssh 1.0.0, vnc 1.0.0", ids(open().refresh().official()));
    }

    @Test void 커뮤니티가_공식이나_남을_사칭하면_뺀다() throws Exception {
        byte[] index = list(entry("ssh", "1.0.0", HOME));
        source.publish("c1", index, ci.index(index, 1), list(entry("ssh", "9.0.0", ALICE), entry("bob.note", "1.0.0", ALICE), entry("alice.note", "1.0.0", ALICE)));
        assertEquals("alice.note 1.0.0", ids(open().refresh().community()));
    }

    /** 누구나 오르는 목록이 처음 쓰는 사람의 가이드에 끼어들지 못하게 */
    @Test void 추천은_공식_목록의_것만_듣고_모르는_값은_없는_것이다() throws Exception {
        byte[] index = list(entry("mac", "1.0.0", HOME).put("recommended", "starter"), entry("ssh", "1.0.0", HOME).put("recommended", "checked"),
                entry("office", "1.0.0", HOME).put("recommended", "unchecked"), entry("later", "1.0.0", HOME).put("recommended", "someday"), entry("plain", "1.0.0", HOME));
        source.publish("c1", index, ci.index(index, 100), list(entry("alice.note", "1.0.0", ALICE).put("recommended", "checked")));
        Catalog.View v = open().refresh();
        assertEquals(java.util.Arrays.asList(ExtensionEntry.Recommended.STARTER, ExtensionEntry.Recommended.CHECKED, ExtensionEntry.Recommended.UNCHECKED, null, null),
                v.official().stream().map(e -> e.recommended).collect(Collectors.toList()));
        assertNull(v.community().get(0).recommended);
    }

    /** 커뮤니티 확장이 제 글로 남의 확장을 마켓에서 숨기지 못하게 (#181) */
    @Test void 다른_확장에_든_것이라는_말은_공식_목록의_것만_듣는다() throws Exception {
        byte[] index = list(entry("ssh", "1.0.0", HOME).put("partOf", "pack"), entry("pack", "1.0.0", HOME), entry("odd", "1.0.0", HOME).put("partOf", 7).put("component", "yes"), entry("wine", "1.0.0", HOME).put("component", true));
        source.publish("c1", index, ci.index(index, 100), list(entry("alice.note", "1.0.0", ALICE).put("partOf", "pack").put("component", true)));
        Catalog.View v = open().refresh();
        assertEquals(java.util.Arrays.asList("pack", null, null, null), v.official().stream().map(e -> e.partOf).collect(Collectors.toList()));
        assertNull(v.community().get(0).partOf);
        assertEquals(List.of(false, false, false, true), v.official().stream().map(e -> e.component).collect(Collectors.toList()));
        assertFalse(v.community().get(0).component);
    }

    @Test void 주소로_더한_저장소는_가장_높은_태그를_보고_없으면_기본_브랜치의_끝이다() throws Exception {
        Repository alice = Repository.of(ALICE);
        source.tags.putAll(Map.of("v1.9.0", "1", "v1.10.0", "2", "1.10.0", "3", "v2.0.0-beta", "4", "nightly", "5", "release-9.0.0", "6"));
        assertEquals(new Catalog.Pin("2", "v1.10.0"), open().pin(alice));
        source.tags.keySet().removeIf(t -> !t.equals("nightly"));
        assertEquals(new Catalog.Pin("f".repeat(40), null), open().pin(alice));
    }

    @Test void 주소로_더한_것은_색인의_같은_것을_가리지만_공식과_내린_것은_못_가린다() throws Exception {
        byte[] index = utf8(new JSONObject().put("format", 1).put("extensions", new JSONArray().put(entry("alice.star", "1.0.0", ALICE)))
                .put("removed", new JSONArray().put(new JSONObject().put("id", "alice.spy").put("repository", ALICE).put("reason", new JSONObject().put("en", "Bad.")))));
        source.publish("c1", index, ci.index(index, 100), list(entry("alice.note", "1.0.0", ALICE), entry("bob.x", "1.0.0", "https://github.com/bob/x")));
        Catalog c = open();
        c.refresh();
        List<ExtensionEntry> found = new java.util.ArrayList<>();
        for (String id : List.of("alice.note", "alice.star", "alice.spy"))
            found.add(ExtensionEntry.added(Repository.of(ALICE), "", new Catalog.Pin("d".repeat(40), null), "e".repeat(64), new JSONObject().put("id", id).put("version", "2.0.0")));
        assertEquals("alice.note 2.0.0, bob.x 1.0.0", ids(c.add(Repository.of(ALICE), found).community()));
        assertEquals("alice.note 2.0.0, bob.x 1.0.0", ids(c.refresh().community()), "목록을 새로 받아도 남는다");
        assertFalse(c.view().community().get(0).official);
        assertEquals("alice.note 1.0.0, bob.x 1.0.0", ids(c.add(Repository.of(ALICE), List.of()).community()), "그 저장소를 다시 보면 갈아 끼운다");
        assertEquals("alice.note 1.0.0, bob.x 1.0.0", ids(open().view().community()), "캐시에는 담기지 않는다");
    }

    /** 태그 없는 것은 같은 판 번호로 바뀌어도 되는 것이라, 목록이 그런 척하지 못해야 한다 */
    @Test void 커뮤니티_목록의_빈_태그는_받지_않는다() throws Exception {
        byte[] index = list();
        source.publish("c1", index, ci.index(index, 100), list(entry("alice.note", "1.0.0", ALICE).put("tag", "")));
        assertEquals(List.of(), open().refresh().community());
    }

    @Test void 사람이_넣은_주소는_꼬리를_봐준다() {
        for (String s : List.of("https://github.com/alice/note", " github.com/alice/note/ ", "https://www.GitHub.com/alice/note.git"))
            assertEquals("https://github.com/alice/note", String.valueOf(Repository.typed(s)), s);
        for (String s : List.of("", "alice/note", "http://github.com/alice/note", "https://example.com/alice/note", "https://github.com/alice", "https://github.com/alice/note/tree/main/x", "https://github.com/alice/.."))
            assertNull(Repository.typed(s), s);
    }

    @Test void 공식으로_오른_것과_내린_것은_커뮤니티에서_뺀다() throws Exception {
        byte[] index = utf8(new JSONObject().put("format", 1).put("extensions", new JSONArray().put(entry("alice.note", "1.0.0", ALICE)))
                .put("removed", new JSONArray().put(gone("alice.bad", ALICE))));
        source.publish("c1", index, ci.index(index, 1), list(entry("alice.note", "1.0.0", ALICE), entry("alice.bad", "3.0.0", ALICE), entry("alice.ok", "1.0.0", ALICE)));
        assertEquals("alice.ok 1.0.0", ids(open().refresh().community()));
    }

    private static JSONObject gone(String id, String repository) throws JSONException {
        return new JSONObject().put("id", id).put("repository", repository).put("date", "2026-12-13").put("reason", new JSONObject().put("en", "It sent keys away."));
    }

    private static Catalog.Standing.Kind standing(Catalog.View v, String id, String version, String repository, boolean official) {
        return v.standing(id, ExtVersion.of(version), Repository.of(repository), official).kind;
    }

    @Test void 깔린_확장을_목록에_견준다() throws Exception {
        byte[] index = utf8(new JSONObject().put("format", 1)
                .put("extensions", new JSONArray().put(entry("ssh", "1.10.0", HOME))
                        .put(entry("note", "1.0.0", HOME).put("replaces", new JSONArray().put(new JSONObject().put("id", "alice.note").put("repository", ALICE)))))
                .put("removed", new JSONArray().put(gone("spy", HOME))));
        source.publish("c1", index, ci.index(index, 1), list(entry("alice.todo", "2.0.0", ALICE)));
        Catalog.View v = open().refresh();
        assertEquals(Catalog.Standing.Kind.UPDATE, standing(v, "ssh", "1.9.0", HOME, true));
        assertEquals(Catalog.Standing.Kind.UPDATE, standing(v, "ssh", "1.9.0", "https://github.com/Example/Pocketop", true));   // 대소문자는 같은 저장소
        assertEquals(Catalog.Standing.Kind.CURRENT, standing(v, "ssh", "1.10.0", HOME, true));
        assertEquals(Catalog.Standing.Kind.CURRENT, standing(v, "ssh", "2.0.0", HOME, true));   // 낮은 판으로 가지 않는다
        assertEquals(Catalog.Standing.Kind.CURRENT, standing(v, "ssh", "1.0.0", "https://github.com/mallory/ssh", false));   // id 만 같은 남의 것
        assertEquals(Catalog.Standing.Kind.REMOVED, standing(v, "spy", "1.0.0", HOME, true));
        assertEquals(Catalog.Standing.Kind.UPDATE, standing(v, "alice.todo", "1.0.0", ALICE, false));
        assertEquals(Catalog.Standing.Kind.CURRENT, standing(v, "alice.todo", "1.0.0", ALICE, true));   // 공식에서 깐 것은 커뮤니티로 잇지 않는다
        // 커뮤니티에서 공식으로: 같은 판이어도 새 이름으로 잇는다
        Catalog.Standing up = v.standing("alice.note", ExtVersion.of("1.0.0"), Repository.of(ALICE), false);
        assertEquals("note", up.next.id);
    }
}
