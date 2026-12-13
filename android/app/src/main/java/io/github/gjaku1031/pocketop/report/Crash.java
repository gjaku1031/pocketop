package io.github.gjaku1031.pocketop.report;

import org.json.JSONException;
import org.json.JSONObject;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.nio.charset.StandardCharsets;

/**
 * 크래시 하나, 가리기 전 (#23). 폰 안에만 있다.
 * @param at      난 때 (epoch ms)
 * @param process 우리 프로세스의 이름에서 패키지를 뺀 것 (메인은 "")
 * @param version 그때 돌던 앱의 판
 */
record Crash(Kind kind, long at, String process, String thread, App version, String stack) {
    enum Kind { JAVA("java"), NATIVE("native");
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

    /** 한 예외에서 같은지 견주는 위쪽 프레임 */
    private static final int TOP = 6;

    /** 같은 크래시면 같은 글: 앱의 판, 프로세스, 예외마다 이름과 위쪽 프레임. 예외의 글은 때마다 달라 보지 않는다 */
    String signature() {
        StringBuilder sb = new StringBuilder(kind + " " + version.code + " " + process);
        int top = 0;
        for (String l : stack.split("\n")) {
            boolean frame = l.startsWith("\tat ") || l.startsWith("#");
            if (!frame && !l.startsWith("\t")) { top = 0; sb.append('\n').append(l.replaceAll("(: | addr ).*", "")); }
            else if (frame && top++ < TOP) sb.append('\n').append(l);
        }
        try {
            StringBuilder hex = new StringBuilder();
            for (byte b : MessageDigest.getInstance("SHA-256").digest(sb.toString().getBytes(StandardCharsets.UTF_8))) hex.append(String.format(java.util.Locale.ROOT, "%02x", b));
            return hex.substring(0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);   // 안드로이드에 늘 있다
        }
    }
}
