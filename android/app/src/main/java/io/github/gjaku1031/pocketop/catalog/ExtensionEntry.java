package io.github.gjaku1031.pocketop.catalog;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 목록의 확장 하나: 어느 저장소의 어느 커밋, 어느 폴더인지와 그 묶음 해시. 마켓이 묶음을 받기 전에 보일 수 있게 그 커밋의 manifest 도 든다
 * (CI 가 넣는다, docs/adr/0042). manifest 는 여기서 해석하지 않는다: 규격 검사와 회색 까닭은 설치 쪽이 정한다.
 */
public final class ExtensionEntry {
    /** 규격의 id 꼴 (extensions/schema 의 extensionId) */
    private static final Pattern ID = Pattern.compile("([a-z0-9]+(-[a-z0-9]+)*\\.)?[a-z][a-z0-9]*(-[a-z0-9]+)*");
    private static final Pattern COMMIT = Pattern.compile("[0-9a-f]{40}"), SHA256 = Pattern.compile("[0-9a-f]{64}");
    /** 저장소 맨 위("")이거나 세 단계 안의 폴더 (규격 2장) */
    private static final Pattern PATH = Pattern.compile("(?!(?:.*/)?\\.{1,2}(?:/|$))[A-Za-z0-9_.-]+(/[A-Za-z0-9_.-]+){0,2}");

    /** 이어받는 옛 확장 (공식 목록만 적을 수 있다, 규격 3.1 "id") */
    static final class Replaced {
        final String id;
        final Repository repository;
        Replaced(String id, Repository repository) { this.id = id; this.repository = repository; }
    }

    /** 설치 가이드가 권하는 꼴 (공식 목록만 적을 수 있다, 규격 2장 "목록") */
    public enum Recommended {
        /** 이 가운데 하나만 고르거나 고르지 않는다 */
        STARTER,
        /** 고른 채로 보인다 */
        CHECKED,
        /** 고르지 않은 채로 보인다 (받을 것이 큰 것) */
        UNCHECKED
    }

    public final String id;
    public final ExtVersion version;
    /** 공식 목록의 것인지. 아니면 "확인 안 됨" 이다 */
    public final boolean official;
    public final Repository repository;
    /** 저장소 안의 묶음 폴더. 맨 위면 "" */
    public final String path;
    public final String commit;
    /** 묶음 해시 (규격 2장) */
    public final String sha256;
    /** 커뮤니티: 그 커밋을 가리키던 태그. 공식은 null, {@link #untagged} 면 "" */
    public final String tag;
    /** 그 커밋의 extension.json. 고치지 않는다 */
    public final JSONObject manifest;
    final List<Replaced> replaces;
    /** 권하지 않으면 null. 앱이 모르는 값도 null 이다 */
    public final Recommended recommended;
    /** 이것을 품는 확장의 id (공식 목록만 적을 수 있다). 마켓은 그 확장의 상세에서 보인다. 없으면 null */
    public final String partOf;
    /** 사람이 골라 쓰는 것이 아니라 다른 확장이 쓰는 부품 (공식 목록만 적을 수 있다, #189) */
    public final boolean component;

    private ExtensionEntry(JSONObject o, boolean official) throws JSONException {
        this.official = official;
        id = match(ID, o.getString("id"), "id");
        version = ExtVersion.of(o.getString("version"));
        repository = Repository.of(o.getString("repository"));
        path = o.optString("path");
        commit = match(COMMIT, o.getString("commit"), "commit");
        sha256 = match(SHA256, o.getString("sha256"), "sha256");
        tag = official ? null : o.getString("tag");
        manifest = o.getJSONObject("manifest");
        if (id.length() > 80) throw new JSONException("id 가 너무 김");
        if (version == null) throw new JSONException("version 의 꼴이 아님");
        if (repository == null) throw new JSONException("repository 의 꼴이 아님");
        if (!path.isEmpty()) match(PATH, path, "path");
        if (!official && !repository.mayOwn(id)) throw new JSONException("id 의 앞부분이 저장소의 소유자가 아님");
        if (!id.equals(manifest.optString("id")) || !version.toString().equals(manifest.optString("version")))
            throw new JSONException("manifest 의 id·version 이 항목과 다름");
        List<Replaced> old = new ArrayList<>();
        JSONArray r = official ? o.optJSONArray("replaces") : null;
        for (int i = 0; r != null && i < r.length(); i++) {
            Repository from = Repository.of(r.getJSONObject(i).getString("repository"));
            if (from == null) throw new JSONException("replaces 의 repository 의 꼴이 아님");
            old.add(new Replaced(r.getJSONObject(i).getString("id"), from));
        }
        replaces = List.copyOf(old);
        recommended = !official ? null : switch (o.optString("recommended")) {
            case "starter" -> Recommended.STARTER;
            case "checked" -> Recommended.CHECKED;
            case "unchecked" -> Recommended.UNCHECKED;
            default -> null;
        };
        partOf = official && o.opt("partOf") instanceof String s ? s : null;
        component = official && Boolean.TRUE.equals(o.opt("component"));
    }

