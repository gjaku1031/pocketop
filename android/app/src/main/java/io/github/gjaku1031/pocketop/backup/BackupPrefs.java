package io.github.gjaku1031.pocketop.backup;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.settings.DeviceValues;
import io.github.gjaku1031.pocketop.text.Texts;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Pocketop 백업의 앱 설정: SharedPreferences 파일마다 모든 값을 종류와 함께 JSON 으로.
 * 파일(shared_prefs/*.xml)을 그대로 덮지 않고 Editor 로 다시 넣는다: 앱이 메모리에 든 값을 나중에 다시 써 복원을 덮지 않게,
 * 그리고 패키지 이름이 바뀐 앱에서도 그대로 들어가게.
 * <pre>{"pocketop":{"phoneTextSize":{"i":14},"font":{"s":"…"},"usage":{"ss":["claude"]}}}</pre>
 * 종류: s 문자열, i int, l long, f float, b boolean, ss 문자열 집합.
 */
public final class BackupPrefs {
    /**
     * 사람이 이 폰의 화면에서만 바꾸는 값. 담지도, 백업에서 넣지도 않는다:
     * 개발자 옵션 (켜면 adb·다른 앱·우분투 프로그램이 위험한 명령을 부를 수 있다. 켜기는 경고와 본인 확인). 통째로 이 폰의 것인 저장소와 함께 {@link DeviceValues} 한 곳에 있다
     */
    private static final Map<String, Set<String>> BY_HAND = DeviceValues.KEYS;
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9._-]{1,100}");

    private BackupPrefs() { }

    /**
     * 이 설정 파일을 백업에 담는지. 이 폰의 저장소({@link DeviceValues#STORES})는 담지 않고, 옛 백업에 들어 있어도 넣지 않는다
     * @param name 저장소 이름
     * @return 담고 넣으면 true
     */
    public static boolean included(String name) {
        return !DeviceValues.store(name) && NAME.matcher(name).matches();
    }

    private static boolean byHand(String file, String key) { return BY_HAND.getOrDefault(file, Set.of()).contains(key); }

    /**
     * 설정 파일 하나를 백업의 것으로 갈아 끼운 값. 사람이 화면에서만 바꾸는 값은 백업에 무엇이 들었든 이 폰의 지금 값이다.
     * @param keepLocked 명령으로 시작한 복원: 명령으로 바뀌지 않는 열쇠({@link io.github.gjaku1031.pocketop.settings.CommandLocked}, 무선 디버깅 쓰기 등)도 지금 값 그대로,
     *                   켜려면 폰 허용이 필요한 열쇠({@link io.github.gjaku1031.pocketop.settings.AskToTurnOn}, 입력 상주)는 켜지 않은 것을 켜지 않는다
     */
    static Map<String, Object> replaced(String file, Map<String, Object> backup, Map<String, ?> now, boolean keepLocked) {
        Map<String, Object> out = new LinkedHashMap<>(backup);
        for (String key : BY_HAND.getOrDefault(file, Set.of())) {
            out.remove(key);
            if (now.containsKey(key)) out.put(key, now.get(key));
        }
        if (keepLocked) {
            io.github.gjaku1031.pocketop.settings.CommandLocked.keepNow(file, out, now);
            io.github.gjaku1031.pocketop.settings.AskToTurnOn.keepNow(file, out, now);
        }
        return out;
    }

    /**
     * 명령으로 시작한 복원이 꺼진 채 둘 열쇠 ({@link #replaced} 의 keepLocked 가 지금 값으로 바꾸는 것, 답에 적는다).
     * @param file   설정 파일 이름
     * @param backup 백업의 값
     * @param now    지금 값
     * @param clear  지금 값을 지우고 넣는가 (아니면 백업에 없는 열쇠는 그대로라 켜지지 않는다)
     * @return 열쇠들 (차례 고정)
     */
    static List<String> keptOff(String file, Map<String, Object> backup, Map<String, ?> now, boolean clear) {
        List<String> out = new ArrayList<>();
        for (String k : new java.util.TreeSet<>(io.github.gjaku1031.pocketop.settings.AskToTurnOn.POCKETOP))
            if ((clear || backup.containsKey(k)) && io.github.gjaku1031.pocketop.settings.AskToTurnOn.held(file, k, backup.get(k), now)) out.add(k);
        return out;
    }

    /**
     * 설정 파일들의 값을 백업에 담을 JSON 으로. NaN·무한대 float 처럼 JSON 에 못 넣는 값은 건너뛴다.
     *
     * @param files 설정 파일 이름 → (키 → 값). 값은 String·Integer·Long·Float·Boolean·Set&lt;String&gt;
     * @return 한 줄 JSON (위의 꼴)
     * @throws IOException JSON 을 만들지 못했다
     */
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

    /**
     * 백업의 JSON 을 설정 값으로 읽는다.
     *
     * @param json {@link #toJson} 꼴의 글 (남이 만든 것일 수 있다)
     * @return 설정 파일 이름 → (키 → 값)
     * @throws IOException 이름·종류가 이상하다 (가져오기 전체를 멈춘다)
     */
    public static Map<String, Map<String, Object>> fromJson(String json) throws IOException {
        try {
            JSONObject root = new JSONObject(json);
            Map<String, Map<String, Object>> out = new LinkedHashMap<>();
            for (Iterator<String> it = root.keys(); it.hasNext(); ) {
                String name = it.next();
                if (!NAME.matcher(name).matches()) throw new ShownFailure(() -> Texts.get(R.string.backup_prefs_name, name));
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
            throw new ShownFailure(() -> Texts.get(R.string.backup_prefs_unread), e);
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
        throw new ShownFailure(() -> Texts.get(R.string.backup_prefs_unknown, key));
    }
}
