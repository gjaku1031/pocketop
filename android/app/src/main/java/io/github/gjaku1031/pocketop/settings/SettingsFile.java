package io.github.gjaku1031.pocketop.settings;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.text.Texts;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * 설정 내보내기·가져오기 파일. 폰을 바꾸거나 다시 깔 때 설정 화면의 값을 옮긴다.
 * 담는 것: Pocketop 설정({@code pocketop}: 화면·테마·…)과 문라이트({@code moonlight}: 화질·페어링한 PC 기록).
 * 담지 않는 것: 업데이트 토큰(비밀, 따로 암호화 저장 — ADR-0013), ssh 키·known_hosts(게스트 ~/.ssh, Pocketop 백업에 든다),
 * 문라이트 기기 키(파일)와 기기 ID(uniqueId) — 다른 폰에서는 페어링한 PC 기록이 와도 PC 에서 다시 페어링해야 한다.
 * 안드로이드 API 를 쓰지 않는다: 값은 SharedPreferences.getAll() 의 모양 그대로 받는다 (SettingsFileTest).
 */
public final class SettingsFile {
    public static final String FORMAT = "pocketop-settings";
    public static final int VERSION = 1;
    /** 옮기는 저장소 이름 (SharedPreferences) */
    public static final List<String> STORES = Collections.unmodifiableList(Arrays.asList("pocketop", "moonlight"));

    /**
     * 기기에 묶인 값 (옮기지 않는다): 문라이트 기기 ID, 개발자 옵션(파일로 켜면 본인 확인을 건너뛴다),
     * 폰 화면의 색과 글꼴, 폰 화면의 배경(그림 파일이 이 기기에 있다),
     * 즐겨찾기(명령이 들었다), 홈 타일의 아이콘 이미지(그림 파일이 이 기기에 있다)
     */
    static final Set<String> DEVICE_ONLY = Set.of("moonlight/uniqueId", "pocketop/" + PocketopSettings.DEVELOPER,
            "pocketop/" + PocketopSettings.PHONE_COLORS, "pocketop/" + PocketopSettings.PHONE_FONT, "pocketop/" + PocketopSettings.PHONE_WALLPAPER,
            "pocketop/" + PocketopSettings.FAVOURITES,
            "pocketop/" + PocketopSettings.TILE_ICONS);

    /**
     * 기기에 묶인 값인지: 내보내지 않고, 가져올 때 지우지도 않는다.
     *
     * @param store 저장소 이름 ("pocketop"·"moonlight")
     * @param key   키
     * @return {@link #DEVICE_ONLY} 에 있으면 true
     */
    public static boolean deviceOnly(String store, String key) { return DEVICE_ONLY.contains(store + "/" + key); }

    private SettingsFile() { }

    /**
     * 저장소 값들을 파일 글로. {@link #STORES} 밖의 저장소와 기기에 묶인 값, 모르는 꼴의 값은 뺀다.
     *
     * @param stores 저장소 이름 → (키 → 값: String·Integer·Long·Float·Boolean·Set&lt;String&gt;)
     * @return 들여쓴 JSON 글 (format·version·stores)
     */
    public static String encode(Map<String, Map<String, ?>> stores) {
        try {
            JSONObject root = new JSONObject().put("format", FORMAT).put("version", VERSION);
            JSONObject all = new JSONObject();
            for (Map.Entry<String, Map<String, ?>> st : stores.entrySet()) {
                if (!STORES.contains(st.getKey())) continue;
                JSONObject o = new JSONObject();
                for (Map.Entry<String, ?> e : new TreeMap<>(st.getValue()).entrySet()) {
                    if (DEVICE_ONLY.contains(st.getKey() + "/" + e.getKey())) continue;
                    JSONObject v = typed(e.getValue());
                    if (v != null) o.put(e.getKey(), v);
                }
                all.put(st.getKey(), o);
            }
            return root.put("stores", all).toString(1);
        } catch (JSONException e) { throw new IllegalStateException(e); }
    }

    private static JSONObject typed(Object v) throws JSONException {
        if (v instanceof String) return new JSONObject().put("s", v);
        if (v instanceof Integer) return new JSONObject().put("i", v);
        if (v instanceof Long) return new JSONObject().put("l", v);
        if (v instanceof Float) return new JSONObject().put("f", ((Float) v).doubleValue());
        if (v instanceof Boolean) return new JSONObject().put("b", v);
        if (v instanceof Set) {
            JSONArray a = new JSONArray();
            for (Object x : (Set<?>) v) a.put(String.valueOf(x));
            return new JSONObject().put("set", a);
        }
        return null;
    }

