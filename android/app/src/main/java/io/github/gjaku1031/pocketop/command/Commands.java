package io.github.gjaku1031.pocketop.command;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.FailureText;
import io.github.gjaku1031.pocketop.text.Texts;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;

/**
 * 명령 코어 (ADR-0070): Pocketop 의 설정·관리 명령을 한 곳에 모은다. 입구는 셋이고 같은 명령을 돈다 — 설정 화면({@link ScreenCalls}),
 * 게스트 명령 {@code pocketop}({@code command.CommandSocket}), 디버그 인텐트 {@code pocketop "<명령> <인자…>"}(개발 컴퓨터의 adb).
 * 부를 때마다 먼저 등급의 문({@link Gate})이 입구와 개발자 옵션을 보고, 위험한 명령({@link Command#isDangerous})은 어느 입구든 폰 모달의 '허용' 뒤에만 돈다.
 */
public final class Commands {
    static final String TAG = "PocketopCommand";

    private Map<String, Command> byName = new LinkedHashMap<>();
    private final Consumer<Commands> fill;
    /** 언어마다 채운 명령들: 터미널(영어)과 폰 화면(앱의 언어)이 같이 쓴다 ({@link Texts#inTerminal}) */
    private final Map<String, Map<String, Command>> byLanguage = new java.util.HashMap<>();

    private final Gate gate;
    /** 화면 밖에서 온 폰 허용 요청의 쏟아짐 막기: 입구마다 하나 (한 입구의 프로그램이 다른 입구의 허용을 막지 않게) */
    private final Map<Entrance, io.github.gjaku1031.pocketop.command.ApprovalLimit> approvals = new java.util.EnumMap<>(Entrance.class);

    /** 빈 목록: {@link #add} 로 채운다. 시험·문서 만들기용이라 개발자 옵션이 켜진 것으로 본다 ({@link Gate#DEVELOPER_ON}) */
    public Commands() { this(null, Gate.DEVELOPER_ON); }

    /**
     * 코어를 만들고 지금 앱의 언어로 명령을 넣는다 (잘못 적은 선언은 여기서 드러난다). 언어마다 한 벌씩 만들어 둔다.
     *
     * @param fill 명령을 넣는 일. 제목·설명은 넣을 때의 언어로 굳으므로, 켜진 채 앱의 언어가 바뀌면 다시 불러 새로 만든다
     * @param gate 등급의 문. 부를 때마다 {@link #run} 이 묻는다
     */
    public Commands(Consumer<Commands> fill, Gate gate) {
        this.fill = fill;
        this.gate = gate;
        table();   // 명령을 잘못 적었으면 처음 부를 때가 아니라 바로 안다
    }

    /** @return 이 코어의 등급 문 (도움말이 지금 부를 수 있는 것을 가를 때) */
    public Gate gate() { return gate; }

    private synchronized Map<String, Command> table() {
        if (fill == null) return byName;
        String now = Texts.get(R.string.language_tag);
        Map<String, Command> t = byLanguage.get(now);
        if (t == null) {
            Commands next = new Commands(null, gate);
            fill.accept(next);
            t = next.byName;
            byLanguage.put(now, t);
        }
        return t;
    }
    /** {@link Command#inTurn} 명령의 줄 (온 차례로) */
    private final ReentrantLock turn = new ReentrantLock(true);

    /** 명령줄 이름의 꼴: 소문자·숫자·- 낱말을 빈칸 하나로 */
    private static final java.util.regex.Pattern CLI = java.util.regex.Pattern.compile("[a-z0-9-]+( [a-z0-9-]+)*");

