package io.github.gjaku1031.pocketop.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.connect.MachineAlerts;
import io.github.gjaku1031.pocketop.failure.ShownFailure;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** 패인 알림 명령의 답 글 (목록 파일 고치기는 connect.AlertMuteTest) */
class AlertCommandsTest {
    static final String AGENTS = "@agents\n{\"result\":{\"agents\":["
            + "{\"agent\":\"claude\",\"agent_status\":\"idle\",\"name\":\"lead\",\"pane_id\":\"wT:p1\"},"
            + "{\"agent\":\"claude\",\"agent_status\":\"idle\",\"name\":\"worker-1\",\"pane_id\":\"wT:p2\"}]}}\n";

    final List<String> edits = new ArrayList<>();
    final Fakes.FakePhone phone = new Fakes.FakePhone();
    /** 머신이 줄 답 */
    String result = "", muted = "";

    /** 확장의 대상: 켜짐은 +, 꺼짐은 - */
    final List<AlertCommands.Targets.Ext> extensions = new ArrayList<>();
    AlertCommands.Targets.Change change;
    final AlertCommands.Targets targets = new AlertCommands.Targets() {
        @Override public List<Ext> list() { return extensions; }
        @Override public Change set(String ext, String target, boolean off) { edits.add((off ? "+" : "-") + ext + " " + target); return change; }
    };
    final Commands cs = new Commands(), plain = new Commands();
    {
        AlertCommands.add(plain, targets, null);
        AlertCommands.add(cs, targets, new AlertCommands.Port() {
            @Override public List<String> machines() { return List.of("dev", "down"); }
            @Override public MachineAlerts read(String m) throws IOException {
                if (m.equals("down")) throw new ShownFailure("down 에 붙지 못했어요 (닿지 않음)");
                return MachineAlerts.parse(AGENTS + "@mute\n" + muted);
            }
            @Override public MachineAlerts edit(String m, boolean mute, String name) throws IOException {
                if (m.equals("down")) throw new ShownFailure("down 에 붙지 못했어요 (닿지 않음). 바꾸지 않았어요");
                edits.add((mute ? "+" : "-") + m + " " + name);
                return MachineAlerts.parse("@result\n" + result + "\n" + AGENTS + "@mute\n" + muted);
            }
        });
    }

    Reply run(String line) { return run(cs, line); }

    Reply run(Commands cs, String line) {
        Commands.Parsed p = cs.parse(line);
        return cs.run(new Call(p.command, p.args, Commands.phoneIo(phone, t -> { })));
    }

    // ================= 확장의 대상 (ADR-0063) =================
    @Test void 확장의_대상을_어디서나_보고_끄고_켠다() throws Exception {
        extensions.add(new AlertCommands.Targets.Ext("ssh", "서버 연결", false, List.of(new AlertCommands.Targets.Item("dev 워커", false), new AlertCommands.Targets.Item("dev 도우미", true))));
        extensions.add(new AlertCommands.Targets.Ext("example.a", "A", true, List.of()));
        for (Commands c : List.of(plain, cs)) {
            String l = run(c, "alerts list").text;
            assertTrue(l.contains("ssh (서버 연결)\n  dev 워커: 알림 옴\n  dev 도우미: 꺼짐\nexample.a (A)\n  이 확장의 알림은 통째로 꺼져 있어요"), l);
            assertTrue(l.contains("확장이 스스로 거르는 알림은 여기 보이지 않아요"), l);
            edits.clear();
            change = new AlertCommands.Targets.Change(true, true, false);
            Reply r = call(c, "alerts_mute", "dev 워커");
            assertFalse(r.error);
            assertEquals("ssh: 'dev 워커' 알림을 껐어요", r.text);
            r = call(c, "alerts_unmute", "dev 워커");
            assertTrue(r.text.startsWith("ssh: 'dev 워커' 알림을 다시 켰어요. 확장이 스스로 거르는"), r.text);
            assertEquals(List.of("+ssh dev 워커", "-ssh dev 워커"), edits);
            change = new AlertCommands.Targets.Change(true, false, false);
            assertTrue(call(c, "alerts_mute", "dev 워카").text.contains("아직 온 적이 없어요"));
            change = new AlertCommands.Targets.Change(false, true, true);
            r = call(c, "alerts_unmute", "x");
            assertTrue(r.error, "통째로 꺼져 있으면 켜졌다고 하지 않는다");
            assertTrue(r.text.contains("꺼져 있지 않았어요") && r.text.contains("통째로"), r.text);
            edits.clear();
            assertTrue(call(c, "alerts_mute", " ").error);
            assertTrue(edits.isEmpty());
        }
        assertTrue(phone.asked.isEmpty());
    }

