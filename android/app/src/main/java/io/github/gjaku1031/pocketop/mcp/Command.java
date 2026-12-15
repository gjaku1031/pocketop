package io.github.gjaku1031.pocketop.mcp;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 명령 코어의 명령 하나 (#301·#302, ADR-0027). 같은 명령이 MCP 도구(게스트의 Claude Code)이자 디버그 인텐트 {@code pocketop "<명령>"}(개발 VM)이다:
 * 이름·설명·인자·위험 여부를 한 곳에 적고 두 입구가 같이 읽는다. 안드로이드 API 를 쓰지 않는다 (CommandsTest).
 * <pre>Command.of("settings_set", "설정 바꾸기").desc("…").str("key", "설정 키").str("value", "새 값").body(call -> …)</pre>
 */
public final class Command {
    /** 언제 답하는가 */
    public enum Run {
        /** 바로 하고 답한다 */
        NOW,
        /** 오래 걸린다: MCP Task 로 돌고 진행을 알린다 (디버그 인텐트는 시작만 답하고 진행은 로그) */
        TASK,
        /** 부른 쪽(게스트·Pocketop)을 끝내는 일: 예약하고 바로 답한다. 결과는 files/mcp/last-job.json 과 폰 머리줄 ({@link McpStatus}) */
        SCHEDULED
    }

    /** 명령의 몸통. 아무 스레드에서나 불린다 (MCP 연결 스레드·Task 스레드·디버그 인텐트의 뒷 스레드) */
    public interface Body { Reply run(Call call) throws Exception; }

    /** 명령의 부름을 보고 글 하나를 낸다 ({@link #check}·{@link #warn}) */
    public interface Say { String text(Call call) throws Exception; }

    /** 인자 하나 */
    public static final class Param {
        public final String name, type, description;
        public final boolean required;
        /** 고를 값들 (없으면 null) */
        public final String[] choices;

        Param(String name, String type, String description, boolean required, String[] choices) {
            this.name = name; this.type = type; this.description = description; this.required = required; this.choices = choices;
        }
    }

    /** MCP 도구 이름이자 디버그 인텐트의 명령 ({@code settings_set} = {@code pocketop "settings set …"}) */
    public final String name;
    /** 사람이 읽는 짧은 이름 (폰 모달·머리줄) */
    public final String title;
    private String description = "";
    private final List<Param> params = new ArrayList<>();
    private boolean dangerous, asksItself, readOnly, inTurn;
    private Run run = Run.NOW;
    private Body body;
    private Say check, warning;

    private Command(String name, String title) { this.name = name; this.title = title; }

    public static Command of(String name, String title) { return new Command(name, title); }

    public Command desc(String d) { description = d; return this; }
    /** 꼭 줘야 하는 글 인자 */
    public Command str(String name, String desc) { return param(name, "string", desc, true, null); }
    /** 안 줘도 되는 글 인자 */
    public Command optStr(String name, String desc) { return param(name, "string", desc, false, null); }
    /** 고를 값이 정해진 글 인자 */
    public Command choice(String name, String desc, boolean required, String... choices) { return param(name, "string", desc, required, choices); }
    public Command optInt(String name, String desc) { return param(name, "integer", desc, false, null); }
    public Command optBool(String name, String desc) { return param(name, "boolean", desc, false, null); }
    public Command bool(String name, String desc) { return param(name, "boolean", desc, true, null); }

    private Command param(String name, String type, String desc, boolean required, String[] choices) {
        params.add(new Param(name, type, desc, required, choices));
        return this;
    }

    /** 폰 모달에서 '허용' 을 눌러야 도는 명령 (#301: 초기화·백업·토큰 지우기·우분투 교체) */
    public Command dangerous() { dangerous = true; return this; }
    /**
     * 위험한 명령인데 물을지와 무엇을 물을지가 하다 보아야 나온다 (확장, ADR-0055): 허용은 몸통이 부르는 쪽이 제 확인창으로 받는다.
     * 코어는 묻지 않고 도구 설명에 [위험] 을 붙이지도 않는다. 언제 묻는지는 명령의 설명에 적는다
     */
    public Command asksItself() { dangerous = true; asksItself = true; return this; }
    /** 아무것도 바꾸지 않는 명령 (MCP readOnlyHint) */
    public Command readOnly() { readOnly = true; return this; }
    /** 설정을 바꾸는 명령: 화면과 MCP 에서 같이 와도 하나씩 돈다 ({@link Commands#run}). 사람을 기다리는 일은 몸통에서 하지 않는다 */
    public Command inTurn() { inTurn = true; return this; }
    public Command task() { run = Run.TASK; return this; }
    public Command scheduled() { run = Run.SCHEDULED; return this; }
    /** 할 수 없으면 그 까닭을 내는 검사 (할 수 있으면 null). 위험한 명령이면 사람에게 묻기 전에 본다: 허용받고서 못 한다고 하지 않게 */
    public Command check(Say why) { check = why; return this; }
    /** 허용 모달에 인자 대신 보일 글: 무엇이 지워지고 무엇이 남는지 */
    public Command warn(Say text) { warning = text; return this; }
    public Command body(Body b) { body = b; return this; }

    public String description() { return description; }
    public List<Param> params() { return Collections.unmodifiableList(params); }
    public boolean isDangerous() { return dangerous; }
    public boolean isAskingItself() { return asksItself; }
    public boolean isInTurn() { return inTurn; }
    public boolean isReadOnly() { return readOnly; }
    public Run run() { return run; }
    Body body() { return body; }
    Say check() { return check; }
    Say warning() { return warning; }

    /** MCP inputSchema (JSON Schema object) */
    public JSONObject inputSchema() {
        try {
            JSONObject props = new JSONObject();
            JSONArray required = new JSONArray();
            for (Param p : params) {
                JSONObject o = new JSONObject().put("type", p.type).put("description", p.description);
                if (p.choices != null) o.put("enum", new JSONArray(java.util.Arrays.asList(p.choices)));
                props.put(p.name, o);
                if (p.required) required.put(p.name);
            }
            JSONObject s = new JSONObject().put("type", "object").put("properties", props);
            if (required.length() > 0) s.put("required", required);
            return s.put("additionalProperties", false);
        } catch (JSONException e) { throw new IllegalStateException(e); }
    }

    /** 디버그 인텐트 답의 '쓰는 법' 한 줄: {@code settings set <key> <value>} */
    public String usage() {
        StringBuilder sb = new StringBuilder(name.replace('_', ' '));
        for (Param p : params) sb.append(p.required ? " <" + p.name + ">" : " [" + p.name + "]");
        return sb.toString();
    }
}
