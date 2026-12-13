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
    private final TestSigner ci = new TestSigner(1);
    private final List<JSONObject> official = new ArrayList<>(), community = new ArrayList<>();

    /** 항목 하나. manifest 에서 id 와 판을 꺼낸다 */
    private static JSONObject item(Map<String, Object> manifest, String repository, String path, String commit, String sha256) throws JSONException {
        return new JSONObject().put("id", manifest.get("id")).put("version", manifest.get("version")).put("repository", repository).put("path", path)
                .put("commit", commit).put("sha256", sha256).put("tag", "v" + manifest.get("version")).put("manifest", new JSONObject(manifest));
    }

    public TestCatalog official(Map<String, Object> manifest, String repository, String path, String commit, String sha256) throws JSONException {
        official.add(item(manifest, repository, path, commit, sha256));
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

    private static byte[] list(List<JSONObject> entries) throws JSONException {
        return new JSONObject().put("format", 1).put("extensions", new JSONArray(entries)).toString().getBytes(StandardCharsets.UTF_8);
    }

    /** 앱이 아는 키가 keys 일 때 받아들인 목록. 서명은 늘 이 시험의 키로 한다 */
    public Catalog.View received(File cache, List<String> keys) throws JSONException {
        byte[] index = list(official), signature = ci.index(index, 100), others = list(community);
        return new Catalog(new CatalogSource() {
            @Override public String head() { return "c1"; }
            @Override public byte[] file(String commit, String name) { return name.equals(Catalog.INDEX) ? index : name.equals(Catalog.SIGNATURE) ? signature : others; }
            @Override public InputStream archive(Repository r, String commit) { throw new AssertionError("목록만 받아야 함"); }
        }, new CatalogCache(cache), keys, () -> 1).refresh();
    }

    public Catalog.View received(File cache) throws JSONException { return received(cache, List.of(ci.publicKey())); }
}