    /**
     * 명령을 넣는다. 선언이 어긋나면 바로 던진다: 몸통·등급이 없음, 이름이 겹침, {@link Grade#PHONE} 과 {@link Command#dangerous} 가 어긋남,
     * 명령으로 두지 않는 일({@link NotCommands})을 화면 밖 등급으로 선언함.
     * @param c 다 적은 선언
     * @return 이 코어 (이어 넣기)
     */
    public Commands add(Command c) {
        if (c.body() == null) throw new IllegalArgumentException(c.name + ": 몸통 없음");
        Grade g = c.grade();
        if (g == null) throw new IllegalArgumentException(c.name + ": 등급 없음 (Command.grade)");
        if (c.isAskingItself() || (g != Grade.SCREEN && (g == Grade.PHONE) != c.isDangerous())) throw new IllegalArgumentException(c.name + ": 등급 " + g + " 과 위험 표시가 어긋남");
        if (!CLI.matcher(c.cli()).matches()) throw new IllegalArgumentException(c.name + ": 명령줄 이름의 꼴이 틀림: " + c.cli());
        if (g != Grade.SCREEN && NotCommands.match(java.util.Arrays.asList(c.cli().split(" "))) != null)
            throw new IllegalArgumentException(c.name + ": 명령으로 두지 않는 일은 Grade.SCREEN 으로만 선언한다");
        for (Command o : byName.values())
            if (c.cli().equals(o.cli())) throw new IllegalArgumentException("같은 명령줄 이름: " + c.cli());
        if (byName.put(c.name, c) != null) throw new IllegalArgumentException("같은 이름의 명령: " + c.name);
        return this;
    }

    /**
     * 선언 이름으로 명령을 찾는다.
     *
     * @param name 선언 이름 ({@code settings_set})
     * @return 명령, 없으면 null
     */
    public Command find(String name) { return table().get(name); }
    /** @return 넣은 명령 모두 (바꿀 수 없는 목록, 차례는 정하지 않는다) */
    public Collection<Command> all() { return Collections.unmodifiableCollection(table().values()); }

    /**
     * 명령을 돈다: 인자 확인 → 할 수 있는지 → 위험하면 폰 허용 → 몸통. 예외는 사용자 글 한 줄로 바꾼다 (원문은 로그: 예외 글은 사람이 읽을 글이 아니다).
     * 부른 스레드에서 끝까지 돈다 (오래 걸리는 명령을 다른 스레드로 돌릴지는 입구가 정한다)
     *
     * @param call 부름 (명령·인자·부른 쪽의 길)
     * @return 부른 쪽에 줄 답. 예외를 던지지 않는다
     */
    public Reply run(Call call) {
        Command c = call.command;
        Reply refused = gate.refuse(c, call.entrance());
        if (refused != null) return refused;
        try {
            String missing = missing(c, call.args);
            if (missing != null) return Reply.fail(Texts.get(R.string.cmd_missing, c.usage(), missing), Exit.USAGE);
            String why = c.check() == null ? null : c.check().text(call);
            if (why != null) return Reply.fail(why);
            if (c.asksPhone(call)) {
                // 서버(원격 통로)에서는 폰에 허용 창을 띄우지 않는다: 허용 표시가 있는 명령이라도 이 부름이 물어야 하면 거절한다 (docs/REMOTE.md)
                if (call.entrance() == Entrance.REMOTE) return Reply.fail(Texts.get(R.string.gate_not_from_server, c.cli()), Exit.NOT_FROM_SERVER);
                // 화면 밖에서 온 허용 요청은 한 번에 하나, 잇단 거절 뒤에는 잠깐 묻지 않는다 (ApprovalLimit)
                // 창에 다 보일 수 없는 인자는 받지 않는다: 허용한 것과 실행되는 것이 같게 (리뷰 B4 권고)
                String tooLong = tooLongArg(call);
                if (tooLong != null) return Reply.fail(Texts.get(R.string.ask_arg_long, tooLong, SHOWN_MAX), Exit.USAGE);
                io.github.gjaku1031.pocketop.command.ApprovalLimit limit = call.entrance() == Entrance.SCREEN ? null : approvals(call.entrance());
                if (limit != null) {
                    String busy = limit.take(c.title);
                    if (busy != null) return Reply.fail(busy, Exit.TOO_OFTEN);
                }
                Boolean allowed = null;
                try {
                    call.progress(Texts.get(R.string.ask_waiting, c.title));
                    // 허용 창은 폰 화면의 글: 터미널에서 불렀어도 앱의 언어로 (같은 명령의 그 언어 선언)
                    Command onPhone = Texts.onPhone(() -> sameIn(c));
                    String text = Texts.onPhone(() -> approvalText(call, onPhone));
                    // 기다리는 줄은 폰 머리줄(폰의 언어)과 pocketop status(터미널, 영어)가 같이 본다: 읽는 쪽이 고른다
                    Object waiting = call.entrance() == Entrance.SCREEN ? null
                            : CommandStatus.beginWait(() -> Texts.get(R.string.ask_wait_allow, Texts.terminal() ? c.title : onPhone.title));
                    try { allowed = call.io().approveOnPhone(onPhone.title, text); }
                    finally { if (waiting != null) CommandStatus.endWait(waiting); }
                } finally {
                    if (limit != null) limit.done(allowed);
                }
                if (!allowed) return Reply.fail(Texts.get(R.string.ask_denied, c.title, Phone.WAIT_MINUTES), Exit.DENIED);
            }
            // 원격 통로가 그새 닫혔다 (허용을 기다리는 동안 시간 한도·닫기): 닫힌 통로의 부름은 돌지 않는다 (리뷰 R2)
            if (!call.io().live()) return Reply.fail(Texts.get(R.string.remote_gone, c.title));
            if (!c.isInTurn()) return c.body().run(call);
            turn.lockInterruptibly();   // 허용을 받은 뒤에 줄을 선다: 사람을 기다리는 동안 다른 설정이 막히지 않게
            try { return c.body().run(call); } finally { turn.unlock(); }
        } catch (Call.BadArgs e) {
            return Reply.fail(e.text, e.exit);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Reply.fail(Texts.get(R.string.cmd_stopped, c.title));
        } catch (Exception e) {
            return Reply.fail(FailureText.of(TAG, Texts.get(R.string.cmd_failed, c.title), e));
        }
    }

