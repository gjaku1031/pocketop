package io.github.gjaku1031.pocketop.mcp;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.text.Texts;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

/**
 * Pocketop MCP 서버의 프로토콜 (#301·#302, ADR-0027). 전송과 상관없이 JSON-RPC 한 줄을 받아 한 줄을 낸다 ({@link Connection}):
 * 운영은 유닉스 소켓 {@code /run/pocketop/mcp.sock}({@link McpSocket}) 뒤에 게스트의 다리 {@code pocketop-mcp} 가 stdio 로 잇는다.
 * 안드로이드 API 를 쓰지 않는다 (McpServerTest 가 가짜 명령·가짜 폰으로 돌린다).
 * <p>
 * 판: MCP 2026-07-28 (핸드셰이크 없이 요청마다 {@code _meta} 에 판·클라이언트 capability, {@code server/discover}).
 * 옛 {@code initialize}(2025-11-25 이하)로 붙는 클라이언트도 받되 도구 호출만 한다 (Task·Elicitation 없음).
 * <ul>
 * <li>Tasks (확장 {@code io.modelcontextprotocol/tasks}): 오래 걸리는 명령({@link Command.Run#TASK})은 클라이언트가 확장을
 *     선언했을 때만 task 로 답하고({@code resultType:"task"}), 아니면({@code claude -p}) 끝까지 하고 답한다.</li>
 * <li>Elicitation: 서버는 요청을 보내지 못한다. {@code tools/call} 의 답으로 {@code input_required} 를 주고 클라이언트가 답을 실어
 *     다시 부른다 (MRTR). 그동안 명령의 스레드는 멈춰 기다린다 — {@code requestState} 가 그 부름({@link Run})을 가리킨다.
 *     Task 안에서는 {@code tasks/get} 의 {@code inputRequests} → {@code tasks/update}.</li>
 * <li>Skills over MCP (확장 {@code io.modelcontextprotocol/skills}): {@code skills/list}·{@code skills/get}·{@code resources/read}.</li>
 * </ul>
 * 도는 부름은 연결이 아니라 서버가 쥔다: 다리가 끊겼다 다시 붙어도 Task 는 이어서 물을 수 있다 (Pocketop 프로세스가 사는 동안).
 */
public final class McpServer {
    public static final String MODERN = "2026-07-28";
    /** 옛 핸드셰이크로 받아 주는 판 (앞의 것이 기본) */
    static final List<String> LEGACY = Arrays.asList("2025-11-25", "2025-06-18", "2025-03-26", "2024-11-05");
    static final String META_VERSION = "io.modelcontextprotocol/protocolVersion", META_CAPS = "io.modelcontextprotocol/clientCapabilities",
            META_SERVER = "io.modelcontextprotocol/serverInfo";
    static final String EXT_TASKS = "io.modelcontextprotocol/tasks", EXT_SKILLS = "io.modelcontextprotocol/skills";
    static final int PARSE_ERROR = -32700, METHOD_NOT_FOUND = -32601, INVALID_PARAMS = -32602, INTERNAL = -32603,
            MISSING_CAPABILITY = -32021, UNSUPPORTED_VERSION = -32022;
    public static final String NAME = "pocketop";

    /** Claude Code 창의 확인(Elicitation) 답을 기다리는 상한. 넘으면 답이 없는 것으로 본다 */
    static final long INPUT_WAIT_MS = 10 * 60 * 1000L;
    /** 끝난 Task 를 기억해 두는 시간과, 클라이언트에 권하는 묻는 간격 */
    static final long TASK_TTL_MS = 60 * 60 * 1000L, POLL_MS = 2000;

    /** JSON 한 줄을 보낸다 (줄바꿈 없이 받는다). 여러 스레드가 부른다 */
    public interface Sink { void send(String json); }

    /** 로그 한 줄 (운영은 logcat 태그 PocketopMcp) */
    public interface Logger { void line(@NotShown("로그") String s, Throwable t); }

    private final Commands commands;
    private final Phone phone;
    private final Skills skills;
    private final String version, instructions;
    private final Executor pool;
    private final Logger log;
    /** 도는 부름·끝난 Task: id(= taskId·requestState) → 부름 */
    private final Map<String, Run> runs = new ConcurrentHashMap<>();

