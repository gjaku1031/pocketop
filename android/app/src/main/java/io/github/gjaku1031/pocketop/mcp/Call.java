package io.github.gjaku1031.pocketop.mcp;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.command.Entrance;
import io.github.gjaku1031.pocketop.command.Exit;
import io.github.gjaku1031.pocketop.text.Texts;

import org.json.JSONObject;

/**
 * 명령 한 번의 부름: 인자와, 도는 동안 부른 쪽·사람과 주고받는 길 ({@link Io}).
 * 몸통({@link Command.Body})은 이것만 보고 일한다 — MCP 로 불렸는지 디버그 인텐트로 불렸는지 모른다.
 */
public final class Call {
    /** 부른 쪽과 사람에게 닿는 길. MCP 는 {@link McpServer}, 디버그 인텐트는 {@link Commands#phoneIo}, 설정 화면은 {@link ScreenCalls} 가 만든다 */
    public interface Io {
        /** 진행 한 줄 (MCP Task 의 statusMessage, 디버그 인텐트는 로그) */
        void progress(String text);
        /** 부른 쪽이 그만두라고 했는가 (tasks/cancel·notifications/cancelled) */
        boolean cancelled();
        /**
         * 사람에게 예·아니오를 묻는다: 부른 쪽이 Elicitation 을 할 수 있으면 그 창으로, 못 하거나 취소로 돌아오면 폰 모달의 '허용/거절' 로.
         * @return 예라고 했을 때만 true (아니오·시간 넘김은 false)
         */
        boolean confirm(String title, String message) throws InterruptedException, java.io.IOException;
        /** 폰 모달의 '허용/거절' 로만 묻는다 (위험한 명령의 관문: 부른 쪽의 창으로는 받지 않는다) */
        boolean approveOnPhone(String title, String message) throws InterruptedException, java.io.IOException;
        /** @return 어느 입구로 들어왔는가. 등급({@link io.github.gjaku1031.pocketop.command.Gate})이 이것으로 갈린다. null 이 아니다 */
        Entrance entrance();
        /** 설정 화면에서 사람이 손으로 불렀는가 (모달의 글이 'Claude 가' 가 아니다) */
        default boolean byHand() { return entrance() == Entrance.SCREEN; }
        /** 서버의 에이전트가 불렀으면 그 서버의 이름 (#210, 모달의 글이 '서버 … 의 에이전트가'). 아니면 null */
        default String server() { return null; }
        /** 사람이 시스템 파일 창에서 고른 파일의 주소. 없으면 null. 명령의 인자로는 받지 않는다: MCP 가 앱이 열 수 있는 아무 주소나 줄 수 없게 */
        default String picked() { return null; }
        /** 비밀값을 폰 모달로만 받는다 (MCP 를 거치지 않는다). 받지 못하면 null. 다 쓰면 지운다 */
        char[] secret(String title, String hint) throws InterruptedException, java.io.IOException;
    }

    public final Command command;
    public final JSONObject args;
    private final Io io;

    public Call(Command command, JSONObject args, Io io) { this.command = command; this.args = args; this.io = io; }

    /** 같은 입구·같은 폰으로 인자만 바꾼 부름 (허용 창에 다듬은 인자를 보일 때, {@link Commands}) */
    Call withArgs(JSONObject other) { return new Call(command, other, io); }

    /** 글 인자 (없으면 "") */
    public String str(String name) { return args.isNull(name) ? "" : args.optString(name, "").trim(); }
    public boolean has(String name) { return args.has(name) && !args.isNull(name); }
    /** 정수 인자. 없으면 def, 숫자가 아니면 {@link BadArgs} */
    public int integer(String name, int def) {
        if (!has(name)) return def;
        Object v = args.opt(name);
        if (v instanceof Number) return ((Number) v).intValue();
        try { return Integer.parseInt(String.valueOf(v).trim()); }
        catch (NumberFormatException e) { throw new BadArgs(Texts.get(R.string.cmd_integer, name, v)); }
    }
    /** 참·거짓 인자 (true/false, on/off, 1/0). 없으면 def */
    public boolean bool(String name, boolean def) {
        if (!has(name)) return def;
        Object v = args.opt(name);
        if (v instanceof Boolean) return (Boolean) v;
        String s = String.valueOf(v).trim().toLowerCase(java.util.Locale.ROOT);
        if (s.equals("true") || s.equals("on") || s.equals("1") || s.equals("yes")) return true;
        if (s.equals("false") || s.equals("off") || s.equals("0") || s.equals("no")) return false;
        throw new BadArgs(Texts.get(R.string.cmd_bool, name, v));
    }

    public void progress(String text) { io.progress(text); }
    public boolean cancelled() { return io.cancelled(); }
    public boolean confirm(String title, String message) throws InterruptedException, java.io.IOException { return io.confirm(title, message); }
    public char[] secret(String title, String hint) throws InterruptedException, java.io.IOException { return io.secret(title, hint); }
    public boolean byHand() { return io.byHand(); }
    /** @return 이 부름이 들어온 입구 */
    public Entrance entrance() { return io.entrance(); }
    public String server() { return io.server(); }
    public String picked() { return io.picked(); }
    Io io() { return io; }

    /** 인자가 맞지 않는다. 글은 부른 쪽에 그대로 보인다 */
    public static final class BadArgs extends RuntimeException {
        /** 사용자에게 보일 글 (우리가 쓴 한 줄) */
        public final String text;
        /** 끝: 보통 {@link Exit#USAGE}. 받을 수 없는 값이면 다른 것 ({@link Exit#NOT_A_COMMAND}: 화면에서만 되는 값) */
        public final Exit exit;
        public BadArgs(String userText) { this(userText, Exit.USAGE); }
        /**
         * @param userText 사용자에게 보일 한 줄 (앱의 언어)
         * @param exit     {@link Exit#OK} 가 아닌 끝
         */
        public BadArgs(String userText, Exit exit) { super(userText); text = userText; this.exit = exit; }
    }
}