    private static String missing(Command c, JSONObject args) {
        for (Command.Param p : c.params()) if (p.required && (!args.has(p.name) || args.isNull(p.name))) return p.name;
        return null;
    }

    /** 허용 창에 보이는 글 인자 하나의 글자 수 상한. 위험한 명령은 넘는 인자를 받지 않는다 */
    static final int SHOWN_MAX = 200;

    /** @return 이 입구의 허용 한도 (처음이면 만든다) */
    private synchronized io.github.gjaku1031.pocketop.command.ApprovalLimit approvals(Entrance from) {
        return approvals.computeIfAbsent(from, e -> new io.github.gjaku1031.pocketop.command.ApprovalLimit(() -> System.nanoTime() / 1_000_000));
    }

    /** @return {@link #SHOWN_MAX} 글자를 넘는 글 인자의 이름. 없으면 null */
    private static String tooLongArg(Call call) {
        for (java.util.Iterator<String> it = call.args.keys(); it.hasNext(); ) {
            String k = it.next();
            Object v = call.args.opt(k);
            if (v instanceof String && ((String) v).codePointCount(0, ((String) v).length()) > SHOWN_MAX) return k;
        }
        return null;
    }

    /**
     * 폰 허용 창의 글: 누가 무엇을 어떤 값으로 하려는지. 인자는 모두 {@link #shown} 을 지나 앱의 글과 눈으로 갈린다:
     * 게스트가 줄바꿈·방향 바꾸는 글자를 넣어 창에 앱의 글처럼 보이는 줄을 지어 넣지 못한다 (리뷰 B4).
     * 명령의 경고 글({@link Command#warn})도 다듬은 인자로 그린다.
     */
    /** @return 지금 언어로 채운 같은 이름의 명령 (없으면 c) */
    private Command sameIn(Command c) {
        Command x = fill == null ? null : table().get(c.name);
        return x == null ? c : x;
    }

    private static String approvalText(Call call, Command c) throws Exception {
        JSONObject shownArgs = new JSONObject();
        for (java.util.Iterator<String> it = call.args.keys(); it.hasNext(); ) {
            String k = it.next();
            Object v = call.args.opt(k);
            // 글 인자만 다듬는다: 정수·참거짓 인자가 글로 왔으면 그대로 두어 경고 글이 수로 읽게
            boolean text = false;
            for (Command.Param p : c.params()) if (p.name.equals(k)) text = "string".equals(p.type);
            shownArgs.put(k, text && v instanceof String && !((String) v).trim().isEmpty() ? shown(v) : v);
        }
        if (c.warning() == null) return approvalText(c, call.args, call.entrance());
        return head(c, call.entrance()) + "\n\n" + c.warning().text(call.withArgs(shownArgs));
    }