    /**
     * @param version Pocketop 판 (serverInfo.version)
     * @param instructions 모델에 보일 사용법 요약 (Claude Code 는 4,096자에서 자른다)
     * @param pool 요청·명령을 돌릴 스레드 풀 (명령은 사람의 답을 몇 분씩 기다릴 수 있다: 스레드 수에 상한이 없어야 한다)
     */
    public McpServer(Commands commands, Phone phone, Skills skills, String version, String instructions, Executor pool, Logger log) {
        this.commands = commands;
        this.phone = phone;
        this.skills = skills;
        this.version = version;
        this.instructions = instructions;
        this.pool = pool;
        this.log = log;
    }

    public Connection connect(Sink out) { return new Connection(null, out); }

    /** @param server 서버의 에이전트이면 그 서버의 이름 (#210). 폰의 모달이 누가 청했는지 보인다 */
    public Connection connect(String server, Sink out) { return new Connection(server, out); }

    /** 프로토콜 오류 (JSON-RPC error 로 나간다) */
    static final class RpcError extends Exception {
        final int code;
        final String text;
        final JSONObject data;

        RpcError(int code, String text) { this(code, text, null); }
        RpcError(int code, String text, JSONObject data) { super(text); this.code = code; this.text = text; this.data = data; }
    }

    // ================= 연결 =================

    /** 클라이언트 하나와의 연결 (다리 하나). 받은 줄마다 {@link #receive}, 끊기면 {@link #closed} */
    public final class Connection {
        private final Sink out;
        private final String server;
        /** 옛 initialize 로 붙었다: capability 는 그때 받은 것 */
        private volatile boolean legacy;
        private volatile JSONObject legacyCaps = new JSONObject();
        /** 답을 기다리는 tools/call: 요청 id → 부름 (notifications/cancelled 가 찾는다) */
        private final Map<String, Run> inFlight = new ConcurrentHashMap<>();

        Connection(String server, Sink out) { this.server = server; this.out = out; }

        /** 서버의 에이전트이면 그 서버의 이름. 아니면 null */
        public String server() { return server; }

        /** 받은 JSON 한 줄. 요청은 풀에서 처리한다 (명령이 오래 걸려도 다음 줄을 읽는다) */
        public void receive(String line) {
            JSONObject m;
            try { m = new JSONObject(line); }
            catch (JSONException e) { sendError(null, PARSE_ERROR, "Parse error", null); return; }
            String method = m.optString("method", null);
            if (method == null) return;   // 응답: 서버는 요청을 보내지 않으므로 올 것이 없다
            JSONObject params = m.optJSONObject("params");
            if (params == null) params = new JSONObject();
            Object id = m.opt("id");
            if (id == null || id == JSONObject.NULL) { notification(method, params); return; }
            JSONObject p = params;
            pool.execute(() -> request(id, method, p));
        }

        /** 연결이 끊겼다: 답을 기다리던 부름 가운데 사람의 확인을 기다리는 것은 그만둔다 (답을 받을 길이 없다). Task 는 둔다 */
        public void closed() {
            for (Run r : inFlight.values()) if (r.waitingInput()) r.cancel();
            inFlight.clear();
        }

        private void notification(String method, JSONObject params) {
            if (method.equals("notifications/cancelled")) {
                Run r = inFlight.get(String.valueOf(params.opt("requestId")));
                if (r != null) r.cancel();
            }
        }

        private void request(Object id, String method, JSONObject params) {
            try {
                JSONObject result = dispatch(id, method, params);
                if (!legacy && !result.has("resultType")) result.put("resultType", "complete");
                out.send(new JSONObject().put("jsonrpc", "2.0").put("id", id).put("result", result).toString());
            } catch (RpcError e) {
                sendError(id, e.code, e.text, e.data);
            } catch (Exception e) {
                log.line("요청 실패 " + method, e);
                sendError(id, INTERNAL, "Internal error", null);
            }
        }

        private void sendError(Object id, int code, String message, JSONObject data) {
            try {
                JSONObject err = new JSONObject().put("code", code).put("message", message);
                if (data != null) err.put("data", data);
                out.send(new JSONObject().put("jsonrpc", "2.0").put("id", id == null ? JSONObject.NULL : id).put("error", err).toString());
            } catch (JSONException e) { throw new IllegalStateException(e); }
        }

