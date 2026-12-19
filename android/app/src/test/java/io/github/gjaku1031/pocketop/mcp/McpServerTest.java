package io.github.gjaku1031.pocketop.mcp;

import io.github.gjaku1031.pocketop.command.Grade;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * MCP 서버의 프로토콜 (#302): 2026-07-28 의 discover·tools, Tasks 확장, Elicitation(MRTR), Skills 확장, 옛 initialize.
 * 12-02 에 Claude Code 2.1.333 이 실제로 보낸 요청 꼴 그대로 넣는다 (이슈 #302 의 실측).
 */
class McpServerTest {
    final ExecutorService pool = Executors.newCachedThreadPool();
    final Fakes.FakePhone phone = new Fakes.FakePhone();
    final Fakes.Wire wire = new Fakes.Wire();
    final CountDownLatch release = new CountDownLatch(1);
    final List<String> ran = Collections.synchronizedList(new ArrayList<>());
    final Commands cs = new Commands()
            .add(Command.of("quick", "빠른 일").grade(Grade.ALWAYS).desc("바로 답한다").optStr("say", "할 말").readOnly().body(c -> Reply.ok("답: " + c.str("say"))))
            .add(Command.of("slow", "오래 걸리는 일").grade(Grade.ALWAYS).task().body(c -> {
                c.progress("1단계");
                release.await(10, TimeUnit.SECONDS);
                return Reply.ok("오래 걸리는 일 끝");
            }))
            .add(Command.of("ask", "확인받는 일").grade(Grade.ALWAYS).body(c -> c.confirm("호스트 키", "SHA256:abc") ? Reply.ok("믿었어요") : Reply.fail("믿지 않았어요")))
            .add(Command.of("ask_task", "확인받는 긴 일").grade(Grade.ALWAYS).task().body(c -> c.confirm("덮어쓰기", "정말?") ? Reply.ok("덮었어요") : Reply.fail("취소됨")))
            .add(Command.of("wipe", "초기화").dangerous().body(c -> { ran.add("wipe"); return Reply.ok("지웠어요"); }))
            .add(Command.of("token", "토큰 넣기").grade(Grade.ALWAYS).body(c -> {
                char[] s = c.secret("토큰", "github_pat_…");
                return s == null ? Reply.fail("받지 못했어요") : Reply.ok("받음 " + s.length + "자");
            }));
    final Skills skills = new Skills().add("manage", Collections.singletonMap("SKILL.md",
            "---\nname: manage\ndescription: Pocketop 설정·관리\n---\n# 본문\n".getBytes(StandardCharsets.UTF_8)));
    final McpServer server = new McpServer(cs, phone, skills, "test", "안내문", pool, (s, t) -> { });
    final McpServer.Connection conn = server.connect(wire);
    int nextId = 1;

    @AfterEach void stop() { release.countDown(); pool.shutdownNow(); }

    /** Claude Code 가 요청마다 싣는 _meta (tasks: 대화형 세션만 선언한다) */
    static JSONObject meta(boolean tasks, boolean elicitation) throws Exception {
        JSONObject caps = new JSONObject().put("roots", new JSONObject().put("listChanged", true));
        if (elicitation) caps.put("elicitation", new JSONObject().put("form", new JSONObject()).put("url", new JSONObject()));
        if (tasks) caps.put("extensions", new JSONObject().put("io.modelcontextprotocol/tasks", new JSONObject()));
        return new JSONObject().put("io.modelcontextprotocol/protocolVersion", "2026-07-28")
                .put("io.modelcontextprotocol/clientInfo", new JSONObject().put("name", "claude-code").put("version", "2.1.333"))
                .put("io.modelcontextprotocol/clientCapabilities", caps);
    }

    JSONObject send(String method, JSONObject params) throws Exception {
        int id = nextId++;
        conn.receive(new JSONObject().put("jsonrpc", "2.0").put("id", id).put("method", method).put("params", params).toString());
        return wire.answer(id, null);
    }

    JSONObject call(String tool, JSONObject args, boolean tasks, boolean elicitation) throws Exception {
        return send("tools/call", new JSONObject().put("name", tool).put("arguments", args).put("_meta", meta(tasks, elicitation)));
    }

    static String text(JSONObject result) throws Exception { return result.getJSONArray("content").getJSONObject(0).getString("text"); }

    @Test void discover_는_판과_확장과_안내문을_알린다() throws Exception {
        JSONObject r = send("server/discover", new JSONObject().put("_meta", meta(true, true))).getJSONObject("result");
        assertEquals("complete", r.getString("resultType"));
        assertEquals("[\"2026-07-28\"]", r.getJSONArray("supportedVersions").toString());
        JSONObject ext = r.getJSONObject("capabilities").getJSONObject("extensions");
        assertTrue(ext.has("io.modelcontextprotocol/tasks") && ext.has("io.modelcontextprotocol/skills"));
        assertTrue(r.getJSONObject("capabilities").has("tools") && r.getJSONObject("capabilities").has("resources"), "스킬 확장은 resources 도 선언해야 한다");
        assertEquals("안내문", r.getString("instructions"));
        assertEquals("pocketop", r.getJSONObject("_meta").getJSONObject("io.modelcontextprotocol/serverInfo").getString("name"));
    }

    @Test void 모르는_판은_지원하는_판을_알려_거절한다() throws Exception {
        JSONObject m = meta(false, false).put("io.modelcontextprotocol/protocolVersion", "2099-01-01");
        JSONObject e = send("tools/list", new JSONObject().put("_meta", m)).getJSONObject("error");
        assertEquals(-32022, e.getInt("code"));
        assertEquals("[\"2026-07-28\"]", e.getJSONObject("data").getJSONArray("supported").toString());
    }

    @Test void 도구_목록에_위험과_읽기만을_표시한다() throws Exception {
        JSONArray tools = send("tools/list", new JSONObject().put("_meta", meta(false, false))).getJSONObject("result").getJSONArray("tools");
        assertEquals(cs.all().size(), tools.length());
        JSONObject quick = tools.getJSONObject(0), wipe = null;
        for (int i = 0; i < tools.length(); i++) if (tools.getJSONObject(i).getString("name").equals("wipe")) wipe = tools.getJSONObject(i);
        assertTrue(quick.getJSONObject("annotations").getBoolean("readOnlyHint"));
        assertEquals("object", quick.getJSONObject("inputSchema").getString("type"));
        assertTrue(wipe.getString("description").contains("[위험"), "모델이 폰을 보라고 알릴 수 있게 설명에 적는다");
        assertTrue(wipe.getJSONObject("annotations").getBoolean("destructiveHint"));
    }

    @Test void 도구를_부르면_답이_온다() throws Exception {
        JSONObject r = call("quick", new JSONObject().put("say", "안녕"), false, false).getJSONObject("result");
        assertEquals("complete", r.getString("resultType"));
        assertEquals("답: 안녕", text(r));
        assertFalse(r.getBoolean("isError"));
        assertEquals(0, server.runCount(), "끝난 부름은 쥐고 있지 않는다");
    }

    @Test void 모르는_도구와_모르는_메서드() throws Exception {
        assertEquals(-32602, call("nope", new JSONObject(), false, false).getJSONObject("error").getInt("code"));
        assertEquals(-32601, send("prompts/list", new JSONObject().put("_meta", meta(false, false))).getJSONObject("error").getInt("code"));
    }

    @Test void 오래_걸리는_명령은_확장을_선언한_클라이언트에만_task_로_답한다() throws Exception {
        JSONObject created = call("slow", new JSONObject(), true, false).getJSONObject("result");
        assertEquals("task", created.getString("resultType"));
        assertEquals("working", created.getString("status"));
        String id = created.getString("taskId");
        assertTrue(created.has("ttlMs") && created.has("pollIntervalMs") && created.has("createdAt"));

        JSONObject working = send("tasks/get", new JSONObject().put("taskId", id).put("_meta", meta(true, false))).getJSONObject("result");
        assertEquals("complete", working.getString("resultType"));
        assertFalse(working.has("result"));
        release.countDown();
        JSONObject done = null;
        for (int i = 0; i < 100 && (done == null || !done.getString("status").equals("completed")); i++) {
            Thread.sleep(20);
            done = send("tasks/get", new JSONObject().put("taskId", id).put("_meta", meta(true, false))).getJSONObject("result");
        }
        assertEquals("completed", done.getString("status"));
        assertEquals("오래 걸리는 일 끝", text(done.getJSONObject("result")));
        assertEquals("1단계", done.getString("statusMessage"), "진행 글이 statusMessage 로 보인다");
    }

    @Test void 확장을_선언하지_않으면_끝까지_하고_답한다() throws Exception {
        release.countDown();
        JSONObject r = call("slow", new JSONObject(), false, false).getJSONObject("result");
        assertEquals("complete", r.getString("resultType"));
        assertEquals("오래 걸리는 일 끝", text(r));
    }

    @Test void 확장_없이_task_메서드를_부르면_없는_capability_를_알린다() throws Exception {
        JSONObject e = send("tasks/get", new JSONObject().put("taskId", "x").put("_meta", meta(false, false))).getJSONObject("error");
        assertEquals(-32021, e.getInt("code"));
        assertTrue(e.getJSONObject("data").getJSONObject("requiredCapabilities").getJSONObject("extensions").has("io.modelcontextprotocol/tasks"));
        assertEquals(-32602, send("tasks/get", new JSONObject().put("taskId", "x").put("_meta", meta(true, false))).getJSONObject("error").getInt("code"));
    }

    @Test void task_를_그만두면_cancelled() throws Exception {
        String id = call("slow", new JSONObject(), true, false).getJSONObject("result").getString("taskId");
        send("tasks/cancel", new JSONObject().put("taskId", id).put("_meta", meta(true, false)));
        assertEquals("cancelled", send("tasks/get", new JSONObject().put("taskId", id).put("_meta", meta(true, false))).getJSONObject("result").getString("status"));
    }

    @Test void 확인은_input_required_로_묻고_답을_실어_다시_부르면_이어진다() throws Exception {
        JSONObject first = call("ask", new JSONObject(), false, true).getJSONObject("result");
        assertEquals("input_required", first.getString("resultType"));
        String state = first.getString("requestState");
        JSONObject reqs = first.getJSONObject("inputRequests");
        String key = reqs.keys().next();
        JSONObject elicit = reqs.getJSONObject(key);
        assertEquals("elicitation/create", elicit.getString("method"));
        assertEquals("form", elicit.getJSONObject("params").getString("mode"));
        assertTrue(elicit.getJSONObject("params").getString("message").contains("SHA256:abc"));
        assertTrue(McpStatus.waiting().contains("호스트 키"), "기다리는 동안 폰 머리줄용 상태가 보인다");

        JSONObject second = send("tools/call", new JSONObject().put("name", "ask").put("arguments", new JSONObject()).put("_meta", meta(false, true))
                .put("requestState", state).put("inputResponses", new JSONObject().put(key, new JSONObject().put("action", "accept").put("content", new JSONObject()))))
                .getJSONObject("result");
        assertEquals("complete", second.getString("resultType"));
        assertEquals("믿었어요", text(second));
        assertTrue(phone.asked.isEmpty(), "창에서 답했으면 폰에 묻지 않는다");
        assertNull(McpStatus.waiting());
    }

    @Test void 확인을_거절하면_하지_않는다() throws Exception {
        JSONObject first = call("ask", new JSONObject(), false, true).getJSONObject("result");
        String key = first.getJSONObject("inputRequests").keys().next();
        JSONObject second = send("tools/call", new JSONObject().put("name", "ask").put("arguments", new JSONObject()).put("_meta", meta(false, true))
                .put("requestState", first.getString("requestState")).put("inputResponses", new JSONObject().put(key, new JSONObject().put("action", "decline"))))
                .getJSONObject("result");
        assertTrue(second.getBoolean("isError"));
        assertTrue(phone.asked.isEmpty());
    }

    @Test void 확인이_취소로_오면_폰_알림으로_묻는다() throws Exception {
        // claude -p 는 창 없이 {"action":"cancel"} 을 돌려준다 (12-02 실측)
        phone.allow = true;
        JSONObject first = call("ask", new JSONObject(), false, true).getJSONObject("result");
        String key = first.getJSONObject("inputRequests").keys().next();
        JSONObject second = send("tools/call", new JSONObject().put("name", "ask").put("arguments", new JSONObject()).put("_meta", meta(false, true))
                .put("requestState", first.getString("requestState")).put("inputResponses", new JSONObject().put(key, new JSONObject().put("action", "cancel"))))
                .getJSONObject("result");
        assertEquals("믿었어요", text(second));
        assertEquals(1, phone.asked.size());
    }

    @Test void Elicitation_을_못_하는_클라이언트면_바로_폰_알림으로() throws Exception {
        phone.allow = false;
        JSONObject r = call("ask", new JSONObject(), false, false).getJSONObject("result");
        assertEquals("complete", r.getString("resultType"));
        assertTrue(r.getBoolean("isError"));
        assertEquals(1, phone.asked.size());
    }

    @Test void 끝난_부름의_requestState_로_다시_부르면_처음부터_하라고_답한다() throws Exception {
        JSONObject r = send("tools/call", new JSONObject().put("name", "ask").put("arguments", new JSONObject()).put("_meta", meta(false, true))
                .put("requestState", "없는-것").put("inputResponses", new JSONObject())).getJSONObject("result");
        assertTrue(r.getBoolean("isError"));
        assertTrue(text(r).contains("처음부터 다시"));
    }

    @Test void task_안의_확인은_tasks_get_으로_묻고_tasks_update_로_답한다() throws Exception {
        String id = call("ask_task", new JSONObject(), true, true).getJSONObject("result").getString("taskId");
        JSONObject t = null;
        for (int i = 0; i < 100 && (t == null || !t.getString("status").equals("input_required")); i++) {
            Thread.sleep(20);
            t = send("tasks/get", new JSONObject().put("taskId", id).put("_meta", meta(true, true))).getJSONObject("result");
        }
        assertEquals("input_required", t.getString("status"));
        String key = t.getJSONObject("inputRequests").keys().next();
        send("tasks/update", new JSONObject().put("taskId", id).put("_meta", meta(true, true))
                .put("inputResponses", new JSONObject().put(key, new JSONObject().put("action", "accept"))));
        for (int i = 0; i < 100 && !t.getString("status").equals("completed"); i++) {
            Thread.sleep(20);
            t = send("tasks/get", new JSONObject().put("taskId", id).put("_meta", meta(true, true))).getJSONObject("result");
        }
        assertEquals("덮었어요", text(t.getJSONObject("result")));
    }

    @Test void 위험한_도구는_폰에서_허용해야_돈다() throws Exception {
        phone.allow = false;
        JSONObject no = call("wipe", new JSONObject(), true, true).getJSONObject("result");
        assertTrue(no.getBoolean("isError"));
        assertTrue(ran.isEmpty());
        assertTrue(phone.asked.get(0).startsWith("approve 초기화"), "Claude Code 창이 아니라 폰 알림으로 묻는다");
        phone.allow = true;
        assertEquals("지웠어요", text(call("wipe", new JSONObject(), true, true).getJSONObject("result")));
        assertEquals(1, ran.size());
    }

    @Test void 서버의_에이전트가_부르면_폰_모달이_그_서버를_말하고_남의_Task_는_보지_못한다() throws Exception {
        Fakes.Wire remote = new Fakes.Wire();
        McpServer.Connection dev = server.connect("dev", remote);
        assertEquals("dev", dev.server());
        assertNull(conn.server());
        phone.allow = false;
        dev.receive(new JSONObject().put("jsonrpc", "2.0").put("id", 1).put("method", "tools/call")
                .put("params", new JSONObject().put("name", "wipe").put("arguments", new JSONObject()).put("_meta", meta(true, true))).toString());
        assertTrue(remote.answer(1, null).getJSONObject("result").getBoolean("isError"));
        assertTrue(phone.asked.get(0).contains("dev"), phone.asked.get(0));
        assertTrue(ran.isEmpty());

        String id = call("slow", new JSONObject(), true, false).getJSONObject("result").getString("taskId");
        dev.receive(new JSONObject().put("jsonrpc", "2.0").put("id", 2).put("method", "tasks/cancel")
                .put("params", new JSONObject().put("taskId", id).put("_meta", meta(true, false))).toString());
        assertEquals(-32602, remote.answer(2, null).getJSONObject("error").getInt("code"), "우분투의 Claude 가 시작한 Task");
        assertEquals("working", send("tasks/get", new JSONObject().put("taskId", id).put("_meta", meta(true, false))).getJSONObject("result").getString("status"));
    }

    @Test void 비밀값은_폰_답장으로만_받고_답에_싣지_않는다() throws Exception {
        phone.secret = "github_pat_0123456789".toCharArray();
        JSONObject r = call("token", new JSONObject(), false, true).getJSONObject("result");
        assertEquals("받음 21자", text(r));
        assertFalse(r.toString().contains("github_pat_"));
    }

    @Test void 스킬을_목록과_resources_read_로_내놓는다() throws Exception {
        JSONObject list = send("skills/list", new JSONObject().put("_meta", meta(false, false))).getJSONObject("result");
        JSONObject s = list.getJSONArray("skills").getJSONObject(0);
        assertEquals("skill://manage/SKILL.md", s.getString("uri"));
        assertEquals("manage", s.getJSONObject("frontmatter").getString("name"));
        JSONObject res = s.getJSONArray("resources").getJSONObject(0);
        assertTrue(res.getString("digest").startsWith("sha256:") && res.getString("digest").length() == 7 + 64);
        assertTrue(list.has("ttlMs") && list.has("cacheScope"));

        JSONObject got = send("skills/get", new JSONObject().put("uri", "skill://manage/SKILL.md").put("_meta", meta(false, false))).getJSONObject("result");
        assertEquals("skill://manage/SKILL.md", got.getJSONObject("skill").getString("uri"));
        JSONObject read = send("resources/read", new JSONObject().put("uri", "skill://manage/SKILL.md").put("_meta", meta(false, false))).getJSONObject("result");
        JSONObject c = read.getJSONArray("contents").getJSONObject(0);
        assertEquals("text/markdown", c.getString("mimeType"));
        assertEquals(res.getInt("size"), c.getString("text").getBytes(StandardCharsets.UTF_8).length, "목록의 크기와 읽은 내용이 같다 (호스트가 검증한다)");
        assertEquals(-32602, send("resources/read", new JSONObject().put("uri", "skill://nope/SKILL.md").put("_meta", meta(false, false))).getJSONObject("error").getInt("code"));
    }

    @Test void 옛_initialize_로_붙으면_도구_호출만_하고_task_로_답하지_않는다() throws Exception {
        JSONObject init = send("initialize", new JSONObject().put("protocolVersion", "2025-11-25")
                .put("capabilities", new JSONObject().put("elicitation", new JSONObject())).put("clientInfo", new JSONObject().put("name", "old"))).getJSONObject("result");
        assertEquals("2025-11-25", init.getString("protocolVersion"));
        assertEquals("안내문", init.getString("instructions"));
        assertFalse(init.has("resultType"));
        conn.receive("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}");
        assertEquals(cs.all().size(), send("tools/list", new JSONObject()).getJSONObject("result").getJSONArray("tools").length());
        release.countDown();
        assertEquals("오래 걸리는 일 끝", text(send("tools/call", new JSONObject().put("name", "slow").put("arguments", new JSONObject())).getJSONObject("result")));
        // 옛 판의 Elicitation 은 서버가 요청을 보내는 꼴이라 쓰지 않는다: 폰 알림으로
        phone.allow = true;
        assertEquals("믿었어요", text(send("tools/call", new JSONObject().put("name", "ask").put("arguments", new JSONObject())).getJSONObject("result")));
        assertEquals(1, phone.asked.size());
    }

    @Test void 끝까지_기다리는_부름을_취소하면_그만둔다() throws Exception {
        int id = nextId++;
        conn.receive(new JSONObject().put("jsonrpc", "2.0").put("id", id).put("method", "tools/call")
                .put("params", new JSONObject().put("name", "slow").put("arguments", new JSONObject()).put("_meta", meta(false, false))).toString());
        Thread.sleep(100);
        conn.receive(new JSONObject().put("jsonrpc", "2.0").put("method", "notifications/cancelled").put("params", new JSONObject().put("requestId", id)).toString());
        JSONObject r = wire.answer(id, null).getJSONObject("result");
        assertTrue(r.getBoolean("isError"));
    }

    @Test void 진행_알림은_progressToken_을_준_요청에만() throws Exception {
        int id = nextId++;
        conn.receive(new JSONObject().put("jsonrpc", "2.0").put("id", id).put("method", "tools/call")
                .put("params", new JSONObject().put("name", "slow").put("arguments", new JSONObject()).put("_meta", meta(false, false).put("progressToken", "p1"))).toString());
        Thread.sleep(150);
        release.countDown();
        List<JSONObject> notes = new ArrayList<>();
        wire.answer(id, notes);
        assertEquals(1, notes.size());
        assertEquals("notifications/progress", notes.get(0).getString("method"));
        assertEquals("1단계", notes.get(0).getJSONObject("params").getString("message"));
    }

    @Test void 읽지_못하는_줄은_파싱_오류() throws Exception {
        conn.receive("{이건 JSON 이 아님");
        JSONObject m = wire.sent.poll(5, TimeUnit.SECONDS);
        assertEquals(-32700, m.getJSONObject("error").getInt("code"));
    }
}
