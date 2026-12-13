package io.github.gjaku1031.pocketop.extension;

import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Iterator;
import java.util.Map;
import java.util.TreeMap;

/**
 * 입힌 테마의 기록 (규격 3.7). 설정 저장소의 글 하나({@code DeckSettings.THEME})라 폰 덱의 값과 한 번에 적히고, 백업에도 같이 실린다 (규격 5.4).
 *
 * @param theme   {@link Theme#key}
 * @param keep    벗기다 끊겼을 때 이어서 쓸 사람의 답: 입힌 뒤에 바꾼 것을 그대로 둔다
 * @param desktop 데스크탑도 바꿨다
 * @param was     설정 → 입히기 전의 값. 저장된 적이 없었으면 null
 * @param set     설정 → 테마가 넣은 값
 */
public record WornTheme(String theme, State state, boolean keep, boolean desktop, Map<String, String> was, Map<String, String> set) {
    public enum State {
        ON,
        /** 처음 입히는 중. 폰 덱은 아직 바뀌지 않았다 */
        PUTTING,
        /** 데스크탑의 것을 벗겨 두었다 (다른 테마로 바꾸는 중, 확장을 올리는 중). 끊기면 이 테마를 다시 입힌다 */
        AGAIN,
        /** 벗기는 중. 폰 덱은 이미 되돌렸고 데스크탑이 남았다 */
        TAKING
    }

    WornTheme with(State s, boolean keep) { return new WornTheme(theme, s, keep, desktop, was, set); }

    String ext() { return theme.substring(0, theme.indexOf('/')); }

    public String write() {
        try {
            return new JSONObject().put("theme", theme).put("state", state.name()).put("keep", keep).put("desktop", desktop)
                    .put("was", json(was)).put("set", json(set)).toString();
        } catch (JSONException e) {
            throw new IllegalStateException(e);   // 글과 참·거짓뿐이다
        }
    }

    private static JSONObject json(Map<String, String> m) throws JSONException {
        JSONObject o = new JSONObject();
        for (Map.Entry<String, String> e : m.entrySet()) o.put(e.getKey(), e.getValue() == null ? JSONObject.NULL : e.getValue());
        return o;
    }

    /** 입힌 테마가 없거나 읽을 수 없는 글이면 null */
    public static WornTheme read(String saved) {
        if (saved == null || saved.isEmpty()) return null;
        try {
            JSONObject o = new JSONObject(saved);
            String theme = o.getString("theme");
            if (!theme.matches("[a-z0-9][a-z0-9.-]{0,127}/[a-z0-9][a-z0-9-]{0,63}")) throw new JSONException("theme " + theme);
            return new WornTheme(theme, State.valueOf(o.getString("state")), o.getBoolean("keep"), o.getBoolean("desktop"), map(o.getJSONObject("was")), map(o.getJSONObject("set")));
        } catch (JSONException | IllegalArgumentException e) {
            Log.w(Extensions.TAG, "입힌 테마의 기록을 읽지 못함", e);
            return null;
        }
    }

    private static Map<String, String> map(JSONObject o) throws JSONException {
        Map<String, String> out = new TreeMap<>();
        for (Iterator<String> i = o.keys(); i.hasNext(); ) {
            String k = i.next();
            out.put(k, o.isNull(k) ? null : o.getString(k));
        }
        return out;
    }
}
