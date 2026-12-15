package io.github.gjaku1031.pocketop.connect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.List;

/** 머신 herdr 의 pocketop_agents 출력 읽기 (#375). 모양은 dev 의 herdr 0.9 출력 그대로 */
class AgentListTest {
    static final String AGENTS = "{\"id\":\"cli:agent:list\",\"result\":{\"agents\":["
            + "{\"agent\":\"claude\",\"agent_status\":\"blocked\",\"cwd\":\"/home/ubuntu\",\"focused\":false,\"name\":\"ui\",\"pane_id\":\"wT:p2\","
            + "\"revision\":2,\"state_change_seq\":168,\"tab_id\":\"wT:t1\",\"terminal_title\":\"◐ 세션 저장\",\"terminal_title_stripped\":\"세션 저장\",\"workspace_id\":\"wT\"},"
            + "{\"agent\":\"codex\",\"agent_status\":\"working\",\"focused\":true,\"name\":\"arch\",\"pane_id\":\"wT:p1\",\"terminal_title_stripped\":\"\",\"workspace_id\":\"wX\"},"
            + "{\"agent\":\"claude\",\"agent_status\":\"done\",\"pane_id\":\"$(rm -rf ~)\",\"workspace_id\":\"wT\"}"
            + "],\"type\":\"agent_list\"}}";
    static final String WORKSPACES = "{\"id\":\"cli:workspace:list\",\"result\":{\"type\":\"workspace_list\",\"workspaces\":["
            + "{\"active_tab_id\":\"wT:t1\",\"focused\":true,\"label\":\"Pocketop\",\"number\":1,\"workspace_id\":\"wT\"}]}}";
    /** herdr pane list: 사용자가 붙인 패인 이름(herdr pane rename)은 여기 label 에만 있다 (#388, 12-06 실기) */
    static final String PANES = "{\"id\":\"cli:pane:list\",\"result\":{\"panes\":["
            + "{\"agent\":\"claude\",\"agent_status\":\"blocked\",\"cwd\":\"/home/ubuntu\",\"focused\":false,\"label\":\"화면\",\"pane_id\":\"wT:p2\","
            + "\"revision\":4,\"scroll\":{\"max_offset_from_bottom\":0,\"offset_from_bottom\":0,\"viewport_rows\":58},\"tab_id\":\"wT:t1\",\"workspace_id\":\"wT\"},"
            + "{\"agent\":\"codex\",\"pane_id\":\"wT:p1\",\"tab_id\":\"wT:t1\",\"workspace_id\":\"wX\"}"
            + "],\"type\":\"pane_list\"}}";

    static String out(String agents, String workspaces) {
        return "@agents\n" + agents + "\n@workspaces\n" + workspaces + "\n";
    }

    static String out(String agents, String workspaces, String panes) {
        return out(agents, workspaces) + "@panes\n" + panes + "\n";
    }

    @Test
    void 에이전트와_스페이스_이름() {
        List<AgentList.Agent> a = AgentList.parse(out(AGENTS, WORKSPACES));
        assertEquals(2, a.size(), "꼴이 틀린 pane_id 칸은 뺀다");
        AgentList.Agent c = a.get(0);
        assertEquals("wT:p2", c.paneId);
        assertEquals("claude", c.agent);
        assertEquals("blocked", c.status);
        assertEquals("Pocketop", c.workspace);
        assertEquals("ui", c.name, "pane list 가 없으면 agent list 의 name");
        assertEquals(1, c.spaceNumber, "스페이스 번호 (herdr 알림 본문의 둘째 칸)");
        assertEquals(0, a.get(1).spaceNumber, "모르는 스페이스는 0");
        assertEquals("세션 저장", c.title, "터미널 제목은 따로");
        assertFalse(c.focused);
        AgentList.Agent x = a.get(1);
        assertEquals("arch", x.name);
        assertEquals("", x.title);
        assertEquals("", x.workspace, "모르는 스페이스는 빈 이름");
        assertTrue(x.focused);
    }

    static String agent(String extra) {
        return "{\"result\":{\"agents\":[{\"agent\":\"claude\",\"agent_status\":\"idle\",\"pane_id\":\"wT:p3\","
                + "\"terminal_title_stripped\":\"Claude 제목\",\"workspace_id\":\"wT\"" + extra + "}]}}";
    }

    static String nameOf(String extra) { return AgentList.parse(out(agent(extra), "")).get(0).name; }

