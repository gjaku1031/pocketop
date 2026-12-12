package io.github.gjaku1031.pocketop.connect;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.ArrayList;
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
 * 탭 이름을 알면 그 탭에서만 찾는다.
 * 끝난 직후 다시 일을 시작한 패인은 읽은 목록에서 이미 idle 이 아니다: 고른 패인보다 나중에 상태가 바뀐 다른 패인이 있으면 그 패인의 끝남일 수도
 * 있으니 이름을 붙이지 않는다.
 * 알림을 냈을 수 있는 패인이 모두 폰 알림을 끈 패인({@link AgentList.Agent#muted})일 때만 {@link #muted} 다. 끈 패인을 골랐어도 같은 상태이고
 * 아직 알리지 않은 안 끈 패인이 있으면 그 패인의 알림일 수 있으니 끄지 않는다: 뒤따라올 알림을 믿고 끄면, 끈 패인이 곧바로 다시 일할 때 herdr 가
 * 그 알림을 버려 안 끈 패인의 알림을 잃는다.
 * 찾으면 제목 = 패인 이름, 본문 = "끝남"/"확인 필요" · 스페이스. 안드로이드 API 를 쓰지 않는다 (HerdrAlertTest).
 */
public final class HerdrAlert {
    private static final String FINISHED = " finished", ATTENTION = " needs attention";
    /** herdr 본문의 칸 나눔 */
    private static final String SEP = " · ";
    /** 본문 꼴: 스페이스 · 스페이스 번호 [· 탭 이름] */
    private static final Pattern BODY = Pattern.compile("(.+?) · (\\d+)(?: · (.*))?");

    /** 폰 알림 제목 (패인 이름, 비면 pane id) · 본문 · 그 패인 (알림 id 를 패인마다 따로) */
    public final String title, body, paneId;
    /** 이 알림이 가리킨 (패인, seq): 다음 찾기의 told 에 넣는다. 끈 패인 중 어느 것인지 모르면 null (그때 paneId 도 null) */
    public final String event;
    /** 폰 알림을 끈 패인의 것이다: 진동도 알림도 내지 않는다 */
    public final boolean muted;

    private HerdrAlert(String title, String body, String paneId, String event, boolean muted) {
        this.title = title;
        this.body = body;
        this.paneId = paneId;
        this.event = event;
        this.muted = muted;
    }

    /** herdr 에이전트 알림인가: 제목 꼴과 본문 꼴 둘 다 ({@code herdr notification show} 같은 것은 아니다) */
    public static boolean isAgent(String title, String body) {
        return title != null && body != null && (title.endsWith(FINISHED) || title.endsWith(ATTENTION)) && title.indexOf(' ') > 0
                && BODY.matcher(body).matches();
    }

    /**
     * 알림이 가리키는 패인. 에이전트 알림이 아니거나, 목록이 없거나(null), 맞는 패인이 없거나, 어느 패인인지 확실하지 않으면 null
     * @param told 이미 알린 {@link #event} 들 (건너뛴다)
     */
    public static HerdrAlert find(String title, String body, List<AgentList.Agent> agents, Set<String> told) {
        if (agents == null || !isAgent(title, body)) return null;
        Matcher m = BODY.matcher(body);
        if (!m.matches()) return null;
        String space = m.group(1);
        int number = Integer.parseInt(m.group(2));
        String tab = m.group(3) == null ? "" : m.group(3).trim();
        boolean blocked = title.endsWith(ATTENTION);
        List<AgentList.Agent> scope = new ArrayList<>();   // 본문이 가리키는 자리의, 아직 알리지 않은 패인들
        AgentList.Agent best = null;
        for (AgentList.Agent a : agents) {
            if (!a.workspace.equals(space) || (a.spaceNumber > 0 && a.spaceNumber != number)) continue;
            if (!tab.isEmpty() && !a.tab.isEmpty() && !a.tab.equals(tab)) continue;
            if (told.contains(event(a))) continue;
            scope.add(a);
            if (inState(a, blocked) && (best == null || a.seq > best.seq)) best = a;
        }
        boolean sure = best != null, muted = !scope.isEmpty() && (best == null || best.muted);
        for (AgentList.Agent a : scope) {
            if (a == best || (best != null && !maybe(a, best, blocked))) continue;
            sure = false;
            muted &= a.muted;
        }
        if (!sure) return muted ? new HerdrAlert("", "", null, null, true) : null;
        return new HerdrAlert(best.name.isEmpty() ? best.paneId : best.name,
                Texts.get(blocked ? R.string.agent_blocked : R.string.agent_done) + SEP + best.workspace, best.paneId, event(best), muted);
    }

    /** 고른 패인 best 말고 a 가 낸 알림일 수도 있나 */
    private static boolean maybe(AgentList.Agent a, AgentList.Agent best, boolean blocked) {
        // 같은 상태로 남은 패인: 둘 다 알릴 것이면 순서가 바뀌어도 잃는 것이 없다. 끈 패인을 골랐는데 a 는 안 껐을 때만 문제다
        if (inState(a, blocked)) return best.muted && !a.muted;
        // 상태가 또 바뀐 패인: 확인 필요는 사람이 답해야 풀리므로 blocked 패인이 있으면 그것이다
        return !blocked && a.seq > best.seq;
    }

    /** 그 알림을 낸 뒤 그대로인 상태인가 */
    private static boolean inState(AgentList.Agent a, boolean blocked) {
        return blocked ? a.status.equals("blocked") : a.status.equals("idle") || a.status.equals("done");
    }

    private static String event(AgentList.Agent a) { return a.paneId + "#" + a.seq; }
}