        private JSONObject dispatch(Object id, String method, JSONObject params) throws Exception {
            if (method.equals("initialize")) return initialize(params);
            if (method.equals("ping")) return new JSONObject();
            JSONObject meta = params.optJSONObject("_meta");
            if (meta == null) meta = new JSONObject();
            String v = meta.optString(META_VERSION, null);
            if (!legacy && v != null && !MODERN.equals(v))
                throw new RpcError(UNSUPPORTED_VERSION, "Unsupported protocol version",
                        new JSONObject().put("supported", new JSONArray().put(MODERN)).put("requested", v));
            JSONObject caps = legacy ? legacyCaps : meta.optJSONObject(META_CAPS);
            if (caps == null) caps = new JSONObject();
            switch (method) {
                case "server/discover": return discover(server);
                case "tools/list": return cacheable(new JSONObject().put("tools", tools()));
                case "tools/call": return toolsCall(id, params, meta, caps);
                case "tasks/get": needTasks(caps); return task(params, server).taskJson(true);
                case "tasks/update": {
                    needTasks(caps);
                    task(params, server).answer(params.optJSONObject("inputResponses"));
                    return new JSONObject();
                }
                case "tasks/cancel": needTasks(caps); task(params, server).cancel(); return new JSONObject();
                case "skills/list": {
                    JSONArray a = new JSONArray();
                    for (Skills.Skill s : skills.all()) a.put(Skills.entry(s));
                    return cacheable(new JSONObject().put("skills", a));
                }
                case "skills/get": {
                    Skills.Skill s = skills.byUri(params.optString("uri"));
                    if (s == null) throw new RpcError(INVALID_PARAMS, "Unknown skill: " + params.optString("uri"));
                    return cacheable(new JSONObject().put("skill", Skills.entry(s)));
                }
                case "resources/list": {
                    JSONArray a = new JSONArray();
                    for (Skills.Skill s : skills.all()) for (String path : s.files.keySet()) {
                        String uri = Skills.uri(s, path);
                        a.put(new JSONObject().put("uri", uri).put("name", s.name + "/" + path).put("mimeType", Skills.mime(uri)));
                    }
                    return cacheable(new JSONObject().put("resources", a));
                }
                case "resources/templates/list": return cacheable(new JSONObject().put("resourceTemplates", new JSONArray()));
                case "resources/read": {
                    String uri = params.optString("uri");
                    byte[] b = skills.read(uri);
                    if (b == null) throw new RpcError(INVALID_PARAMS, "Resource not found: " + uri);
                    return cacheable(new JSONObject().put("contents", new JSONArray().put(new JSONObject().put("uri", uri)
                            .put("mimeType", Skills.mime(uri)).put("text", new String(b, StandardCharsets.UTF_8)))));
                }
                case "logging/setLevel": return new JSONObject();
                default: throw new RpcError(METHOD_NOT_FOUND, "Method not found: " + method);
            }
        }

        /** 옛 핸드셰이크 (2025-11-25 이하). 그 뒤 이 연결의 요청은 _meta 없이 온다 */
        private JSONObject initialize(JSONObject params) throws JSONException {
            String want = params.optString("protocolVersion", "");
            legacy = true;
            JSONObject c = params.optJSONObject("capabilities");
            legacyCaps = c == null ? new JSONObject() : c;
            return new JSONObject().put("protocolVersion", LEGACY.contains(want) ? want : LEGACY.get(0))
                    .put("capabilities", new JSONObject().put("tools", new JSONObject()).put("resources", new JSONObject()))
                    .put("serverInfo", serverInfo())
                    .put("instructions", instructions(server));
        }

        private JSONObject toolsCall(Object id, JSONObject params, JSONObject meta, JSONObject caps) throws Exception {
            Command c = commands.find(params.optString("name"));
            if (c == null) throw new RpcError(INVALID_PARAMS, "Unknown tool: " + params.optString("name"));
            JSONObject args = params.optJSONObject("arguments");
            if (args == null) args = new JSONObject();
            String state = params.optString("requestState", null);
            Object token = meta.opt("progressToken");
            Run run;
            if (state != null) {
                // 확인의 답을 실어 다시 부른 것: 멈춰 기다리던 그 부름을 잇는다
                run = runs.get(state);
                if (run == null || run.task || !run.command.name.equals(c.name) || !java.util.Objects.equals(run.server, server))
                    return callResult(Reply.fail(Texts.get(R.string.mcp_expired, c.title)));
                run.answer(params.optJSONObject("inputResponses"));
            } else {
                purge();
                boolean asTask = !legacy && c.run() == Command.Run.TASK && hasExtension(caps, EXT_TASKS);
                // 옛 판의 Elicitation 은 서버가 요청을 보내는 꼴이라 쓰지 않는다: 폰 모달로 묻는다
                run = new Run(c, asTask, !legacy && caps.has("elicitation"), server);
                runs.put(run.id, run);
                // 몸통이 돌기 전에 단다: 첫 진행 글부터 나가게
                if (token != null && !asTask) run.onProgress = progress(token);
                Call call = new Call(c, args, run);
                Run started = run;
                pool.execute(() -> started.work(() -> commands.run(call)));
                if (asTask) return run.taskJson(false).put("resultType", "task");
            }
            String key = String.valueOf(id);
            if (token != null) run.onProgress = progress(token);
            inFlight.put(key, run);
            try { run.awaitTurn(); }
            finally { inFlight.remove(key); run.onProgress = null; }
            if (run.done()) {
                runs.remove(run.id);
                return callResult(run.reply());
            }
            return new JSONObject().put("resultType", "input_required").put("inputRequests", run.asksJson()).put("requestState", run.id);
        }

