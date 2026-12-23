package io.github.gjaku1031.pocketop.backup;

import android.content.Context;
import android.content.SharedPreferences;

import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.settings.AskToTurnOn;
import io.github.gjaku1031.pocketop.settings.CommandLocked;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.settings.SettingsFile;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 설정 내보내기·가져오기를 저장소(SharedPreferences)에 잇는다 (파일 글의 규칙은 {@link SettingsFile}).
 * 설정 화면에 있던 순서를 화면 없이 쓸 수 있게 옮겼다 (명령 pocketop settings export·import 가 게스트 경로의 파일로 쓴다).
 */
public final class SettingsTransfer {
    private SettingsTransfer() { }

    /**
     * Pocketop·문라이트 설정을 파일 글 하나로 (ssh 키·기기에 묶인 값·없앤 기능의 값은 빼고).
     *
     * @param c 아무 Context
     * @return {@link SettingsFile#encode} 의 글
     */
    public static String export(Context c) {
        Map<String, Map<String, ?>> stores = new LinkedHashMap<>();
        for (String st : SettingsFile.STORES) stores.put(st, c.getSharedPreferences(st, Context.MODE_PRIVATE).getAll());
        stores.computeIfPresent("pocketop", (st, all) -> PocketopSettings.portable(all));
        return SettingsFile.encode(stores);
    }

    /** 가져올 것을 살핀 결과: 넣을 값, 버린 키, 파일에 든 저장소와 키 */
    public static final class Plan {
        public final SettingsFile.Checked checked;
        final Map<String, Map<String, Object>> file;

        Plan(SettingsFile.Checked checked, Map<String, Map<String, Object>> file) { this.checked = checked; this.file = file; }
    }

    /**
     * 파일 글에서 이 Pocketop 이 읽을 수 있는 값만 고른다 (꼴이 다른 값을 넣으면 앱이 읽을 때마다 죽는다, {@link SettingsFile#check}).
     *
     * @param c    아무 Context
     * @param text 파일 글
     * @return 넣을 값·버린 키·파일에 든 키 (아직 아무것도 바꾸지 않았다)
     * @throws ShownFailure Pocketop 설정 파일이 아니거나 더 새 판이다
     */
    public static Plan plan(Context c, String text) throws ShownFailure {
        Map<String, Map<String, Object>> file = SettingsFile.decode(text);
        // 없앤 기능의 열쇠·값은 옛 파일에 있어도 버린 것으로 알리지 않고 조용히 뺀다 (결정 114: 폰 터미널의 줄 간격·커서·가져온 글꼴과 테마 등)
        file.computeIfPresent("pocketop", (st, all) -> new java.util.LinkedHashMap<>(PocketopSettings.portable(all)));
        Map<String, Map<String, ?>> current = new LinkedHashMap<>();
        for (String st : file.keySet()) current.put(st, c.getSharedPreferences(st, Context.MODE_PRIVATE).getAll());
        return new Plan(SettingsFile.check(file, current, ImportRule.RULE), file);
    }

    /**
     * 저장소를 파일의 것으로 바꾼다: 파일에 없는 키는 지우고(기기에 묶인 값은 빼고), 버린 키는 지금 값을 둔다.
     * keepLocked 면 명령으로 바뀌지 않는 열쇠({@link CommandLocked})는 지우지도 넣지도 않고, 켜려면 폰 허용이 필요한 열쇠({@link AskToTurnOn})는 켜는 값을 넣지 않는다 (명령으로 시작한 가져오기).
     * commit 으로 쓴다 — 부른 쪽이 곧 Pocketop 을 다시 띄운다 (모든 화면·연결이 새 값으로 시작하게): apply 의 뒤늦은 쓰기는 사라질 수 있다
     *
     * @param c    아무 Context
     * @param plan {@link #plan} 의 결과
     */
    public static void apply(Context c, Plan plan) { apply(c, plan, false); }

    /**
     * {@link #apply(Context, Plan)} 와 같고, keepLocked 면 {@link CommandLocked} 의 열쇠는 지금 값 그대로, {@link AskToTurnOn} 의 열쇠는 켜지 않은 것을 켜지 않는다.
     *
     * @param c          아무 Context
     * @param plan       {@link #plan} 의 결과
     * @param keepLocked 명령줄·adb 에서 시작한 가져오기면 true, 폰 화면에서 사람이 한 것이면 false
     * @return 켜려면 폰 허용이 필요한 열쇠 가운데 꺼진 채 둔 것 (답에 "그대로 둠" 으로 적는다)
     */
    @android.annotation.SuppressLint("ApplySharedPref")
    public static java.util.List<String> apply(Context c, Plan plan, boolean keepLocked) {
        java.util.List<String> kept = new java.util.ArrayList<>();
        for (Map.Entry<String, Map<String, Object>> st : plan.checked.accepted.entrySet()) {
            SharedPreferences p = c.getSharedPreferences(st.getKey(), Context.MODE_PRIVATE);
            Map<String, ?> now = p.getAll();
            SharedPreferences.Editor e = p.edit();
            for (String k : now.keySet()) {
                boolean inFile = plan.file.get(st.getKey()).containsKey(k);
                if (inFile || SettingsFile.deviceOnly(st.getKey(), k) || keepLocked && CommandLocked.locked(st.getKey(), k)) continue;
                // 파일에 없어 지우면 기본값이 된다: 기본값이 켜짐인 열쇠가 꺼져 있으면 지우지 않는다 (카메라·마이크)
                if (keepLocked && AskToTurnOn.held(st.getKey(), k, null, now)) { kept.add(k); continue; }
                e.remove(k);
            }
            for (Map.Entry<String, Object> kv : st.getValue().entrySet()) {
                if (keepLocked && CommandLocked.locked(st.getKey(), kv.getKey())) continue;
                if (keepLocked && AskToTurnOn.held(st.getKey(), kv.getKey(), kv.getValue(), now)) { kept.add(kv.getKey()); continue; }   // 지금 값(끔·없음)을 둔다
                Object v = kv.getValue();
                if (v instanceof String) e.putString(kv.getKey(), (String) v);
                else if (v instanceof Integer) e.putInt(kv.getKey(), (Integer) v);
                else if (v instanceof Long) e.putLong(kv.getKey(), (Long) v);
                else if (v instanceof Float) e.putFloat(kv.getKey(), (Float) v);
                else if (v instanceof Boolean) e.putBoolean(kv.getKey(), (Boolean) v);
                else if (v instanceof Set) {
                    Set<String> set = new java.util.HashSet<>();
                    for (Object x : (Set<?>) v) set.add(String.valueOf(x));
                    e.putStringSet(kv.getKey(), set);
                }
            }
            e.commit();
        }
        return kept;
    }
}
