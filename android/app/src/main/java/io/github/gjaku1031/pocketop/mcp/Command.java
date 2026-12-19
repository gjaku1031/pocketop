package io.github.gjaku1031.pocketop.mcp;

import io.github.gjaku1031.pocketop.command.Grade;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 명령 코어의 명령 하나 (#301·#302, ADR-0027). 같은 명령이 MCP 도구(게스트의 Claude Code)이자 디버그 인텐트 {@code pocketop "<명령>"}(개발 VM)이다:
 * 이름·설명·인자·위험 여부·등급을 한 곳에 적고 모든 입구(설정 화면, 게스트 명령 {@code pocketop}, adb, MCP)와 도움말·docs/COMMANDS.md 가 같이 읽는다.
 * 안드로이드 API 를 쓰지 않는다 (CommandsTest).
 * <pre>Command.of("settings_set", "설정 바꾸기").desc("…").str("key", "설정 키").str("value", "새 값").grade(Grade.DEVELOPER).body(call -> …)</pre>
 * 명령줄의 이름은 MCP 이름의 {@code _} 를 빈칸으로 바꾼 것이고({@code settings set}), 다르게 부르려면 {@link #cli} 로 적는다.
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
        /** 명령줄에서 이름으로만 받는다 ({@code --이름 값}·{@code 이름=값}): 차례로 받는 인자의 셈에 들지 않는다 */
        public final boolean named;

        Param(String name, String type, String description, boolean required, String[] choices, boolean named) {
            this.name = name; this.type = type; this.description = description; this.required = required; this.choices = choices; this.named = named;
        }
    }

    /** MCP 도구 이름이자 디버그 인텐트의 명령 ({@code settings_set} = {@code pocketop "settings set …"}) */
    public final String name;
    /** 사람이 읽는 짧은 이름 (폰 모달·머리줄) */
    public final String title;
    private String description = "";
    private final List<Param> params = new ArrayList<>();
    private boolean dangerous, asksItself, readOnly, inTurn, legacyMcp;
    private Grade grade;
    private String cli;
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

    /**
     * 안 줘도 되는 글 인자인데 명령줄에서는 {@code --이름 값} 으로만 받는다 (차례로 준 낱말이 이 인자로 새지 않게).
     * @param name 인자 이름 (명령줄에서는 {@code --name})
     * @param desc 설명 (앱의 언어)
     * @return 이 선언 (이어 적기)
     */
    public Command optNamed(String name, String desc) {
        params.add(new Param(name, "string", desc, false, null, true));
        return this;
    }

    private Command param(String name, String type, String desc, boolean required, String[] choices) {
        params.add(new Param(name, type, desc, required, choices, false));
        return this;
    }

    /** 폰 모달에서 '허용' 을 눌러야 도는 명령 (#301: 초기화·백업·토큰 지우기·우분투 교체). 등급은 {@link Grade#PHONE} 이 된다 */
    public Command dangerous() { dangerous = true; if (grade == null) grade = Grade.PHONE; return this; }

    /**
     * 등급을 정한다. 명령마다 꼭 정한다 ({@link Commands#add} 가 빠진 것을 막는다).
     * {@link Grade#PHONE} 은 {@link #dangerous} 와 같다: 둘 중 하나만 적어도 된다.
     * @param g 등급 (null 이 아니다)
     * @return 이 선언 (이어 적기)
     */
    public Command grade(Grade g) {
        grade = java.util.Objects.requireNonNull(g);
        if (g == Grade.PHONE) dangerous = true;
        return this;
    }

    /**
     * 명령줄에서 부르는 낱말을 MCP 이름과 다르게 둔다 ({@code pocketop_status} → {@code status}).
     * @param words 빈칸으로 이은 낱말들, 소문자·숫자·{@code -} 만 (예: {@code "stream status"})
     * @return 이 선언 (이어 적기)
     */
    public Command cli(String words) { cli = words; return this; }

    /**
     * MCP 에만 남은 명령 (확장·확장 알림): 명령줄·adb·도움말·문서에 없고 등급도 두지 않는다. MCP 를 걷어내는 카드에서 함께 지운다
     * @return 이 선언 (이어 적기)
     */
    public Command legacyMcp() { legacyMcp = true; return this; }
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
    /** @return 선언한 등급. {@link #legacyMcp} 명령이나 아직 정하지 않은 선언이면 null */
    public Grade grade() { return grade; }
    /** @return MCP 에만 남은 명령인가 ({@link #legacyMcp}) */
    public boolean isLegacyMcp() { return legacyMcp; }
    /** @return 명령줄의 낱말들, 빈칸으로 이은 것 ({@code "settings set"}). MCP 에만 남은 명령이면 null */
    public String cli() { return legacyMcp ? null : cli != null ? cli : name.replace('_', ' '); }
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

    /** @return 쓰는 법 한 줄: {@code settings set <key> <value>} (꼭 줄 인자는 {@code <>}, 안 줘도 되는 것은 {@code []}) */
    public String usage() {
        StringBuilder sb = new StringBuilder(legacyMcp ? name.replace('_', ' ') : cli());
        for (Param p : params) sb.append(p.named ? " [--" + p.name + " <" + p.name + ">]" : p.required ? " <" + p.name + ">" : " [" + p.name + "]");
        return sb.toString();
    }
}
