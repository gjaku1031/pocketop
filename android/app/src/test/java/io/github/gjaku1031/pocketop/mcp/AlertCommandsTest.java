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

    final Commands cs = new Commands();
    {
        AlertCommands.add(cs, new AlertCommands.Port() {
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

    Reply run(String line) {
        Commands.Parsed p = cs.parse(line);
        return cs.run(new Call(p.command, p.args, Commands.phoneIo(phone, t -> { })));
    }

    @Test void 목록은_머신마다_패인과_끈_줄() {
        muted = "# 메모\nworker-*\n";
        assertEquals("dev\n  lead: 알림 옴\n  worker-1: 꺼짐 (worker-*)\n  끄기 목록: worker-*\ndown\n  읽지 못함: down 에 붙지 못했어요 (닿지 않음)",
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