    /** 누가 하려는지: 사람, 우분투의 프로그램, adb. 앱은 어느 프로그램이 불렀는지 모른다. 원격 통로(서버)의 부름은 묻지 않고 거절하므로 여기 오지 않는다 */
    private static String head(Command c, Entrance from) {
        if (from == Entrance.SCREEN) return Texts.get(R.string.ask_text_hand, c.title);
        return Texts.get(from == Entrance.ADB ? R.string.ask_text_adb : R.string.ask_text, c.title);
    }

    static String approvalText(Command c, JSONObject args, boolean byHand) { return approvalText(c, args, byHand ? Entrance.SCREEN : Entrance.GUEST); }

    /** 폰 모달에 보일 글: 무엇을 어떤 값으로 하려는지 (인자는 비밀이 아니다 — 비밀값은 인자로 받지 않는다). 인자마다 따로 된 줄에 {@code 이름 = "값"} */
    static String approvalText(Command c, JSONObject args, Entrance from) {
        StringBuilder sb = new StringBuilder(head(c, from));
        for (Command.Param p : c.params()) {
            if (!args.has(p.name) || args.isNull(p.name)) continue;
            sb.append('\n').append(p.name).append(" = ").append(shown(args.opt(p.name)));
        }
        return sb.toString();
    }

