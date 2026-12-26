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
        /**
         * 진행 한 줄을 부른 쪽에 낸다 (게스트 명령은 표준 오류, 디버그 인텐트는 로그). 명령의 뒷 스레드에서 불린다.
         *
         * @param text 한 줄 (부른 쪽의 언어로 이미 꺼낸 글)
         */
        void progress(String text);
        /**
         * 폰 모달의 '허용/거절' 로 묻는다 (위험한 명령의 관문). 사람이 답하거나 창이 닫힐 때까지 막는다.
         *
         * @param title   창 제목 (앱의 언어)
         * @param message 창 본문: 무엇을 하는 명령인지
         * @return '허용' 을 눌렀으면 true, 거절·시간 넘음·닫힘은 false
         * @throws InterruptedException 기다리는 동안 스레드가 끊겼다
         * @throws java.io.IOException  폰 쪽에 묻지 못했다 (부른 길이 닫힘 등)
         */
        boolean approveOnPhone(String title, String message) throws InterruptedException, java.io.IOException;
        /** @return 어느 입구로 들어왔는가. 등급({@link io.github.gjaku1031.pocketop.command.Gate})이 이것으로 갈린다. null 이 아니다 */
        Entrance entrance();
        /**
         * 설정 화면에서 사람이 손으로 불렀는가 (모달의 글이 '우분투의 프로그램이' 가 아니다).
         *
         * @return 입구가 {@link Entrance#SCREEN} 이면 true
         */
        default boolean byHand() { return entrance() == Entrance.SCREEN; }
        /**
         * 사람이 시스템 파일 창에서 고른 파일의 주소. 명령의 인자로는 받지 않는다: 부른 프로그램이 앱이 열 수 있는 아무 주소나 줄 수 없게.
         *
         * @return content:// 주소, 고른 것이 없으면 null
         */
        default String picked() { return null; }
        /**
         * 원격 통로({@link Entrance#REMOTE})로 왔으면 그 서버의 이름 (폰이 연 ~/.ssh/config 의 Host, 서버가 보낸 값이 아니다).
         *
         * @return 서버 이름, 원격이 아니면 null
         */
        default String server() { return null; }
        /** @return 이 부름이 들어온 길이 아직 열려 있는가. 원격 통로가 닫혔으면 false: 폰 허용을 기다리던 부름도 돌지 않는다 */
        default boolean live() { return true; }
        /**
         * 비밀값을 폰 모달로만 받는다 (부른 프로그램을 거치지 않는다). 사람이 넣거나 창이 닫힐 때까지 막는다.
         *
         * @param title 창 제목 (앱의 언어)
         * @param hint  입력 칸 안내 (앱의 언어)
         * @return 받은 값 (받은 쪽이 다 쓰면 지운다), 받지 못하면 null
         * @throws InterruptedException 기다리는 동안 스레드가 끊겼다
         * @throws java.io.IOException  폰 쪽에 묻지 못했다
         */
        char[] secret(String title, String hint) throws InterruptedException, java.io.IOException;
    }

    public final Command command;
    public final JSONObject args;
    private final Io io;
    /** 확인({@link Command#check})이 고른 것. 허용 창의 글과 몸통이 같은 것을 본다 */
    private Object kept;

    /**
     * 부름 하나를 만든다. {@link Commands#run} 이 인자를 확인하기 전에 만든다.
     *
     * @param command 부른 명령
     * @param args    인자 (이름 → 값). 값은 글·수·참거짓이 섞여 온다
     * @param io      부른 쪽·사람과 주고받는 길
     */
    public Call(Command command, JSONObject args, Io io) { this.command = command; this.args = args; this.io = io; }

    /** 같은 입구·같은 폰으로 인자만 바꾼 부름 (허용 창에 다듬은 인자를 보일 때, {@link Commands}) */
    Call withArgs(JSONObject other) {
        Call c = new Call(command, other, io);
        c.kept = kept;
        return c;
    }

    /**
     * 확인에서 고른 것을 적어 둔다: 사람이 허용 창에서 본 바로 그것을 몸통이 쓰게 (허용을 기다리는 동안 목록이 바뀐다)
     *
     * @param o 고른 것
     */
    void keep(Object o) { kept = o; }

    /** @return {@link #keep} 이 적은 것, 없으면 null */
    Object kept() { return kept; }

    /**
     * 글 인자를 앞뒤 빈칸을 떼고 꺼낸다.
     *
     * @param name 인자 이름
     * @return 값, 없거나 null 이면 ""
     */
    public String str(String name) { return args.isNull(name) ? "" : args.optString(name, "").trim(); }
    /**
     * 인자가 주어졌는가 (JSON null 은 주지 않은 것으로 친다).
     *
     * @param name 인자 이름
     * @return 있고 null 이 아니면 true
     */
    public boolean has(String name) { return args.has(name) && !args.isNull(name); }
    /**
     * 정수 인자. 수로 왔거나 수로 읽히는 글이면 된다.
     *
     * @param name 인자 이름
     * @param def  없을 때의 값
     * @return 값, 없으면 def
     * @throws BadArgs 숫자가 아니다 (부른 쪽에 보일 글을 담는다)
     */
    public int integer(String name, int def) {
        if (!has(name)) return def;
        Object v = args.opt(name);
        if (v instanceof Number) return ((Number) v).intValue();
        try { return Integer.parseInt(String.valueOf(v).trim()); }
        catch (NumberFormatException e) { throw new BadArgs(Texts.get(R.string.cmd_integer, name, v)); }
    }
    /**
     * 참·거짓 인자. true/false, on/off, 1/0, yes/no 를 받는다 (대소문자 무시).
     *
     * @param name 인자 이름
     * @param def  없을 때의 값
     * @return 값, 없으면 def
     * @throws BadArgs 그 밖의 값이다
     */
    public boolean bool(String name, boolean def) {
        if (!has(name)) return def;
        Object v = args.opt(name);
        if (v instanceof Boolean) return (Boolean) v;
        String s = String.valueOf(v).trim().toLowerCase(java.util.Locale.ROOT);
        if (s.equals("true") || s.equals("on") || s.equals("1") || s.equals("yes")) return true;
        if (s.equals("false") || s.equals("off") || s.equals("0") || s.equals("no")) return false;
        throw new BadArgs(Texts.get(R.string.cmd_bool, name, v));
    }

    /**
     * 진행 한 줄을 부른 쪽에 낸다 ({@link Io#progress}).
     *
     * @param text 한 줄 (부른 쪽의 언어로 이미 꺼낸 글)
     */
    public void progress(String text) { io.progress(text); }
    /**
     * 폰 모달로 비밀값을 받는다. 창의 글은 폰 화면의 글이라 명령줄에서 불렀어도 앱의 언어로 꺼낸다 ({@link Texts#onPhone}).
     * @param title    창 제목의 글
     * @param hint     입력 칸 안내의 글
     * @param hintArgs 안내에 끼울 값
     * @return 받은 값 (받은 쪽이 다 쓰고 지운다), 받지 못하면 null
     * @throws InterruptedException 기다리는 동안 스레드가 끊겼다
     * @throws java.io.IOException  폰 쪽에 묻지 못했다
     */
    public char[] secret(int title, int hint, Object... hintArgs) throws InterruptedException, java.io.IOException {
        String t = Texts.onPhone(() -> Texts.get(title)), h = Texts.onPhone(() -> Texts.get(hint, hintArgs));
        // 기다리는 줄은 폰 머리줄과 pocketop status 가 같이 본다: 읽는 쪽의 언어로 (결정 128)
        Object waiting = entrance() == Entrance.SCREEN || entrance() == Entrance.REMOTE ? null
                : CommandStatus.beginWait(() -> Texts.get(R.string.ask_wait_secret, Texts.get(title)));
        try { return io.secret(t, h); }
        finally { if (waiting != null) CommandStatus.endWait(waiting); }
    }
    /**
     * 설정 화면에서 사람이 손으로 불렀는가 ({@link Io#byHand}).
     *
     * @return 손으로 불렀으면 true
     */
    public boolean byHand() { return io.byHand(); }
    /** @return 이 부름이 들어온 입구 */
    public Entrance entrance() { return io.entrance(); }
    /**
     * 사람이 시스템 파일 창에서 고른 파일의 주소 ({@link Io#picked}).
     *
     * @return content:// 주소, 없으면 null
     */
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
        /**
         * 쓰는 법이 틀린 인자 ({@link Exit#USAGE}).
         *
         * @param userText 사용자에게 보일 한 줄 (앱의 언어)
         */
        public BadArgs(String userText) { this(userText, Exit.USAGE); }
        /**
         * 끝 코드를 골라 만든다.
         *
         * @param userText 사용자에게 보일 한 줄 (앱의 언어)
         * @param exit     {@link Exit#OK} 가 아닌 끝
         */
        public BadArgs(String userText, Exit exit) { super(userText); text = userText; this.exit = exit; }
    }
}
