package io.github.gjaku1031.pocketop.guest;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.text.Texts;


import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Pocketop 백업의 앱 설정 (#231): SharedPreferences 파일마다 모든 값을 종류와 함께 JSON 으로.
 * 파일(shared_prefs/*.xml)을 그대로 덮지 않고 Editor 로 다시 넣는다: 앱이 메모리에 든 값을 나중에 다시 써 복원을 덮지 않게,
 * 그리고 패키지 이름이 바뀐 앱(#232)에서도 그대로 들어가게.
 * <pre>{"pocketop":{"phoneTextSize":{"i":14},"font":{"s":"…"},"usage":{"ss":["claude"]}}}</pre>
 * 종류: s 문자열, i int, l long, f float, b boolean, ss 문자열 집합.
 */
public final class BackupPrefs {
    /**
     * 담지 않는 설정 파일. pocketop-update: 업데이트 토큰이 이 폰 Keystore 열쇠로 암호화돼 있어 다른 폰·패키지에선 못 푼다 (ADR-0013).
     * 남은 값(만료일)도 그 폰의 것이라 새로 정한다. {@link LastBackup}·종료 때 하기로 한 일·설치 가이드를 어디까지 했는지도 이 폰의 것이다.
     */
    static final String[] EXCLUDED = {"pocketop-update", LastBackup.PREFS, "pocketop-later", io.github.gjaku1031.pocketop.setup.Guide.PREFS};
    /**
     * 사람이 이 폰의 화면에서만 바꾸는 값. 담지도, 백업에서 넣지도 않는다: 크래시 보고의 동의 (ADR-0056),
     * 개발자 옵션 (켜면 서버의 에이전트도 쓴다. 켜기는 경고와 본인 확인, #15·#210)
     */
    private static final Map<String, Set<String>> BY_HAND = Map.of("pocketop", Set.of(PocketopSettings.CRASH_REPORTS, PocketopSettings.DEVELOPER));
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9._-]{1,100}");

    private BackupPrefs() { }

    /** 이 설정 파일을 백업에 담는지 */
    public static boolean included(String name) {
        for (String e : EXCLUDED) if (e.equals(name)) return false;
        return NAME.matcher(name).matches();
    }

    private static boolean byHand(String file, String key) { return BY_HAND.getOrDefault(file, Set.of()).contains(key); }

    /**
     * 설정 파일 하나를 백업의 것으로 갈아 끼운 값. 사람이 화면에서만 바꾸는 값은 백업에 무엇이 들었든 이 폰의 지금 값이다.
     * @param keepLocked 명령으로 시작한 복원: 명령으로 바뀌지 않는 열쇠({@link io.github.gjaku1031.pocketop.settings.CommandLocked}, 무선 디버깅 쓰기 등)도 지금 값 그대로
     */
    static Map<String, Object> replaced(String file, Map<String, Object> backup, Map<String, ?> now, boolean keepLocked) {
        Map<String, Object> out = new LinkedHashMap<>(backup);
        for (String key : BY_HAND.getOrDefault(file, Set.of())) {
            out.remove(key);
            if (now.containsKey(key)) out.put(key, now.get(key));
        }
        if (keepLocked) io.github.gjaku1031.pocketop.settings.CommandLocked.keepNow(file, out, now);
        return out;
    }

    public static String toJson(Map<String, ? extends Map<String, ?>> files) throws IOException {
        try {
            JSONObject root = new JSONObject();
            for (Map.Entry<String, ? extends Map<String, ?>> f : files.entrySet()) {
                JSONObject o = new JSONObject();
                for (Map.Entry<String, ?> e : f.getValue().entrySet()) {
                    if (byHand(f.getKey(), e.getKey())) continue;
                    JSONObject v = value(e.getValue());
                    if (v != null) o.put(e.getKey(), v);
                }
                root.put(f.getKey(), o);
            }
            return root.toString();
        } catch (JSONException e) {
            throw new IOException("설정을 담지 못함", e);
        }
    }

    private static JSONObject value(Object v) throws JSONException {
        JSONObject o = new JSONObject();
        if (v instanceof String) o.put("s", v);
        else if (v instanceof Integer) o.put("i", v);
        else if (v instanceof Long) o.put("l", v);
        else if (v instanceof Float) {
            if (((Float) v).isNaN() || ((Float) v).isInfinite()) return null;   // JSON 에 못 넣는다 (앱이 쓰는 값이 아님)
            o.put("f", ((Float) v).doubleValue());
        }
        else if (v instanceof Boolean) o.put("b", v);
        else if (v instanceof Set) {
            JSONArray a = new JSONArray();
            for (Object s : (Set<?>) v) a.put(String.valueOf(s));
            o.put("ss", a);
        } else return null;   // SharedPreferences 에 다른 종류는 없다 (null 값도 담지 않음)
        return o;
    }

    /** 설정 파일 이름 → (키 → 값). 이름·종류가 이상하면 IOException (가져오기 전체를 멈춘다) */
    public static Map<String, Map<String, Object>> fromJson(String json) throws IOException {
        try {
            JSONObject root = new JSONObject(json);
            Map<String, Map<String, Object>> out = new LinkedHashMap<>();
            for (Iterator<String> it = root.keys(); it.hasNext(); ) {
                String name = it.next();
                if (!NAME.matcher(name).matches()) throw new ShownFailure(Texts.get(R.string.backup_prefs_name, name));
                JSONObject o = root.getJSONObject(name);
                Map<String, Object> values = new LinkedHashMap<>();
                for (Iterator<String> ks = o.keys(); ks.hasNext(); ) {
                    String k = ks.next();
                    values.put(k, parse(o.getJSONObject(k), k));
                }
                out.put(name, values);
            }
            return out;
        } catch (JSONException e) {
            throw new ShownFailure(Texts.get(R.string.backup_prefs_unread), e);
        }
    }

    private static Object parse(JSONObject v, String key) throws JSONException, IOException {
        if (v.has("s")) return v.getString("s");
        if (v.has("i")) return v.getInt("i");
        if (v.has("l")) return v.getLong("l");
        if (v.has("f")) return (float) v.getDouble("f");
        if (v.has("b")) return v.getBoolean("b");
        if (v.has("ss")) {
            JSONArray a = v.getJSONArray("ss");
            Set<String> s = new LinkedHashSet<>();
            for (int i = 0; i < a.length(); i++) s.add(a.getString(i));
            return s;
        }
        throw new ShownFailure(Texts.get(R.string.backup_prefs_unknown, key));
    }
}