    /**
     * 허용 창에 넣는 인자 값 하나. 글이면 큰따옴표로 감싸고, 줄바꿈·제어 문자·방향 바꾸는 글자(RTL override 등)·줄 나눔 글자는
     * {@code \n}·{@code \u202E} 처럼 보이는 꼴로 바꾼다. 자르지 않는다 (위험한 명령은 긴 인자를 미리 거절한다). 글이 아니면(수·참거짓) 그대로.
     * @param v 인자 값 (null 이면 "null")
     * @return 한 줄로 보이는 글
     */
    public static String shown(Object v) {
        if (!(v instanceof String)) return String.valueOf(v);
        String s = (String) v;
        StringBuilder sb = new StringBuilder("\"");
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            i += Character.charCount(cp);
            switch (cp) {
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                default:
                    int type = Character.getType(cp);
                    if (Character.isISOControl(cp) || type == Character.FORMAT || type == Character.LINE_SEPARATOR || type == Character.PARAGRAPH_SEPARATOR
                            || type == Character.SURROGATE || type == Character.PRIVATE_USE || type == Character.UNASSIGNED)
                        sb.append(String.format(java.util.Locale.ROOT, "\\u%04X", cp));
                    else sb.appendCodePoint(cp);
            }
        }
        return sb.append('"').toString();
    }

    // ================= 명령줄 읽기 =================

    /** 글 한 줄이나 argv 에서 읽은 명령과 인자. 못 읽었으면 command 가 null 이고 error 에 답, exit 에 끝 */
    public static final class Parsed {
        public final Command command;
        public final JSONObject args;
        public final String error;
        /** 못 읽은 까닭의 끝 ({@link Exit#USAGE}·{@link Exit#NOT_A_COMMAND}). 읽었으면 {@link Exit#OK} */
        public final Exit exit;

        Parsed(Command command, JSONObject args, String error, Exit exit) { this.command = command; this.args = args; this.error = error; this.exit = exit; }

        static Parsed fail(String error, Exit exit) { return new Parsed(null, null, error, exit); }
    }

    /**
     * 디버그 인텐트의 글 한 줄 ({@code settings set textSize 28}): 빈칸으로 나눠({@link #words}, 따옴표로 묶으면 한 낱말) {@link #parse(List)} 로.
     * @param line 명령 줄 (null 이면 빈 줄)
     * @return 읽은 것. 던지지 않는다
     */
    public Parsed parse(String line) { return parse(words(line == null ? "" : line.trim())); }

    /**
     * 명령줄 낱말들을 읽는다 (게스트 명령의 argv 그대로, adb 는 나눈 줄).
     * 명령은 앞의 낱말들을 빈칸으로 이은 것 중 가장 긴 명령줄 이름 ({@link Command#cli}).
     * 인자는 {@code 이름=값}·{@code --이름 값}·{@code --이름=값} 이거나, 이름 없이 주면 명령이 적은 차례대로. 마지막 인자는 남은 낱말을 빈칸으로 이어 다 받는다.
     * 참·거짓 인자는 {@code --이름} 만으로 참이다. 값은 글 그대로 넘기고 숫자·참거짓은 몸통이 {@link Call#integer}·{@link Call#bool} 로 읽는다.
     * @param words 낱말들 (비어 있으면 쓰는 법)
     * @return 읽은 것. 던지지 않는다
     */
    public Parsed parse(List<String> words) {
        if (words.isEmpty()) return Parsed.fail(Texts.get(R.string.cli_usage), Exit.USAGE);
        NotCommands.Item not = NotCommands.match(words);
        if (not != null) return Parsed.fail(NotCommands.why(not), Exit.NOT_A_COMMAND);
        Command c = null;
        int used = 0;
        for (int n = Math.min(4, words.size()); n >= 1 && c == null; n--) {
            String name = String.join(" ", words.subList(0, n));
            for (Command x : table().values()) if (name.equals(x.cli())) { c = x; used = n; break; }
        }
        if (c == null) return Parsed.fail(Texts.get(R.string.cli_unknown, words.get(0)), Exit.USAGE);
        JSONObject args = new JSONObject();
        List<Command.Param> ps = c.params();
        int next = 0;
        try {
            for (int i = used; i < words.size(); i++) {
                String w = words.get(i);
                if (flag(ps, w)) {   // 이 명령의 인자 이름이 아닌 --낱말은 값으로 본다 (예: 확장 id)
                    String flag = w.substring(2);
                    int eq = flag.indexOf('=');
                    Command.Param named = param(ps, (eq > 0 ? flag.substring(0, eq) : flag).replace('-', '_'));
                    if (eq > 0) args.put(named.name, flag.substring(eq + 1));
                    else if (named.type.equals("boolean")) args.put(named.name, "true");
                    else if (i + 1 < words.size()) args.put(named.name, words.get(++i));
                    else return Parsed.fail(Texts.get(R.string.cmd_missing, c.usage(), named.name), Exit.USAGE);
                    continue;
                }
                int eq = w.indexOf('=');
                Command.Param named = eq > 0 ? param(ps, w.substring(0, eq)) : null;
                if (named != null) { args.put(named.name, w.substring(eq + 1)); continue; }
                while (next < ps.size() && (args.has(ps.get(next).name) || ps.get(next).named)) next++;
                if (next >= ps.size()) return Parsed.fail(Texts.get(R.string.cli_too_many, c.usage(), w), Exit.USAGE);
                Command.Param p = ps.get(next++);
                // 마지막 인자는 남은 낱말을 다 받는다
                boolean last = true;
                for (int k = next; k < ps.size(); k++) if (!ps.get(k).named && !args.has(ps.get(k).name)) last = false;
                if (!last) { args.put(p.name, w); continue; }
                int end = i;   // 남은 낱말을 다 받되, 뒤에 이름으로 준 인자(--이름)가 있으면 거기까지
                while (end < words.size() && !flag(ps, words.get(end))) end++;
                args.put(p.name, String.join(" ", words.subList(i, end)));
                i = end - 1;
            }
        } catch (JSONException e) { throw new IllegalStateException(e); }
        return new Parsed(c, args, null, Exit.OK);
    }

    /** 이 명령의 인자를 이름으로 주는 낱말인가 ({@code --이름}·{@code --이름=값}) */
    private static boolean flag(List<Command.Param> ps, String w) {
        if (!w.startsWith("--") || w.length() <= 2) return false;
        String f = w.substring(2);
        int eq = f.indexOf('=');
        return param(ps, (eq > 0 ? f.substring(0, eq) : f).replace('-', '_')) != null;
    }

    private static Command.Param param(List<Command.Param> ps, String name) {
        for (Command.Param p : ps) if (p.name.equals(name)) return p;
        return null;
    }

    /**
     * 빈칸으로 나눈다. 따옴표("…"·'…') 안의 빈칸은 나누지 않는다 (adb 로 온 명령 한 줄).
     * @param s 줄 (null 이 아니다)
     * @return 낱말들 (빈 줄이면 빈 목록)
     */
    public static List<String> words(String s) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        char quote = 0;
        boolean any = false;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (quote != 0) {
                if (ch == quote) quote = 0; else cur.append(ch);
            } else if (ch == '"' || ch == '\'') {
                quote = ch; any = true;
            } else if (Character.isWhitespace(ch)) {
                if (cur.length() > 0 || any) { out.add(cur.toString()); cur.setLength(0); any = false; }
            } else cur.append(ch);
        }
        if (cur.length() > 0 || any) out.add(cur.toString());
        return out;
    }

    /**
     * {@link #phoneIo(Phone, Entrance, Consumer)} 의 adb 입구.
     *
     * @param phone    폰 모달로 묻는 길
     * @param progress 진행 한 줄을 받는 것 (adb 입구는 로그)
     * @return 입구가 {@link Entrance#ADB} 인 길
     */
    public static Call.Io phoneIo(Phone phone, Consumer<String> progress) { return phoneIo(phone, Entrance.ADB, progress); }

    /**
     * 화면 밖의 부름(게스트 명령·디버그 인텐트)의 길: 사람에게 묻는 것은 모두 폰 모달로, 진행은 progress 로.
     * 그만두라는 신호는 없다 (부른 쪽이 끊겨도 끝까지 돈다)
     * @param phone    폰 모달로 묻는 길
     * @param from     입구 ({@link Entrance#GUEST}·{@link Entrance#ADB})
     * @param progress 진행 한 줄. 명령이 도는 스레드에서 불린다
     * @return 이 부름의 길
     */
    public static Call.Io phoneIo(Phone phone, Entrance from, Consumer<String> progress) { return phoneIo(phone, from, null, progress); }

    /**
     * {@link #phoneIo(Phone, Entrance, Consumer)} 에 부른 서버의 이름을 더한 것 (원격 통로)
     * @param phone    폰 모달로 묻는 길
     * @param from     입구
     * @param server   서버의 이름 (허용 창의 머리글 "서버 …에서"). 없으면 null
     * @param progress 진행 한 줄
     * @return 이 부름의 길
     */
    public static Call.Io phoneIo(Phone phone, Entrance from, String server, Consumer<String> progress) { return phoneIo(phone, from, server, () -> true, progress); }

    /**
     * {@link #phoneIo(Phone, Entrance, String, Consumer)} 에 들어온 길이 아직 열려 있는지 묻는 것을 더한 것 (원격 통로)
     * @param phone    폰 모달로 묻는 길
     * @param from     입구
     * @param server   서버의 이름. 없으면 null
     * @param live     들어온 통로가 아직 열려 있으면 true (몸통 바로 전에 묻는다)
     * @param progress 진행 한 줄
     * @return 이 부름의 길
     */
    public static Call.Io phoneIo(Phone phone, Entrance from, String server, java.util.function.BooleanSupplier live, Consumer<String> progress) {
        return new Call.Io() {
            @Override public Entrance entrance() { return from; }
            @Override public String server() { return server; }
            @Override public boolean live() { return live.getAsBoolean(); }
            @Override public void progress(String text) { progress.accept(text); }
            // 기다리는 줄(CommandStatus)은 두 언어로 글을 만들 수 있는 쪽이 단다: 허용은 Commands.run, 비밀값은 Call.secret
            @Override public boolean approveOnPhone(String title, String message) throws InterruptedException, java.io.IOException { return phone.approve(title, message); }
            @Override public char[] secret(String title, String hint) throws InterruptedException, java.io.IOException {
                // 서버(원격 통로)에서는 폰에 입력 창을 띄우지 않는다 (허용 목록에 비밀값을 묻는 명령은 없다: 남은 길을 막는 둘째 문)
                if (from == Entrance.REMOTE) return null;
                return phone.secret(title, hint);
            }
        };
    }
}
