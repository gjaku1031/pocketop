package io.github.gjaku1031.pocketop.connect;

import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * herdr 에이전트 알림 → 어느 패인인지 (#388). herdr 의 에이전트 알림(OSC 9)에는 패인 이름도 pane id 도 없다:
 * 제목 "&lt;에이전트&gt; finished" / "&lt;에이전트&gt; needs attention", 본문 "&lt;스페이스&gt; · &lt;스페이스 번호&gt;[ · &lt;탭 이름&gt;]"
 * (herdr app/actions.rs agent_notification_delivery·notification_context, 번호는 ws_idx + 1). 그래서 붙은 머신의 {@code herdr agent list} 에서 찾는다:
 * 확인 필요 = 그 스페이스의 blocked 패인, 끝남 = 그 스페이스의 idle·done 패인. 여럿이면 state_change_seq 가 가장 큰 것.
 * 이미 알린 (패인, seq) 는 건너뛴다: 같은 스페이스에서 연달아 끝난 두 패인의 둘째 알림이 첫 패인을 다시 가리키지 않게.
 * 찾으면 제목 = 패인 이름, 본문 = "끝남"/"확인 필요" · 스페이스. 안드로이드 API 를 쓰지 않는다 (HerdrAlertTest).
 */
public final class HerdrAlert {
    private static final String FINISHED = " finished", ATTENTION = " needs attention";
    /** herdr 본문의 칸 나눔 */
    private static final String SEP = " · ";
    /** 본문 꼴: 스페이스 · 스페이스 번호 [· 탭 이름] */
    private static final Pattern BODY = Pattern.compile("(.+?) · (\\d+)(?: · .*)?");

    /** 폰 알림 제목 (패인 이름, 비면 pane id) · 본문 · 그 패인 (알림 id 를 패인마다 따로) */
    public final String title, body, paneId;
    /** 이 알림이 가리킨 (패인, seq): 다음 찾기의 told 에 넣는다 */
    public final String event;

    private HerdrAlert(String title, String body, String paneId, String event) {
        this.title = title;
        this.body = body;
        this.paneId = paneId;
        this.event = event;
    }

    /** herdr 에이전트 알림인가: 제목 꼴과 본문 꼴 둘 다 ({@code herdr notification show} 같은 것은 아니다) */
    public static boolean isAgent(String title, String body) {
        return title != null && body != null && (title.endsWith(FINISHED) || title.endsWith(ATTENTION)) && title.indexOf(' ') > 0
                && BODY.matcher(body).matches();
    }

    /**
     * 알림이 가리키는 패인. 에이전트 알림이 아니거나, 목록이 없거나(null), 맞는 패인이 없으면 null
     * @param told 이미 알린 {@link #event} 들 (건너뛴다)
     */
    public static HerdrAlert find(String title, String body, List<AgentList.Agent> agents, Set<String> told) {
        if (agents == null || !isAgent(title, body)) return null;
        Matcher m = BODY.matcher(body);
        if (!m.matches()) return null;
        String space = m.group(1);
        int number = Integer.parseInt(m.group(2));
        boolean blocked = title.endsWith(ATTENTION);
        AgentList.Agent best = null;
        for (AgentList.Agent a : agents) {
            boolean state = blocked ? a.status.equals("blocked") : a.status.equals("idle") || a.status.equals("done");
            if (!state || !a.workspace.equals(space) || (a.spaceNumber > 0 && a.spaceNumber != number)) continue;
            if (told.contains(event(a))) continue;
            if (best == null || a.seq > best.seq) best = a;
        }
        if (best == null) return null;
        return new HerdrAlert(best.name.isEmpty() ? best.paneId : best.name,
                (blocked ? "확인 필요" : "끝남") + SEP + best.workspace, best.paneId, event(best));
    }

    private static String event(AgentList.Agent a) { return a.paneId + "#" + a.seq; }
}