    @Test
    void 이름은_pane_list_의_label_이_먼저_다음_agent_name() {
        List<AgentList.Agent> a = AgentList.parse(out(AGENTS, WORKSPACES, PANES));
        assertEquals("화면", a.get(0).name, "herdr pane rename 의 이름이 agent rename 의 name 보다 먼저");
        assertEquals("arch", a.get(1).name, "label 없는 패인은 agent name");
        String renamed = "{\"result\":{\"panes\":[{\"label\":\"이름시험\",\"pane_id\":\"wT:p3\"}]}}";
        assertEquals("이름시험", AgentList.parse(out(agent(",\"name\":null,\"cwd\":\"/home/ubuntu/pocketop-wt/388-pane-names\""), "", renamed)).get(0).name,
                "12-06 실기: agent list 의 name 은 null, pane list 의 label 만 있다");
        assertEquals("388-pane-names", AgentList.parse(out(agent(",\"cwd\":\"/home/ubuntu/pocketop-wt/388-pane-names\""), "", "not json")).get(0).name,
                "pane list 를 못 읽으면 대체 이름으로");
    }

    @Test
    void 이름은_패인_이름_다음_worktree_폴더_다음_cwd_폴더() {
        assertEquals("ui", nameOf(",\"name\":\"ui\",\"cwd\":\"/home/ubuntu/pocketop-wt/388-pane-names\""));
        assertEquals("388-pane-names", nameOf(",\"name\":null,\"cwd\":\"/home/ubuntu/pocketop-wt/388-pane-names\""), "JSON null 은 이름이 아니다");
        assertEquals("388-pane-names", nameOf(",\"name\":\"  \",\"cwd\":\"/home/ubuntu/pocketop-wt/388-pane-names\""));
        assertEquals("388-pane-names", nameOf(",\"cwd\":\"/home/ubuntu/pocketop-wt/388-pane-names/android/app\""),
                "worktree 안 깊은 폴더여도 worktree 이름");
        assertEquals("pocketop", nameOf(",\"cwd\":\"/home/ubuntu/pocketop/\""));
        assertEquals("", nameOf(""), "cwd 도 없으면 빈 이름 (화면은 pane_id)");
    }

    @Test
    void 스페이스_목록이_없어도_에이전트는_읽는다() {
        assertEquals(2, AgentList.parse(out(AGENTS, "")).size());
    }

    @Test
    void herdr_를_못_읽으면_null_빈_목록은_빈_목록() {
        assertNull(AgentList.parse(null));
        assertNull(AgentList.parse("@agents\n@workspaces\n"), "herdr 가 없거나 서버가 없음");
        assertNull(AgentList.parse(out("not json", WORKSPACES)));
        assertNull(AgentList.parse(out("{\"error\":{\"message\":\"x\"}}", "")));
        assertEquals(0, AgentList.parse(out("{\"result\":{\"agents\":[]}}", "")).size());
    }

    @Test
    void 셸에_넘길_pane_id_꼴() {
        assertTrue(AgentList.safePane("wT:p2"));
        assertTrue(AgentList.safePane("w-1.a_b:p10"));
        assertFalse(AgentList.safePane("wT:p2'; rm"));
        assertFalse(AgentList.safePane(""));
        assertFalse(AgentList.safePane(null));
    }

    /** agent list 의 첫 패인 (이름 ui, 탭 wT:t1) + 탭 목록 + 머신의 끄기 목록 파일 */
    static AgentList.Agent withMute(String mute) {
        return AgentList.parse(out(AGENTS, WORKSPACES)
                + "@tabs\n{\"result\":{\"tabs\":[{\"label\":\"작업\",\"tab_id\":\"wT:t1\"}]}}\n@mute\n" + mute).get(0);
    }

    @Test
    void 탭_이름과_폰_알림을_끈_패인() {
        assertEquals("작업", withMute("").tab);
        assertEquals("", AgentList.parse(out(AGENTS, WORKSPACES)).get(0).tab, "탭 목록이 없으면 빈 글");
        assertTrue(withMute("ui\n").muted, "이름이 맞음");
        assertFalse(withMute("arch\nui-2\nu\n").muted, "안 맞음: 이름 전체가 맞아야 한다");
        assertTrue(withMute("# 메모\n\narch\n  u*  \n").muted, "묶음 이름");
        assertFalse(withMute("").muted, "빈 목록");
        assertFalse(AgentList.parse(out(AGENTS, WORKSPACES)).get(0).muted, "목록 없음");
        assertFalse(withMute("[a-z]+\n.*x\n").muted, "* 말고는 글자 그대로");
    }

    @Test
    void 묶음_이름은_어디에나() {
        AlertMute m = new AlertMute();
        m.add("helper-*");
        m.add("*-시험-*");
        assertTrue(m.has("helper-3"));
        assertFalse(m.has("lead"));
        assertFalse(m.has("my-helper-3"));
        assertTrue(m.has("a-시험-b"));
        m.add("*");
        assertTrue(m.has("lead"));
        assertFalse(m.has(""), "이름을 모르면 끄지 않는다");
    }
}
