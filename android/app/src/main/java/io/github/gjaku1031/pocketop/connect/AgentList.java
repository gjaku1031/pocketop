package io.github.gjaku1031.pocketop.connect;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 머신 herdr 의 에이전트들 (#375): probe 함수 {@code pocketop_agents}(guest/assets/linux/pocketop-machine-probe)의 출력
 * ({@code @agents} 아래 {@code herdr agent list}, {@code @workspaces} 아래 {@code herdr workspace list},
 * {@code @panes} 아래 {@code herdr pane list}, {@code @tabs} 아래 {@code herdr tab list}, 각 JSON 한 줄,
 * {@code @mute} 아래 {@link AlertMute} 의 줄들)을 값으로. 사용자가 붙인 패인 이름은 pane list 의 label 에만 있다 (#388).
 * 안드로이드 API 를 쓰지 않는다 (AgentListTest, org.json 은 시험에서 진짜 구현).
 */
public final class AgentList {
    /** 받아들이는 pane_id 꼴 (herdr 는 "wT:p2" 처럼 쓴다) */
    private static final Pattern PANE = Pattern.compile("[A-Za-z0-9_][A-Za-z0-9_:.-]{0,63}");

    private AgentList() { }

    /** 에이전트 하나 (herdr agent list 의 한 칸) */
    public static final class Agent {
        /** name = 사람이 부르는 패인 이름 ({@link #name(String, String)}, #388), title = Claude 가 정하는 터미널 제목 (빈 글일 수 있다) */
        public final String paneId, agent, status, workspaceId, workspace, name, title;
        public final boolean focused;
        /** 스페이스 번호 (workspace list 의 number, herdr 알림 본문의 둘째 칸). 모르면 0 */
        public final int spaceNumber;
        /** herdr 의 state_change_seq (없으면 -1). 상태가 그대로여도 이 값이 바뀌면 다시 알린 것으로 본다 ({@link HerdrAlert}) */
        public final long seq;
        /** 탭 이름 (herdr 알림 본문의 셋째 칸). 모르면 빈 글 */
        public final String tab;
        /** 사용자가 붙인 이름만 (herdr pane·agent rename). 없으면 빈 글: herdr 화면은 그때 {@link #agent} 를 보인다 */
        public final String given;
        /** 머신에서 이 패인의 폰 알림을 껐다 ({@link AlertMute}) */
        public final boolean muted;

        public Agent(String paneId, String agent, String status, String workspaceId, String workspace, int spaceNumber,
                     String name, String title, boolean focused, long seq, String tab, boolean muted, String given) {
            this.given = given;
            this.paneId = paneId;
            this.agent = agent;
            this.status = status;
            this.workspaceId = workspaceId;
            this.workspace = workspace;
            this.spaceNumber = spaceNumber;
            this.name = name;
            this.title = title;
            this.focused = focused;
            this.seq = seq;
            this.tab = tab;
            this.muted = muted;
        }

        @Override public String toString() { return paneId + " " + agent + " " + status + (focused ? " focused" : "") + " seq " + seq; }
    }

    /** 받아들이는 꼴의 pane_id 인가 */
    public static boolean safePane(String paneId) { return paneId != null && PANE.matcher(paneId).matches(); }

    /**
     * pocketop_agents 출력 → 에이전트들 (herdr 가 준 순서). herdr 를 읽지 못했으면(@agents 칸이 비었거나 JSON 이 아님) null.
     * 꼴이 틀린 pane_id 의 칸은 뺀다.
     */
    public static List<Agent> parse(String text) {
        if (text == null) return null;
        String agents = null, workspaces = null, panes = null, tabs = null, sec = "";
        AlertMute mute = new AlertMute();
        for (String l : text.split("\n")) {
            String t = l.trim();
            if (t.startsWith("@")) { sec = t; continue; }
            if (t.isEmpty()) continue;
            if (sec.equals("@agents") && agents == null) agents = t;
            else if (sec.equals("@workspaces") && workspaces == null) workspaces = t;
            else if (sec.equals("@panes") && panes == null) panes = t;
            else if (sec.equals("@tabs") && tabs == null) tabs = t;
            else if (sec.equals("@mute")) mute.add(t);
        }
        if (agents == null) return null;
        Map<String, String> labels = new HashMap<>(), numbers = new HashMap<>();
        read(workspaces, "workspaces", "workspace_id", "label", labels);
        read(workspaces, "workspaces", "workspace_id", "number", numbers);
        Map<String, String> paneLabels = new HashMap<>();
        read(panes, "panes", "pane_id", "label", paneLabels);
        Map<String, String> tabLabels = new HashMap<>();
        read(tabs, "tabs", "tab_id", "label", tabLabels);
        try {
            JSONObject result = new JSONObject(agents).optJSONObject("result");
            JSONArray a = result == null ? null : result.optJSONArray("agents");
            if (a == null) return null;
            List<Agent> out = new ArrayList<>();
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null) continue;
                String pane = o.optString("pane_id", "");
                if (!safePane(pane)) continue;
                String ws = o.optString("workspace_id", "");
                // 이름: herdr pane rename(pane list 의 label) → herdr agent rename(agent list 의 name) → 폴더
                String label = paneLabels.containsKey(pane) ? paneLabels.get(pane) : "";
                if (label.trim().isEmpty()) label = text(o, "name");
                String name = name(label, text(o, "cwd"));
                String tab = tabLabels.get(text(o, "tab_id"));
                out.add(new Agent(pane, o.optString("agent", ""), o.optString("agent_status", "unknown"), ws,
                        labels.containsKey(ws) ? labels.get(ws) : "", number(numbers.get(ws)), name,
                        o.optString("terminal_title_stripped", "").trim(), o.optBoolean("focused", false),
                        o.optLong("state_change_seq", -1), tab == null ? "" : tab, mute.has(name), label.trim()));
            }
            return out;
        } catch (JSONException e) {
            return null;
        }
    }

    /**
     * 패인의 이름 (#388): 사용자가 붙인 herdr 패인 이름({@code herdr pane rename}), 없으면 worktree 폴더 이름(cwd 가 {@code …-wt/<이름>/…}),
     * 그것도 아니면 cwd 의 마지막 폴더 이름. 다 없으면 빈 글
     */
    static String name(String label, String cwd) {
        if (label != null && !label.trim().isEmpty()) return label.trim();
        if (cwd == null) return "";
        String[] parts = cwd.split("/");
        for (int i = 0; i + 1 < parts.length; i++)
            if (parts[i].endsWith("-wt") && !parts[i + 1].isEmpty()) return parts[i + 1];
        for (int i = parts.length - 1; i >= 0; i--)
            if (!parts[i].isEmpty()) return parts[i];
        return "";
    }

    /** JSON 의 글 칸 (없거나 null 이면 빈 글: optString 은 null 을 "null" 로 준다) */
    private static String text(JSONObject o, String key) {
        return o.isNull(key) ? "" : o.optString(key, "").trim();
    }

    private static int number(String s) {
        try { return s == null ? 0 : Integer.parseInt(s); } catch (NumberFormatException e) { return 0; }
    }

    /** herdr list 한 줄({"result":{"&lt;list&gt;":[…]}}) → id 칸: value 칸 (빈 값은 뺀다). 못 읽으면 into 그대로 (이름 없이 보인다) */
    private static void read(String json, String list, String id, String value, Map<String, String> into) {
        if (json == null) return;
        try {
            JSONObject result = new JSONObject(json).optJSONObject("result");
            JSONArray a = result == null ? null : result.optJSONArray(list);
            if (a == null) return;
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o != null && !text(o, value).isEmpty()) into.put(o.optString(id, ""), text(o, value));
            }
        } catch (JSONException e) {
            // 읽은 만큼만
        }
    }
}