    private Reply call(Commands cs, String name, String target) throws Exception {
        for (Command c : cs.all()) if (c.name.equals(name))
            return cs.run(new Call(c, new org.json.JSONObject().put("extension", "ssh").put("target", target), Commands.phoneIo(phone, t -> { })));
        throw new AssertionError(name);
    }

    /** 앱이 머신 붙기를 준비해 주지 않는 우분투에서는 도구의 설명만 읽고 쓸 수 있어야 한다 */
    @Test void 설명에_모르는_낱말이_없다() {
        for (Command c : plain.all()) for (String word : List.of("herdr", "패인", "머신", "machine", "pane", "alert-mute"))
            assertFalse((c.title + c.description() + c.inputSchema()).contains(word), c.name + ": " + word);
        assertEquals(List.of("extension", "target"), plain.all().stream().filter(c -> c.name.equals("alerts_mute")).findFirst().orElseThrow().params().stream().map(p -> p.name).toList());
    }

    // ================= 머신의 패인 =================
    @Test void 목록은_머신마다_패인과_끈_줄() {
        muted = "# 메모\nworker-*\n";
        assertEquals("dev\n  lead: 알림 옴\n  worker-1: 꺼짐 (worker-*)\n  끄기 목록: worker-*\ndown\n  읽지 못함: down 에 붙지 못했어요 (닿지 않음)\n아직 대상을 적어 알린 확장이 없고, 꺼 둔 대상도 없어요",
                run("alerts list").text, "닿지 않는 머신이 있어도 나머지는 보인다");
        assertTrue(run("alerts list down").error);
    }

    @Test void 끄기는_허용을_묻지_않고_맞는_패인을_말한다() {
        result = "added"; muted = "worker-*\n";
        Reply r = run("alerts mute dev worker-*");
        assertFalse(r.error);
        assertEquals("dev: 'worker-*' 알림을 껐어요. 지금 맞는 패인: worker-1", r.text);
        assertEquals(List.of("+dev worker-*"), edits);
        assertTrue(phone.asked.isEmpty());
        result = "same";
        assertTrue(run("alerts mute dev worker-*").text.contains("이미 꺼져 있어요"));
        result = "added"; muted = "wroker\n";
        assertTrue(run("alerts mute dev wroker").text.contains("맞는 에이전트 패인은 없어요"), "잘못 친 이름을 알아챈다");
    }

    @Test void 켜기() {
        result = "removed";
        assertEquals("dev: 'lead' 을(를) 끄기 목록에서 뺐어요. 다음 알림부터 다시 와요", run("alerts unmute dev lead").text);
        result = "none";
        Reply r = run("alerts unmute dev nope");
        assertFalse(r.error);
        assertTrue(r.text.contains("'nope' 이(가) 없어 바꾸지 않았어요"), r.text);
    }

    @Test void 묶음으로_아직_꺼져_있으면_켜졌다고_하지_않는다() {
        result = "none"; muted = "worker-*\n";
        Reply r = run("alerts unmute dev worker-1");
        assertTrue(r.error);
        assertTrue(r.text.contains("다른 줄로 아직 꺼져 있어요: worker-* "), r.text);
        result = "removed"; muted = "worker-1\n";
        r = run("alerts unmute dev worker-*");
        assertTrue(r.error);
        assertTrue(r.text.contains("worker-1 의 알림은"), r.text);
    }

    @Test void 못_바꿨으면_바꾸지_않았다고_답한다() {
        for (String line : List.of("alerts mute down lead", "alerts unmute down lead", "alerts mute -oProxyCommand=x lead")) {
            Reply r = run(line);
            assertTrue(r.error);
            assertTrue(r.text.contains("바꾸지 않았어요"), r.text);
        }
        assertTrue(edits.isEmpty(), "모르는 머신 이름은 ssh 로 넘기지 않는다");
        result = "fail";
        assertTrue(run("alerts mute dev lead").text.contains("바꾸지 않았어요"));
        result = "full";
        assertTrue(run("alerts mute dev lead").text.contains("가득"));
    }
}
