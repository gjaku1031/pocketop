package io.github.gjaku1031.pocketop.command;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

import org.json.JSONObject;

/**
 * 명령 한 번의 부름: 인자와, 도는 동안 부른 쪽·사람과 주고받는 길 ({@link Io}).
 * 몸통({@link Command.Body})은 이것만 보고 일한다 — 어느 입구로 불렸는지는 등급의 문({@link io.github.gjaku1031.pocketop.command.Gate})과 허용 창만 본다.
 */
public final class Call {
    /** 부른 쪽과 사람에게 닿는 길. 게스트 명령·디버그 인텐트는 {@link Commands#phoneIo}, 설정 화면은 {@link ScreenCalls} 가 만든다 */
    public interface Io {
        /** 진행 한 줄 (게스트 명령은 표준 오류, 디버그 인텐트는 로그) */
        void progress(String text);
        /** 폰 모달의 '허용/거절' 로 묻는다 (위험한 명령의 관문) */
        boolean approveOnPhone(String title, String message) throws InterruptedException, java.io.IOException;
        /** @return 어느 입구로 들어왔는가. 등급({@link io.github.gjaku1031.pocketop.command.Gate})이 이것으로 갈린다. null 이 아니다 */
        Entrance entrance();
        /** 설정 화면에서 사람이 손으로 불렀는가 (모달의 글이 '우분투의 프로그램이' 가 아니다) */
        default boolean byHand() { return entrance() == Entrance.SCREEN; }
        /** 사람이 시스템 파일 창에서 고른 파일의 주소. 없으면 null. 명령의 인자로는 받지 않는다: 부른 프로그램이 앱이 열 수 있는 아무 주소나 줄 수 없게 */
        default String picked() { return null; }
        /** 원격 통로({@link Entrance#REMOTE})로 왔으면 그 서버의 이름 (폰이 연 ~/.ssh/config 의 Host, 서버가 보낸 값이 아니다). 아니면 null */
        default String server() { return null; }
        /** @return 이 부름이 들어온 길이 아직 열려 있는가. 원격 통로가 닫혔으면 false: 폰 허용을 기다리던 부름도 돌지 않는다 */
        default boolean live() { return true; }
        /** 비밀값을 폰 모달로만 받는다 (부른 프로그램을 거치지 않는다). 받지 못하면 null. 다 쓰면 지운다 */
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
    /**
     * 폰 모달로 비밀값을 받는다. 창의 글은 폰 화면의 글이라 명령줄에서 불렀어도 앱의 언어로 꺼낸다 ({@link Texts#onPhone}).
     * @param title    창 제목의 글
     * @param hint     입력 칸 안내의 글
     * @param hintArgs 안내에 끼울 값
     * @return 받은 값 (받은 쪽이 다 쓰고 지운다), 받지 못하면 null
     */
    public char[] secret(int title, int hint, Object... hintArgs) throws InterruptedException, java.io.IOException {
        String t = Texts.onPhone(() -> Texts.get(title)), h = Texts.onPhone(() -> Texts.get(hint, hintArgs));
        return io.secret(t, h);
    }
    public boolean byHand() { return io.byHand(); }
    /** @return 이 부름이 들어온 입구 */
    public Entrance entrance() { return io.entrance(); }
    public String picked() { return io.picked(); }
    /** @return 원격 통로로 왔으면 그 서버의 이름 (허용 창의 머리글 "서버 …에서"), 아니면 null */
    public String server() { return io.server(); }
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