        /** 끝까지 기다리는 부름의 진행 알림 (요청이 progressToken 을 줬을 때만) */
        private Consumer<String> progress(Object token) {
            int[] n = {0};
            return text -> {
                try {
                    out.send(new JSONObject().put("jsonrpc", "2.0").put("method", "notifications/progress")
                            .put("params", new JSONObject().put("progressToken", token).put("progress", ++n[0]).put("message", text)).toString());
                } catch (JSONException e) { throw new IllegalStateException(e); }
            };
        }
    }

    // ================= 답의 모양 =================

    private JSONObject serverInfo() throws JSONException {
        return new JSONObject().put("name", NAME).put("title", "Pocketop").put("version", version);
    }

    /** 서버의 에이전트에는 그 서버가 폰의 우분투가 아니라는 것을 먼저 알린다 (#210): 도구가 말하는 경로는 폰의 우분투의 것이다 */
    private String instructions(String server) { return server == null ? instructions : Texts.get(R.string.mcp_instructions_server, server) + "\n\n" + instructions; }

    private JSONObject discover(String server) throws JSONException {
        JSONObject ext = new JSONObject().put(EXT_TASKS, new JSONObject());
        if (!skills.isEmpty()) ext.put(EXT_SKILLS, new JSONObject());
        return new JSONObject().put("supportedVersions", new JSONArray().put(MODERN))
                .put("capabilities", new JSONObject().put("tools", new JSONObject()).put("resources", new JSONObject()).put("extensions", ext))
                .put("_meta", new JSONObject().put(META_SERVER, serverInfo()))
                .put("instructions", instructions(server))
                // Pocketop 이 업데이트되면 프로세스가 내려가 연결도 끊긴다: 연결이 사는 동안은 바뀌지 않는다
                .put("ttlMs", 3600000).put("cacheScope", "private");
    }

    /** 목록·읽기 답의 캐시 칸: 기억하지 말라고 한다 (게스트 안의 유닉스 소켓이라 다시 묻는 값이 싸다) */
    private static JSONObject cacheable(JSONObject r) throws JSONException { return r.put("ttlMs", 0).put("cacheScope", "private"); }

    private JSONArray tools() throws JSONException {
        JSONArray a = new JSONArray();
        for (Command c : commands.all()) {
            // 화면에서만 하는 일(개발자 옵션 켜기)은 불러도 문이 막으니 목록에서도 뺀다. help 는 명령줄의 것 (MCP 는 tools/list 가 목록)
            if (c.grade() == io.github.gjaku1031.pocketop.command.Grade.SCREEN || c.name.equals("help")) continue;
            String d = c.description();
            if (c.isDangerous() && !c.isAskingItself()) d += Texts.get(R.string.ask_danger_mark);
            if (c.run() == Command.Run.SCHEDULED) d += " " + Texts.get(R.string.mcp_tag_scheduled);
            a.put(new JSONObject().put("name", c.name).put("title", c.title).put("description", d).put("inputSchema", c.inputSchema())
                    .put("annotations", new JSONObject().put("title", c.title).put("readOnlyHint", c.isReadOnly())
                            .put("destructiveHint", c.isDangerous()).put("openWorldHint", false)));
        }
        return a;
    }

    static JSONObject callResult(Reply r) throws JSONException {
        return new JSONObject().put("content", new JSONArray().put(new JSONObject().put("type", "text").put("text", r.text)))
                .put("isError", r.error);
    }

    private static boolean hasExtension(JSONObject caps, String ext) {
        JSONObject e = caps.optJSONObject("extensions");
        return e != null && e.has(ext);
    }

