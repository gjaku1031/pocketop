package io.github.gjaku1031.pocketop.command;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.notify.Picture;
import io.github.gjaku1031.pocketop.text.Texts;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * 명령 한 번의 주고받기: 낱말들 → 명령 코어 → 답. 게스트 명령({@link CommandSocket})과 adb 입구({@code DebugCommands} 의 {@code pocketop} 키)가 같이 쓴다.
 * 스프링에 견주면 DispatcherServlet 의 자리다: 요청을 읽어 맞는 명령(핸들러)을 찾고, 문({@link Gate})을 지나 몸통을 돌리고, 답을 한 꼴로 만든다.
 * <p>
 * 줄 단위 JSON 의 꼴 (docs/COMMANDS.md "답의 꼴"):
 * <pre>
 * 요청   {"argv": ["settings", "get", "mouseSpeed"]}
 * 진행   {"progress": "폰에서 '허용' 대기 중"}            (0줄 이상)
 * 끝     {"ok": true, "exit": 0, "command": "settings get", "text": "…"}
 * </pre>
 * 명령은 부른 스레드에서 끝까지 돈다. 부른 쪽이 끊겨도 몸통은 끝까지 간다 (오래 걸리는 일이 반쯤에서 멈추지 않게).
 * 안드로이드 API 를 쓰지 않는다 (ExchangeTest).
 */
public final class Exchange {
    /** 답 한 줄을 보내는 길. 보내지 못하면(연결 끊김) IOException */
    public interface Out {
        /**
         * 답 한 줄을 보낸다.
         *
         * @param json JSON 한 줄 (줄바꿈 없이)
         * @throws IOException 보내지 못했다 (연결 끊김)
         */
        void line(String json) throws IOException;
    }

    /** 낱말 하나·전체 낱말 수의 상한: 가장 긴 낱말은 알림에 붙이는 그림의 내용이다 ({@code notify --icon}). 더 큰 것은 게스트 경로로 받는다 */
    static final int MAX_WORDS = 64, MAX_WORD = Picture.MAX_TEXT;

    private final Commands commands;
    private final Phone phone;
    private final Entrance from;
    /** 원격 통로로 왔으면 그 서버의 이름 (허용 창의 머리글). 아니면 null */
    private final String server;
    /** 들어온 길이 아직 열려 있는가 (원격 통로가 닫히면 false) */
    private final java.util.function.BooleanSupplier live;

    /**
     * 원격이 아닌 입구의 주고받기를 만든다.
     *
     * @param commands 명령 코어
     * @param phone    폰 모달로 묻는 길 (위험한 명령의 '허용', 비밀값)
     * @param from     이 주고받기가 들어온 입구 ({@link Entrance#GUEST}·{@link Entrance#ADB})
     */
    public Exchange(Commands commands, Phone phone, Entrance from) { this(commands, phone, from, null); }

    /**
     * 들어온 길이 늘 열려 있는 것으로 보는 주고받기를 만든다.
     *
     * @param commands 명령 코어
     * @param phone    폰 모달로 묻는 길
     * @param from     입구
     * @param server   원격 통로({@link Entrance#REMOTE})면 그 서버의 이름 (~/.ssh/config 의 Host), 아니면 null
     */
    public Exchange(Commands commands, Phone phone, Entrance from, String server) { this(commands, phone, from, server, () -> true); }

    /**
     * 주고받기를 만든다. 연결 하나에 하나다.
     *
     * @param commands 명령 코어
     * @param phone    폰 모달로 묻는 길
     * @param from     입구
     * @param server   원격 통로면 그 서버의 이름, 아니면 null
     * @param live     들어온 통로가 아직 열려 있으면 true. 닫혔으면 폰이 허용했어도 몸통을 돌지 않는다
     */
    public Exchange(Commands commands, Phone phone, Entrance from, String server, java.util.function.BooleanSupplier live) {
        this.commands = commands; this.phone = phone; this.from = from; this.server = server; this.live = live;
    }

    /** 읽은 명령의 명령줄 이름과 답 */
    public record Result(String command, Reply reply) { }

    /**
     * 낱말들을 읽어 명령을 돈다.
     * @param argv     명령줄 낱말들 ({@code pocketop} 다음부터)
     * @param progress 진행 한 줄. 명령이 도는 스레드에서 불린다
     * @return 명령 이름(못 읽었으면 null)과 답. 던지지 않는다
     */
    public Result run(List<String> argv, Consumer<String> progress) {
        // 터미널 글은 영어만 (결정 128): 읽기·도움말·답·오류를 이 스레드에서 영어로 만든다. 폰 화면에 보일 글은 코어가 다시 앱의 언어로
        if (from == Entrance.SCREEN) return runHere(argv, progress);
        return io.github.gjaku1031.pocketop.text.Texts.inTerminal(() -> runHere(argv, progress));
    }

    private Result runHere(List<String> argv, Consumer<String> progress) {
        Commands.Parsed p = commands.parse(argv);
        if (p.command == null) return new Result(null, Reply.fail(p.error, p.exit));
        Reply r = commands.run(new Call(p.command, p.args, Commands.phoneIo(phone, from, server, live, progress)));
        return new Result(p.command.cli(), r);
    }

    /**
     * 요청 한 줄을 읽어 돌고 진행과 끝을 보낸다.
     * @param request 요청 JSON 한 줄
     * @param out     답을 보내는 길. 진행을 보내다 끊기면 진행만 버리고 명령은 끝까지 돈다
     * @throws IOException 끝 줄을 보내지 못함 (부른 쪽이 먼저 끊겼다)
     */
    public void handle(String request, Out out) throws IOException {
        List<String> argv;
        try {
            argv = argv(request);
        } catch (JSONException | IllegalArgumentException e) {
            out.line(end(null, Texts.inTerminal(() -> Reply.fail(Texts.get(R.string.cli_bad_request), Exit.USAGE))));
            return;
        }
        boolean[] gone = {false};
        Result r = run(argv, text -> {
            if (gone[0]) return;
            try { out.line(progress(text)); } catch (IOException e) { gone[0] = true; }
        });
        out.line(end(r.command(), r.reply()));
    }

    /** 요청의 낱말들. 꼴이 틀리면 JSONException·IllegalArgumentException */
    static List<String> argv(String request) throws JSONException {
        JSONArray a = new JSONObject(request).getJSONArray("argv");
        if (a.length() > MAX_WORDS) throw new IllegalArgumentException("낱말이 너무 많음: " + a.length());
        List<String> out = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) {
            String w = a.getString(i);
            if (w.length() > MAX_WORD) throw new IllegalArgumentException("낱말이 너무 김: " + w.length());
            out.add(w);
        }
        return out;
    }

    /** @return 진행 한 줄의 JSON */
    static String progress(String text) {
        try { return new JSONObject().put("progress", text).toString(); }
        catch (JSONException e) { throw new IllegalStateException(e); }
    }

    /**
     * @param command 명령줄 이름 (못 읽었으면 null)
     * @param r       답
     * @return 끝 한 줄의 JSON
     */
    static String end(String command, Reply r) {
        try {
            JSONObject o = new JSONObject().put("ok", !r.error).put("exit", r.exit.code).put("text", r.text);
            if (command != null) o.put("command", command);
            return o.toString();
        } catch (JSONException e) { throw new IllegalStateException(e); }
    }
}
