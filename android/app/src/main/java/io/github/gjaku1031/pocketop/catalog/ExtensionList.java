package io.github.gjaku1031.pocketop.catalog;

import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 목록 하나 (index.json 또는 community.json). 꼴은 extensions/schema/index-v1.schema.json 에 항목마다 manifest 가 더 있는 것이다
 * (커뮤니티에는 tag 도, 규격 2장 "목록"). 검사는 CI 가 이미 했다 (tools/ci/ext-index.py).
 * 읽지 못하는 항목 하나 때문에 마켓이 비지 않게 그 항목만 뺀다. 맨 위의 꼴({@code format})이 이 앱이 아는 것이 아니면 통째로 거절한다.
 */
public final class ExtensionList {
    private static final int FORMAT = 1;

    /** 내린 확장 (결정 34). 깐 사람에게 경고를 보이고 새로 깔 수 없다. 지우지는 않는다 */
    public static final class Removed {
        public final String id;
        public final Repository repository;
        /** 여러 언어의 까닭 {@code {"en": …}} */
        public final JSONObject reason;

        Removed(JSONObject o) throws JSONException {
            id = o.getString("id");
            repository = Repository.of(o.getString("repository"));
            reason = o.getJSONObject("reason");
            if (repository == null) throw new JSONException("repository 의 꼴이 아님");
        }
    }

    public final List<ExtensionEntry> extensions;
    public final List<Removed> removed;

    private ExtensionList(List<ExtensionEntry> extensions, List<Removed> removed) {
        this.extensions = List.copyOf(extensions);
        this.removed = List.copyOf(removed);
    }

    static ExtensionList parse(byte[] json, boolean official) throws CatalogFailure {
        try {
            JSONObject o = new JSONObject(new String(json, StandardCharsets.UTF_8));
            int format = o.getInt("format");
            if (format != FORMAT) throw new CatalogFailure(CatalogFailure.Reason.FORMAT, "목록의 format " + format);
            List<ExtensionEntry> entries = new ArrayList<>();
            Set<String> ids = new HashSet<>();
            JSONArray a = o.getJSONArray("extensions");
            for (int i = 0; i < a.length(); i++) {
                try {
                    ExtensionEntry e = ExtensionEntry.parse(a.getJSONObject(i), official);
                    if (ids.add(e.id)) entries.add(e);
                    else Log.w(Catalog.TAG, "목록에 같은 id 가 두 번이라 뒤의 것을 뺌: " + e.id);
                } catch (JSONException e) {
                    Log.w(Catalog.TAG, "목록의 " + i + " 번째 항목을 읽지 못해 뺌", e);
                }
            }
            List<Removed> gone = new ArrayList<>();
            JSONArray r = official ? o.optJSONArray("removed") : null;
            for (int i = 0; r != null && i < r.length(); i++) {
                try {
                    gone.add(new Removed(r.getJSONObject(i)));
                } catch (JSONException e) {
                    Log.w(Catalog.TAG, "내린 확장의 " + i + " 번째 항목을 읽지 못함", e);
                }
            }
            return new ExtensionList(entries, gone);
        } catch (JSONException e) {
            throw new CatalogFailure(CatalogFailure.Reason.FORMAT, "목록이 JSON 이 아니거나 꼴이 다름", e);
        }
    }

    ExtensionEntry find(String id) {
        for (ExtensionEntry e : extensions) if (e.id.equals(id)) return e;
        return null;
    }

    /** @param repository null 이면 저장소를 가리지 않는다 ({@link Catalog.View#standing}) */
    Removed removed(String id, Repository repository) {
        for (Removed r : removed) if (r.id.equals(id) && (repository == null || r.repository.equals(repository))) return r;
        return null;
    }
}