    /** @throws JSONException 빠지거나 꼴이 틀림. 글은 로그용이다 */
    static ExtensionEntry parse(JSONObject o, boolean official) throws JSONException {
        ExtensionEntry e = new ExtensionEntry(o, official);
        if (e.untagged()) throw new JSONException("tag 가 빔");
        return e;
    }

    /**
     * 개발자 옵션에서 주소로 더한 저장소의 확장 하나 (결정 92). 커뮤니티 목록의 항목과 같은 검사를 지나고, 같은 "확인 안 됨" 이다.
     *
     * @throws JSONException 빠지거나 꼴이 틀림. 글은 로그용이다
     */
    public static ExtensionEntry added(Repository from, String path, Catalog.Pin pin, String sha256, JSONObject manifest) throws JSONException {
        return new ExtensionEntry(new JSONObject().put("id", manifest.getString("id")).put("version", manifest.getString("version")).put("repository", from.toString())
                .put("path", path).put("commit", pin.commit()).put("sha256", sha256).put("tag", pin.tag() == null ? "" : pin.tag()).put("manifest", manifest), false);
    }

    /** 태그가 없는 저장소의 기본 브랜치 끝이다: 판 번호가 같아도 내용이 바뀌어 있을 수 있다 (규격 2장). 주소로 더한 것에만 있다 */
    public boolean untagged() { return !official && tag.isEmpty(); }

    private static String match(Pattern form, String value, String what) throws JSONException {
        if (!form.matcher(value).matches()) throw new JSONException(what + " 의 꼴이 아님");
        return value;
    }

    /** 깔린 (id, 저장소) 를 이 항목이 잇는지: 둘 다 같거나, 이어받는다고 적은 옛 것이거나. from 이 null 이면 id 만 본다 ({@link Catalog.View#standing}) */
    boolean continues(String oldId, Repository from) {
        if (id.equals(oldId) && (from == null || repository.equals(from))) return true;
        for (Replaced r : replaces) if (r.id.equals(oldId) && (from == null || r.repository.equals(from))) return true;
        return false;
    }

    /**
     * 깔린 다른 확장 (id, 저장소) 를 이 항목이 이어받는가 (replaces, 규격 3.1 "id"). 제 id 는 아니다. from 이 null 이면 id 만 본다:
     * 공식 목록에서 깐 것의 기록에는 저장소가 없고, 점 없는 id 는 공식 목록에만 있다
     */
    public boolean takesOver(String otherId, Repository from) {
        if (id.equals(otherId)) return false;
        for (Replaced r : replaces) if (r.id.equals(otherId) && (from == null || r.repository.equals(from))) return true;
        return false;
    }

    /** 받은 것이 이 항목의 묶음인가. 아니면 던진다: 이것을 지나지 않은 묶음은 이 항목의 것이라고(공식이라고) 하지 않는다 */
    public void confirmDigest(String digest) throws CatalogFailure {
        if (!sha256.equals(digest)) throw new CatalogFailure(CatalogFailure.Reason.MISMATCH, this + ": 묶음 해시 " + digest + ", 목록은 " + sha256);
    }

    /** 해시가 맞은 묶음의 manifest 가 이 항목의 확장과 판인가. 아니면 던진다 */
    public void confirmManifest(String manifestId, String manifestVersion) throws CatalogFailure {
        if (!id.equals(manifestId) || !version.toString().equals(manifestVersion))
            throw new CatalogFailure(CatalogFailure.Reason.MISMATCH, "extension.json 의 id·version 이 목록과 다름: " + manifestId + " " + manifestVersion + ", 목록은 " + this);
    }

    @Override public String toString() { return id + " " + version + (official ? "" : " (community)"); }
}