    private static void needTasks(JSONObject caps) throws RpcError, JSONException {
        if (hasExtension(caps, EXT_TASKS)) return;
        throw new RpcError(MISSING_CAPABILITY, "Missing required client capability", new JSONObject().put("requiredCapabilities",
                new JSONObject().put("extensions", new JSONObject().put(EXT_TASKS, new JSONObject()))));
    }

    /** @param server 묻는 연결의 서버. 다른 곳(우분투나 다른 서버)에서 시작한 Task 는 없는 것으로 본다 */
    private Run task(JSONObject params, String server) throws RpcError {
        Run r = runs.get(params.optString("taskId"));
        if (r == null || !r.task || !java.util.Objects.equals(r.server, server)) throw new RpcError(INVALID_PARAMS, "Unknown task: " + params.optString("taskId"));
        return r;
    }

    /** 끝난 지 오래된 Task 와, 답을 기다리다 버려진 부름을 잊는다 */
    private void purge() {
        long now = System.currentTimeMillis();
        for (Iterator<Run> it = runs.values().iterator(); it.hasNext(); ) {
            Run r = it.next();
            if (r.done() && now - r.updatedMs > TASK_TTL_MS) it.remove();
        }
    }

    /** 시험용: 쥐고 있는 부름 수 */
    int runCount() { return runs.size(); }

