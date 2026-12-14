package io.github.gjaku1031.pocketop.connect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * herdr 에이전트 알림 → 어느 패인인지 (#388). 제목·본문은 herdr 0.9 의 꼴 그대로
 * ("claude finished" / "claude needs attention", 본문 "&lt;스페이스&gt; · &lt;번호&gt;[ · &lt;탭 이름&gt;]", app/actions.rs).
 */
class HerdrAlertTest {
    static AgentList.Agent pane(String id, String status, String space, String name, long seq) {
        return new AgentList.Agent(id, "claude", status, "w", space, 1, name, "터미널 제목", false, seq, "", false, "");
    }

    /** Pocketop 스페이스의 탭 tab 에 있는 패인. 이름이 helper- 로 시작하면 폰 알림을 끈 패인 */
    static AgentList.Agent inTab(String tab, String name, String status, long seq) {
        return new AgentList.Agent("wT:" + name, "claude", status, "w", "Pocketop", 1, name, "", false, seq, tab, name.startsWith("helper-"), "");
    }

    /** dev 의 같은 탭 두 패인 (ui·arch) + 다른 스페이스의 한 패인 */
    static final List<AgentList.Agent> PANES = List.of(
            pane("wT:p2", "idle", "Pocketop", "ui", 250),
            pane("wT:p1", "blocked", "Pocketop", "arch", 244),
            pane("wX:p1", "done", "Other", "build", 300));

    static HerdrAlert find(String title, String body, List<AgentList.Agent> agents) {
        return HerdrAlert.find(title, body, agents, Set.of());
    }

    @Test
    void 확인_필요는_그_스페이스의_blocked_패인() {
        HerdrAlert a = find("claude needs attention", "Pocketop · 1", PANES);
        assertEquals("arch", a.title);
        assertEquals("확인 필요 · Pocketop", a.body);
        assertEquals("wT:p1", a.paneId);
    }

    @Test
    void 끝남은_그_스페이스에서_idle_done_중_가장_최근에_바뀐_패인() {
        List<AgentList.Agent> both = List.of(
                pane("wT:p2", "idle", "Pocketop", "ui", 250),
                pane("wT:p1", "done", "Pocketop", "arch", 260),
                pane("wX:p1", "done", "Other", "build", 300));
        HerdrAlert a = find("claude finished", "Pocketop · 1 · 작업", both);
        assertEquals("arch", a.title, "같은 탭 두 패인: state_change_seq 가 큰 쪽");
        assertEquals("끝남 · Pocketop", a.body);
        assertEquals("wT:p1", a.paneId);
        assertEquals("ui", find("claude finished", "Pocketop · 1", PANES).title, "blocked 패인은 끝남이 아니다");
    }

    @Test
    void 못_찾으면_null() {
        assertNull(find("claude needs attention", "Other · 2", PANES), "그 스페이스에 blocked 패인이 없다");
        assertNull(find("claude finished", "없는 스페이스 · 3", PANES));
        assertNull(find("claude finished", "Pocketop · 1", List.of()));
        assertNull(find("claude finished", "Pocketop · 1", null), "머신 목록을 못 읽음");
        assertNull(find("빌드", "끝남", PANES), "에이전트 알림이 아니다");
    }

    @Test
    void 패인_이름이_비면_pane_id() {
        HerdrAlert a = find("claude needs attention", "Pocketop · 1", List.of(pane("wT:p9", "blocked", "Pocketop", "", 1)));
        assertEquals("wT:p9", a.title);
    }

    @Test
    void 에이전트_알림만_패인을_찾는다() {
        assertTrue(HerdrAlert.isAgent("claude finished", "Pocketop · 1"));
        assertTrue(HerdrAlert.isAgent("codex needs attention", "Pocketop · 12 · 작업 · 둘"));
        assertFalse(HerdrAlert.isAgent("빌드 끝", "Pocketop · 1"), "herdr notification show 같은 것은 그대로");
        assertFalse(HerdrAlert.isAgent("claude finished", "빌드가 끝났어요"), "본문이 '<스페이스> · <번호>' 꼴이 아니다");
        assertFalse(HerdrAlert.isAgent("claude finished", "Pocketop · 일"));
        assertFalse(HerdrAlert.isAgent("", "Pocketop · 1"));
    }

    @Test
    void 스페이스_번호가_다르면_다른_스페이스() {
        assertNull(find("claude needs attention", "Pocketop · 2", PANES), "본문 둘째 칸 = 스페이스 번호 (workspace list 의 number)");
        AgentList.Agent unknown = new AgentList.Agent("wT:p5", "claude", "blocked", "w", "Pocketop", 0, "번호 모름", "", false, 1, "", false, "");
        assertEquals("번호 모름", find("claude needs attention", "Pocketop · 2", List.of(unknown)).title, "번호를 모르면 이름만 본다");
    }

    @Test
    void 이미_알린_패인_상태는_건너뛰고_다음_후보() {
        List<AgentList.Agent> both = List.of(pane("wT:p2", "idle", "Pocketop", "ui", 250), pane("wT:p1", "done", "Pocketop", "arch", 260));
        Set<String> told = new HashSet<>();
        HerdrAlert first = HerdrAlert.find("claude finished", "Pocketop · 1", both, told);
        assertEquals("arch", first.title);
        told.add(first.event);
        assertEquals("ui", HerdrAlert.find("claude finished", "Pocketop · 1", both, told).title, "연달아 끝난 두 패인: 둘째 알림은 다른 패인");
        told.add("wT:p2#250");
        assertNull(HerdrAlert.find("claude finished", "Pocketop · 1", both, told), "다 알렸으면 못 찾음 (herdr 글 그대로)");
    }

    @Test
    void 끈_패인의_끝남과_확인_필요는_끈_알림_안_끈_패인은_그대로() {
        List<AgentList.Agent> agents = List.of(inTab("Main", "lead", "idle", 300), inTab("Workers", "helper-1", "done", 310));
        HerdrAlert helper = find("claude finished", "Pocketop · 1 · Workers", agents);
        assertTrue(helper.muted);
        assertEquals("helper-1", helper.title);
        HerdrAlert lead = find("claude finished", "Pocketop · 1 · Main", agents);
        assertFalse(lead.muted);
        assertEquals("lead", lead.title, "탭 이름으로 가른다: seq 는 끈 패인이 크다");
        assertTrue(find("claude needs attention", "Pocketop · 1 · Workers", List.of(inTab("Workers", "helper-1", "blocked", 5))).muted);
    }

    @Test
    void 끝난_직후_다시_일하는_끈_패인도_끈_알림() {
        List<AgentList.Agent> agents = List.of(inTab("Main", "lead", "idle", 300), inTab("Workers", "helper-1", "working", 312),
                inTab("Workers", "helper-2", "working", 200));
        HerdrAlert a = find("claude finished", "Pocketop · 1 · Workers", agents);
        assertTrue(a.muted, "어느 것인지는 몰라도 그 탭의 패인은 모두 껐다");
        assertNull(a.event);
    }

    @Test
    void 어느_패인인지_확실하지_않으면_끄지도_이름을_붙이지도_않는다() {
        // 탭이 하나라 본문에 탭 이름이 없다
        assertNull(find("claude finished", "Pocketop · 1", List.of(inTab("1", "lead", "idle", 300), inTab("1", "helper-1", "working", 312))),
                "끈 패인이 끝나고 다시 시작한 것일 수 있다: lead 가 끝났다고 하지 않는다");
        assertNull(find("claude finished", "Pocketop · 1", List.of(inTab("1", "lead", "working", 312), inTab("1", "helper-1", "idle", 300))),
                "lead 가 끝나고 다시 시작한 것일 수 있다: 끄지 않는다");
        assertNull(find("claude finished", "Pocketop · 1", List.of(inTab("1", "lead", "working", 312), inTab("1", "helper-1", "working", 300))));
        assertTrue(find("claude finished", "Pocketop · 1", List.of(inTab("1", "lead", "working", 300), inTab("1", "helper-1", "idle", 312))).muted,
                "lead 는 끈 패인이 끝나기 전부터 일하고 있었다");
        assertNull(find("claude finished", "Pocketop · 1 · 없는 탭", List.of(inTab("Workers", "helper-1", "idle", 1))), "패인 못 찾음: 끄지 않는다");
    }

    @Test
    void 한_탭에_아직_안_알린_안_끈_패인이_같은_상태면_끄지_않는다() {
        for (String[] k : new String[][]{{"claude finished", "idle"}, {"claude needs attention", "blocked"}}) {
            List<AgentList.Agent> agents = List.of(inTab("1", "lead", k[1], 300), inTab("1", "helper-1", k[1], 312));
            assertNull(find(k[0], "Pocketop · 1", agents), k[0] + ": lead 의 알림일 수 있다");
            HerdrAlert a = HerdrAlert.find(k[0], "Pocketop · 1", agents, Set.of("wT:lead#300"));
            assertTrue(a.muted, k[0] + ": lead 는 이미 알렸으니 끈 패인의 것");
            assertEquals("helper-1", a.title);
        }
    }
}