    /**
     * 파일 글을 읽는다. 꼴만 풀고 값이 쓸 수 있는지는 보지 않는다 ({@link #check}).
     *
     * @param text 파일 글
     * @return 저장소 이름 → (키 → 값). stores 가 없으면 빈 맵
     * @throws ShownFailure Pocketop 설정 파일이 아니거나 더 새 판이다 (사용자에게 보일 글)
     */
    public static Map<String, Map<String, Object>> decode(String text) throws ShownFailure {
        JSONObject root;
        try { root = new JSONObject(text); } catch (JSONException e) { throw new ShownFailure(Texts.get(R.string.settings_file_wrong), e); }
        if (!FORMAT.equals(root.optString("format"))) throw new ShownFailure(Texts.get(R.string.settings_file_wrong));
        if (root.optInt("version") > VERSION)
            throw new ShownFailure(Texts.get(R.string.settings_file_newer, root.optInt("version")));
        Map<String, Map<String, Object>> out = new LinkedHashMap<>();
        JSONObject all = root.optJSONObject("stores");
        if (all == null) return out;
        for (String store : STORES) {
            JSONObject o = all.optJSONObject(store);
            if (o == null) continue;
            Map<String, Object> m = new LinkedHashMap<>();
            for (Iterator<String> it = o.keys(); it.hasNext(); ) {
                String k = it.next();
                JSONObject v = o.optJSONObject(k);
                Object x = v == null ? null : untyped(v);
                if (x != null) m.put(k, x);
            }
            out.put(store, m);
        }
        return out;
    }

    /** 가져올 값의 규칙: 저장소마다 키가 받을 꼴과 값 */
    public interface Rule {
        /**
         * 그 키가 받을 꼴.
         *
         * @param store 저장소 이름
         * @param key   키
         * @return 받을 꼴 (String.class 등). 모르는 키면 null (지금 저장된 값의 꼴을 따른다)
         */
        Class<?> type(String store, String key);
        /**
         * 꼴이 맞은 값이 쓸 수 있는 값인지 (범위·고를 값 등).
         *
         * @param store 저장소 이름
         * @param key   키
         * @param value 꼴이 맞은 값
         * @return 쓸 수 있으면 true (기본: 늘 true)
         */
        default boolean valid(String store, String key, Object value) { return true; }
    }

    /** 가져올 것과 버린 것 ({@link #check} 의 답) */
    public static final class Checked {
        public final Map<String, Map<String, Object>> accepted;
        /** "저장소/키" 들 */
        public final List<String> rejected;

        Checked(Map<String, Map<String, Object>> accepted, List<String> rejected) { this.accepted = accepted; this.rejected = rejected; }
    }

    /**
     * 파일의 값 중 이 Pocketop 이 읽을 수 있는 것만 고른다. 꼴이 다른 값을 넣으면 앱이 읽을 때마다 ClassCastException 으로 죽는다.
     * 꼴은 규칙이 정하고, 규칙이 모르는 키는 지금 저장된 값의 꼴을 따른다. 규칙도 모르고 지금 저장된 것도 없는 키는 버린다
     * (어느 꼴로 읽힐지 모른다).
     *
     * @param incoming 파일의 값 ({@link #decode})
     * @param current  저장소마다 지금 저장된 값
     * @param rule     키마다 받을 꼴과 값
     * @return 넣을 값과 버린 "저장소/키" 들 (기기에 묶인 값은 어느 쪽에도 없다)
     */
    public static Checked check(Map<String, Map<String, Object>> incoming, Map<String, ? extends Map<String, ?>> current, Rule rule) {
        Map<String, Map<String, Object>> ok = new LinkedHashMap<>();
        List<String> bad = new java.util.ArrayList<>();
        for (Map.Entry<String, Map<String, Object>> st : incoming.entrySet()) {
            Map<String, ?> now = current.get(st.getKey());
            Map<String, Object> keep = new LinkedHashMap<>();
            for (Map.Entry<String, Object> kv : st.getValue().entrySet()) {
                if (deviceOnly(st.getKey(), kv.getKey())) continue;   // 손으로 만든 파일
                Class<?> want = rule.type(st.getKey(), kv.getKey());
                if (want == null && now != null && now.get(kv.getKey()) != null) want = now.get(kv.getKey()).getClass();
                Object v = kv.getValue();
                boolean fits = want != null && (want.isInstance(v) || (Set.class.isAssignableFrom(want) && v instanceof Set))
                        && rule.valid(st.getKey(), kv.getKey(), v);
                if (fits) keep.put(kv.getKey(), v); else bad.add(st.getKey() + "/" + kv.getKey());
            }
            ok.put(st.getKey(), keep);
        }
        return new Checked(ok, bad);
    }

    private static Object untyped(JSONObject v) {
        if (v.has("s")) return v.optString("s");
        if (v.has("i")) return v.optInt("i");
        if (v.has("l")) return v.optLong("l");
        if (v.has("f")) return (float) v.optDouble("f");
        if (v.has("b")) return v.optBoolean("b");
        JSONArray a = v.optJSONArray("set");
        if (a == null) return null;
        Set<String> s = new HashSet<>();
        for (int i = 0; i < a.length(); i++) s.add(a.optString(i));
        return s;
    }
}