    private static String iso(long ms) {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.ROOT);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        return f.format(new Date(ms));
    }

    // ================= 도는 부름 =================

    /**
     * 명령 한 번의 실행: 제 스레드에서 돌며, 사람의 확인이 필요하면 멈춰 기다린다. 끝까지 기다리는 tools/call 과 Task 가 같이 쓴다 —
     * 다른 것은 답을 어떻게 내느냐뿐이다 (앞의 것은 {@link #awaitTurn} 뒤 결과나 input_required, 뒤의 것은 tasks/get 이 읽는다).
     */
    final class Run implements Call.Io {
        final String id = UUID.randomUUID().toString();
        final Command command;
        final boolean task, canElicit;
        /** 서버의 에이전트가 불렀으면 그 서버의 이름 */
        final String server;
        final long createdMs = System.currentTimeMillis();
        volatile long updatedMs = createdMs;
        volatile Consumer<String> onProgress;
        private String message = "";
        private Reply reply;
        private boolean done, cancelled;
        private Thread thread;
        private int askSeq;
        /** 아직 답을 받지 못한 물음: 키 → 요청 */
        private final Map<String, JSONObject> asks = new LinkedHashMap<>();
        private final Map<String, JSONObject> answers = new LinkedHashMap<>();

        Run(Command command, boolean task, boolean canElicit, String server) {
            this.command = command; this.task = task; this.canElicit = canElicit; this.server = server;
        }

        void work(java.util.function.Supplier<Reply> body) {
            synchronized (this) { thread = Thread.currentThread(); }
            Reply r;
            try { r = cancelledNow() ? Reply.fail(Texts.get(R.string.cmd_stopped, command.title)) : body.get(); }
            catch (RuntimeException e) {
                log.line("명령 " + command.name + " 이 예외로 끝남", e);
                r = Reply.fail(Texts.get(R.string.mcp_internal, command.title));
            }
            synchronized (this) {
                reply = r; done = true; thread = null; asks.clear();
                updatedMs = System.currentTimeMillis();
                notifyAll();
            }
            Thread.interrupted();   // 풀 스레드에 남은 interrupt 를 지운다
        }

        synchronized boolean done() { return done; }
        synchronized Reply reply() { return reply; }
        synchronized boolean waitingInput() { return !done && !asks.isEmpty(); }
        private synchronized boolean cancelledNow() { return cancelled; }

        /** 끝나거나 사람의 답이 필요해질 때까지 */
        synchronized void awaitTurn() throws InterruptedException {
            while (!done && asks.isEmpty()) wait();
        }

        synchronized void cancel() {
            if (done) return;
            cancelled = true;
            updatedMs = System.currentTimeMillis();
            if (thread != null) thread.interrupt();
            notifyAll();
        }

        /** 클라이언트가 실어 온 답들. 지금 묻고 있는 키만 받는다 */
        synchronized void answer(JSONObject responses) {
            if (responses == null) return;
            for (Iterator<String> it = responses.keys(); it.hasNext(); ) {
                String k = it.next();
                JSONObject v = responses.optJSONObject(k);
                if (asks.remove(k) != null && v != null) answers.put(k, v);
            }
            updatedMs = System.currentTimeMillis();
            notifyAll();
        }

        synchronized JSONObject asksJson() throws JSONException {
            JSONObject o = new JSONObject();
            for (Map.Entry<String, JSONObject> e : asks.entrySet()) o.put(e.getKey(), e.getValue());
            return o;
        }

        /** Task 의 지금 모습 (tasks/get 이면 결과·물음까지) */
        synchronized JSONObject taskJson(boolean full) throws JSONException {
            String status = done ? (cancelled ? "cancelled" : "completed") : cancelled ? "cancelled" : !asks.isEmpty() ? "input_required" : "working";
            JSONObject o = new JSONObject().put("taskId", id).put("status", status).put("statusMessage", message)
                    .put("createdAt", iso(createdMs)).put("lastUpdatedAt", iso(updatedMs)).put("ttlMs", TASK_TTL_MS).put("pollIntervalMs", POLL_MS);
            if (full && status.equals("completed")) o.put("result", callResult(reply).put("resultType", "complete"));
            if (full && status.equals("input_required")) o.put("inputRequests", asksJson());
            return o;
        }

        /** 클라이언트에 요청 하나를 묻고 답을 기다린다. 시간이 넘거나 그만두면 null */
        private JSONObject ask(String what, JSONObject request) throws InterruptedException {
            String key;
            Object waiting = McpStatus.beginWait(Texts.get(R.string.wait_in_claude, what));
            try {
                synchronized (this) {
                    key = "q" + (++askSeq);
                    asks.put(key, request);
                    updatedMs = System.currentTimeMillis();
                    notifyAll();
                    long deadline = System.currentTimeMillis() + INPUT_WAIT_MS;
                    while (!answers.containsKey(key) && !cancelled) {
                        long left = deadline - System.currentTimeMillis();
                        if (left <= 0) break;
                        wait(left);
                    }
                    asks.remove(key);
                    updatedMs = System.currentTimeMillis();
                    if (cancelled) throw new InterruptedException();
                    return answers.remove(key);
                }
            } finally {
                McpStatus.endWait(waiting);
            }
        }

        // ---- Call.Io ----
        @Override public void progress(String text) {
            synchronized (this) { message = text; updatedMs = System.currentTimeMillis(); }
            Consumer<String> p = onProgress;
            if (p != null) p.accept(text);
        }

        @Override public boolean cancelled() { return cancelledNow(); }

        @Override public String server() { return server; }

        @Override public io.github.gjaku1031.pocketop.command.Entrance entrance() { return io.github.gjaku1031.pocketop.command.Entrance.MCP; }

        @Override public boolean confirm(String title, String text) throws InterruptedException, java.io.IOException {
            if (canElicit) {
                JSONObject request = elicit(title + ": " + text);
                JSONObject a = ask(title, request);
                String action = a == null ? "cancel" : a.optString("action", "cancel");
                if (action.equals("accept")) return true;
                if (action.equals("decline")) return false;
                // 취소: 창이 없는 부름(claude -p 는 물음을 바로 취소로 돌린다)이거나 나중으로 미룸 → 폰 모달로 묻는다
            }
            return approveOnPhone(title, text);
        }

        @Override public boolean approveOnPhone(String title, String text) throws InterruptedException, java.io.IOException {
            Object waiting = McpStatus.beginWait(Texts.get(R.string.ask_wait_allow, title));
            try { return phone.approve(title, text); }
            finally { McpStatus.endWait(waiting); }
        }

        @Override public char[] secret(String title, String hint) throws InterruptedException, java.io.IOException {
            Object waiting = McpStatus.beginWait(Texts.get(R.string.ask_wait_secret, title));
            // 서버의 에이전트가 청한 것이면 그렇다고 먼저 보인다 (#210): 비밀값이 어디로 쓰일지 사람이 가늠하게
            String shown = server == null ? hint : Texts.get(R.string.ask_secret_server, server) + (hint == null || hint.isEmpty() ? "" : "\n" + hint);
            try { return phone.secret(title, shown); }
            finally { McpStatus.endWait(waiting); }
        }
    }

    /** 예·아니오 확인의 Elicitation 요청: 칸 없는 폼 — 창의 Accept·Decline 이 답이다 */
    static JSONObject elicit(String message) {
        try {
            return new JSONObject().put("method", "elicitation/create").put("params", new JSONObject().put("mode", "form").put("message", message)
                    .put("requestedSchema", new JSONObject().put("type", "object").put("properties", new JSONObject())));
        } catch (JSONException e) { throw new IllegalStateException(e); }
    }
}
