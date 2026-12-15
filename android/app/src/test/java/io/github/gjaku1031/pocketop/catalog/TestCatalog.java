package io.github.gjaku1031.pocketop.catalog;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 시험의 목록: 지어낸 키로 서명해 올리고, 앱이 받는 길({@link Catalog#refresh}) 그대로 받는다. 다른 패키지의 시험도 쓴다 */
public final class TestCatalog {
    private final TestSigner ci;
    private final List<JSONObject> official = new ArrayList<>(), community = new ArrayList<>(), removed = new ArrayList<>();

    /** 목록 밖 저장소의 태그 → 커밋 */
    public final Map<String, String> tags = new java.util.HashMap<>();

    public TestCatalog() { this(new TestSigner(1)); }
    TestCatalog(TestSigner ci) { this.ci = ci; }

    /** 항목 하나. manifest 에서 id 와 판을 꺼낸다 */
    private static JSONObject item(Map<String, Object> manifest, String repository, String path, String commit, String sha256) throws JSONException {
        return new JSONObject().put("id", manifest.get("id")).put("version", manifest.get("version")).put("repository", repository).put("path", path)
                .put("commit", commit).put("sha256", sha256).put("tag", "v" + manifest.get("version")).put("manifest", new JSONObject(manifest));
    }

    public TestCatalog official(Map<String, Object> manifest, String repository, String path, String commit, String sha256) throws JSONException {
        official.add(item(manifest, repository, path, commit, sha256));
        return this;
    }

    /** 마지막에 더한 공식 확장을 가이드가 권하게 한다 */
    public TestCatalog recommended(String how) throws JSONException {
        official.get(official.size() - 1).put("recommended", how);
        return this;
    }

    /** 마지막에 더한 공식 확장을 이 확장에 든 것으로 한다 */
    public TestCatalog partOf(String id) throws JSONException {
        official.get(official.size() - 1).put("partOf", id);
        return this;
    }

    /** 마지막에 더한 공식 확장이 깔린 옛 확장을 이어받는다 (replaces, #216) */
    public TestCatalog replaces(String id, String repository) throws JSONException {
        org.json.JSONObject last = official.get(official.size() - 1);
        if (!last.has("replaces")) last.put("replaces", new org.json.JSONArray());
        last.getJSONArray("replaces").put(new JSONObject().put("id", id).put("repository", repository));
        return this;
    }

    /** 마지막에 더한 공식 확장을 부품으로 한다 */
    public TestCatalog component() throws JSONException {
        official.get(official.size() - 1).put("component", true);
        return this;
    }

    public TestCatalog community(Map<String, Object> manifest, String repository, String path, String commit, String sha256) throws JSONException {
        community.add(item(manifest, repository, path, commit, sha256));
        return this;
    }

    /** 목록을 거치지 않은 항목 하나 (받기만 보는 시험) */
    public static ExtensionEntry entry(boolean official, Map<String, Object> manifest, String repository, String path, String sha256) throws JSONException {
        return ExtensionEntry.parse(item(manifest, repository, path, "a".repeat(40), sha256), official);
    }

    private byte[] list(List<JSONObject> entries) throws JSONException {
        return new JSONObject().put("format", 1).put("extensions", new JSONArray(entries)).put("removed", new JSONArray(entries == official ? removed : List.of())).toString().getBytes(StandardCharsets.UTF_8);
    }

    /** 내린 확장 */
    public TestCatalog removed(String id, String repository, String why) throws JSONException {
        removed.add(new JSONObject().put("id", id).put("repository", repository).put("reason", new JSONObject().put("en", why)));
        return this;
    }

    /** 모두 내린다 */
    public TestCatalog clear() {
        official.clear();
        return this;
    }

    /** 저장소의 묶음을 준다 */
    public interface Archives { InputStream open(Repository r) throws java.io.IOException; }

    /** 앱이 아는 키가 keys 일 때의 목록. 부를 때마다 지금까지 더한 것을 올린 것이고, 서명은 늘 이 시험의 키로 한다 */
    public Catalog catalog(File cache, List<String> keys, Archives archives, java.util.function.LongSupplier now) {
        return new Catalog(source(archives), new CatalogCache(cache), keys, now);
    }

    /** 목록만 주는 서버의 것. offline 이면 답하지 않는다 */
    public Catalog catalog(File cache, java.util.function.BooleanSupplier offline) {
        CatalogSource up = source(r -> { throw new AssertionError("목록만 받아야 함"); });
        return new Catalog(new CatalogSource() {
            @Override public String head() throws java.io.IOException {
                if (offline.getAsBoolean()) throw new java.net.UnknownHostException("example.com");
                return up.head();
            }
            @Override public byte[] file(String commit, String name) throws java.io.IOException { return up.file(commit, name); }
            @Override public Map<String, String> tags(Repository r) throws java.io.IOException { return up.tags(r); }
            @Override public String tip(Repository r) throws java.io.IOException { return up.tip(r); }
            @Override public InputStream archive(Repository r, String commit) throws java.io.IOException { return up.archive(r, commit); }
        }, new CatalogCache(cache), List.of(key()), () -> 1);
    }

    /** 이 시험의 키로 서명한 것을 주는 서버 */
    CatalogSource source(Archives archives) {
        return new CatalogSource() {
            private int at = 100;
            @Override public String head() { return "c" + at++; }
            @Override public byte[] file(String commit, String name) {
                try {
                    byte[] index = list(official);
                    return name.equals(Catalog.INDEX) ? index : name.equals(Catalog.SIGNATURE) ? ci.index(index, at) : list(community);
                } catch (JSONException e) { throw new IllegalStateException(e); }
            }
            @Override public Map<String, String> tags(Repository r) { return tags; }
            @Override public String tip(Repository r) { return "f".repeat(40); }
            @Override public InputStream archive(Repository r, String commit) throws java.io.IOException { return archives.open(r); }
        };
    }

    public String key() { return ci.publicKey(); }

    /** 받아들인 목록 */
    public Catalog.View received(File cache, List<String> keys) throws JSONException {
        return catalog(cache, keys, r -> { throw new AssertionError("목록만 받아야 함"); }, () -> 1).refresh();
    }

    public Catalog.View received(File cache) throws JSONException { return received(cache, List.of(ci.publicKey())); }
}
