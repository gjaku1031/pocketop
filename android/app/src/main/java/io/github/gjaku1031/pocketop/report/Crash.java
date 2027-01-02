package io.github.gjaku1031.pocketop.report;

import org.json.JSONException;
import org.json.JSONObject;


/**
 * 크래시 하나, 가리기 전. 폰 안에만 있고, 문제 보고를 지나서만 나간다.
 * @param at      난 때 (epoch ms)
 * @param process 우리 프로세스의 이름에서 패키지를 뺀 것 (메인은 "")
 * @param version 그때 돌던 앱의 판
 */
record Crash(Kind kind, long at, String process, String thread, App version, String stack) {
    enum Kind { JAVA("java"), NATIVE("native"),
        /** 잡아서 프로세스는 살았다 ({@link AndroidCrash#caught}) */
        CAUGHT("caught");
        final String id;
        Kind(String id) { this.id = id; }
    }

    /** 앱의 판 이름과 번호 */
    record App(String name, int code) {
        JSONObject json() throws JSONException { return new JSONObject().put("name", name).put("code", code); }
        static App of(JSONObject o) throws JSONException { return new App(o.getString("name"), o.getInt("code")); }
    }

    String save() throws JSONException {
        return new JSONObject().put("kind", kind.name()).put("at", at).put("process", process).put("thread", thread).put("app", version.json()).put("stack", stack).toString();
    }

    static Crash read(String saved) throws JSONException {
        JSONObject o = new JSONObject(saved);
        return new Crash(Kind.valueOf(o.getString("kind")), o.getLong("at"), o.getString("process"), o.getString("thread"), App.of(o.getJSONObject("app")), o.getString("stack"));
    }
}
