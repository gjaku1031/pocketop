package io.github.gjaku1031.pocketop.mcp;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.FailureText;
import io.github.gjaku1031.pocketop.text.NotShown;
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
 * 명령 코어 (#301·#302, ADR-0027): Pocketop 의 설정·관리 명령을 한 곳에 모은다. 입구는 셋이고 같은 명령을 돈다 — 설정 화면({@link ScreenCalls}),
 * MCP 도구({@link McpServer}, 게스트의 Claude Code)와 디버그 인텐트 {@code pocketop "<명령> <인자…>"}(개발 VM, {@link #runLine}).
 * 게스트가 망가져 MCP 에 닿지 못해도 VM 이 같은 명령으로 고친다 ({@code pocketop "settings reset"}).
 * 위험한 명령({@link Command#isDangerous})은 어느 입구든 폰 모달의 '허용' 뒤에만 돈다.
 */
public final class Commands {
    static final String TAG = "PocketopMcp";

    private Map<String, Command> byName = new LinkedHashMap<>();
    private final Consumer<Commands> fill;
    /** {@link #byName} 을 채운 언어 */
    private String language;

    /** 빈 목록: {@link #add} 로 채운다 */
    public Commands() { this(null); }

    /** @param fill 명령을 넣는 일. 제목·설명은 넣을 때의 언어로 굳으므로, 켜진 채 앱의 언어가 바뀌면 다시 불러 새로 만든다 */
    public Commands(Consumer<Commands> fill) {
        this.fill = fill;
        table();   // 명령을 잘못 적었으면 처음 부를 때가 아니라 바로 안다
    }

    private synchronized Map<String, Command> table() {
        if (fill == null) return byName;
        String now = Texts.get(R.string.language_tag);
        if (!now.equals(language)) {
            Commands next = new Commands();
            fill.accept(next);
            byName = next.byName;
            language = now;
        }
        return byName;
    }
    /** {@link Command#inTurn} 명령의 줄 (온 차례로) */
    private final ReentrantLock turn = new ReentrantLock(true);

    public Commands add(Command c) {
        if (c.body() == null) throw new IllegalArgumentException(c.name + ": 몸통 없음");
        if (byName.put(c.name, c) != null) throw new IllegalArgumentException("같은 이름의 명령: " + c.name);
        return this;
    }

    public Command find(String name) { return table().get(name); }
    public Collection<Command> all() { return Collections.unmodifiableCollection(table().values()); }

    /**
     * 명령을 돈다: 인자 확인 → 할 수 있는지 → 위험하면 폰 허용 → 몸통. 예외는 사용자 글 한 줄로 바꾼다 (원문은 로그, #288).
     * 부른 스레드에서 끝까지 돈다 (오래 걸리는 명령을 다른 스레드로 돌릴지는 입구가 정한다)
     */
    public Reply run(Call call) {
        Command c = call.command;
        try {
            String missing = missing(c, call.args);
            if (missing != null) return Reply.fail(Texts.get(R.string.cmd_missing, c.usage(), missing));
            String why = c.check() == null ? null : c.check().text(call);
            if (why != null) return Reply.fail(why);
            if (c.isDangerous() && !c.isAskingItself()) {
                call.progress(Texts.get(R.string.ask_waiting, c.title));
                if (!call.io().approveOnPhone(c.title, approvalText(call)))
                    return Reply.fail(Texts.get(R.string.ask_denied, c.title, Phone.WAIT_MINUTES));
            }
            if (!c.isInTurn()) return c.body().run(call);
            turn.lockInterruptibly();   // 허용을 받은 뒤에 줄을 선다: 사람을 기다리는 동안 다른 설정이 막히지 않게
            try { return c.body().run(call); } finally { turn.unlock(); }
        } catch (Call.BadArgs e) {
            return Reply.fail(e.text);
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

    private static String approvalText(Call call) throws Exception {
        Command c = call.command;
        if (c.warning() == null) return approvalText(c, call.args, call.byHand(), call.server());
        return head(c, call.byHand(), call.server()) + "\n\n" + c.warning().text(call);
    }

    /** 누가 하려는지: 사람, 우분투의 Claude, 서버의 에이전트 (#210) */
    private static String head(Command c, boolean byHand, String server) {
        return byHand ? Texts.get(R.string.ask_text_hand, c.title) : server != null ? Texts.get(R.string.ask_text_server, c.title, server) : Texts.get(R.string.ask_text, c.title);
    }

    static String approvalText(Command c, JSONObject args, boolean byHand) { return approvalText(c, args, byHand, null); }

    /** 폰 모달에 보일 글: 무엇을 어떤 값으로 하려는지 (인자는 비밀이 아니다 — 비밀값은 인자로 받지 않는다) */
    static String approvalText(Command c, JSONObject args, boolean byHand, String server) {
        StringBuilder sb = new StringBuilder(head(c, byHand, server));
        for (Command.Param p : c.params()) {
            if (!args.has(p.name) || args.isNull(p.name)) continue;
            String v = String.valueOf(args.opt(p.name));
            sb.append('\n').append(p.name).append(" = ").append(v.length() > 120 ? v.substring(0, 120) + "…" : v);
        }
        return sb.toString();
    }

    // ================= 디버그 인텐트의 글 한 줄 =================

    /** 글 한 줄에서 읽은 명령과 인자. 못 읽었으면 command 가 null 이고 error 에 답 */
    public static final class Parsed {
        public final Command command;
        public final JSONObject args;
        public final String error;

        Parsed(Command command, JSONObject args, String error) { this.command = command; this.args = args; this.error = error; }
    }

    /**
     * {@code settings set textSize 28} · {@code machine add name=dev host=192.0.2.2} 를 읽는다.
     * 명령 이름은 앞의 낱말들을 {@code _} 로 이은 것 중 가장 긴 것 ({@code settings set} → {@code settings_set}).
     * 인자는 {@code 이름=값} 이거나, 이름 없이 주면 명령이 적은 차례대로. 마지막 인자는 남은 글 전부를 받는다 (빈칸이 든 값).
     * 따옴표("…"·'…')로 묶으면 한 낱말이다. 값은 글 그대로 넘기고 숫자·참거짓은 몸통이 {@link Call#integer}·{@link Call#bool} 로 읽는다.
     */
    @NotShown("디버그 인텐트의 답")
    public Parsed parse(String line) {
        List<String> words = words(line == null ? "" : line.trim());
        if (words.isEmpty()) return new Parsed(null, null, "쓰는 법: pocketop \"<명령> <인자…>\" — 명령 목록은 pocketop \"help\"");
        Map<String, Command> all = table();
        Command c = null;
        int used = 0;
        for (int n = Math.min(4, words.size()); n >= 1; n--) {
            c = all.get(String.join("_", words.subList(0, n)));
            if (c != null) { used = n; break; }
        }
        if (c == null) return new Parsed(null, null, "모르는 명령: " + words.get(0) + " (명령 목록은 pocketop \"help\")");
        JSONObject args = new JSONObject();
        List<Command.Param> ps = c.params();
        int next = 0;
        try {
            for (int i = used; i < words.size(); i++) {
                String w = words.get(i);
                int eq = w.indexOf('=');
                Command.Param named = eq > 0 ? param(ps, w.substring(0, eq)) : null;
                if (named != null) { args.put(named.name, w.substring(eq + 1)); continue; }
                while (next < ps.size() && args.has(ps.get(next).name)) next++;
                if (next >= ps.size()) return new Parsed(null, null, "쓰는 법: " + c.usage() + " — 인자가 너무 많아요: " + w);
                Command.Param p = ps.get(next++);
                // 마지막 인자는 남은 낱말을 다 받는다
                boolean last = next == ps.size();
                args.put(p.name, last ? String.join(" ", words.subList(i, words.size())) : w);
                if (last) break;
            }
        } catch (JSONException e) { throw new IllegalStateException(e); }
        return new Parsed(c, args, null);
    }

    private static Command.Param param(List<Command.Param> ps, String name) {
        for (Command.Param p : ps) if (p.name.equals(name)) return p;
        return null;
    }

    /** 빈칸으로 나눈다. 따옴표 안의 빈칸은 나누지 않는다 */
    static List<String> words(String s) {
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
     * MCP 를 거치지 않는 부름(디버그 인텐트)의 길: 사람에게 묻는 것은 모두 폰 모달로, 진행은 progress 로.
     * 그만두라는 신호는 없다 (끝까지 돈다)
     */
    public static Call.Io phoneIo(Phone phone, Consumer<String> progress) {
        return new Call.Io() {
            @Override public void progress(String text) { progress.accept(text); }
            @Override public boolean cancelled() { return false; }
            @Override public boolean confirm(String title, String message) throws InterruptedException, java.io.IOException { return approveOnPhone(title, message); }
            @Override public boolean approveOnPhone(String title, String message) throws InterruptedException, java.io.IOException {
                Object waiting = McpStatus.beginWait(Texts.get(R.string.ask_wait_allow, title));
                try { return phone.approve(title, message); }
                finally { McpStatus.endWait(waiting); }
            }
            @Override public char[] secret(String title, String hint) throws InterruptedException, java.io.IOException {
                Object waiting = McpStatus.beginWait(Texts.get(R.string.ask_wait_secret, title));
                try { return phone.secret(title, hint); }
                finally { McpStatus.endWait(waiting); }
            }
        };
    }

    /** 명령 목록 한 줄씩 (디버그 인텐트 {@code pocketop "help"}) */
    @NotShown("디버그 인텐트의 답")
    public String help() {
        StringBuilder sb = new StringBuilder();
        for (Command c : table().values()) {
            sb.append(c.usage()).append(c.isDangerous() ? "  [폰 허용]" : "").append(c.run() == Command.Run.TASK ? "  [오래 걸림]" : c.run() == Command.Run.SCHEDULED ? "  [예약]" : "")
                    .append(" — ").append(c.title).append('\n');
        }
        return sb.toString().trim();
    }
}
