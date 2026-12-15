package io.github.gjaku1031.pocketop.connect;

import java.util.ArrayList;
import java.util.List;

/**
 * 머신 하나의 패인과 폰 알림 끄기 목록 ({@link AlertMute}): probe 함수 {@code pocketop_agents}·{@code pocketop_mute}
 * (guest/assets/linux/pocketop-machine-probe)의 출력을 값으로. 안드로이드 API 를 쓰지 않는다 (AlertMuteTest).
 */
public final class MachineAlerts {
    /** {@code pocketop_mute} 의 결과 */
    public enum Result { ADDED, SAME, FULL, REMOVED, NONE, FAIL }

    /** 고친 결과 (목록만 읽었으면 null) */
    public final Result result;
    /** 머신 herdr 의 에이전트 패인들 (herdr 를 못 읽으면 null) */
    public final List<AgentList.Agent> agents;
    private final AlertMute mute = new AlertMute();

    private MachineAlerts(Result result, List<AgentList.Agent> agents) { this.result = result; this.agents = agents; }

    public static MachineAlerts parse(String text) {
        Result r = null;
        List<String> muted = new ArrayList<>();
        String sec = "";
        for (String l : text.split("\n")) {
            String t = l.trim();
            if (t.startsWith("@")) { sec = t; if (sec.equals("@result")) r = Result.FAIL; continue; }
            if (sec.equals("@mute")) muted.add(t);
            else if (sec.equals("@result")) for (Result x : Result.values()) if (x.name().equalsIgnoreCase(t)) r = x;
        }
        MachineAlerts out = new MachineAlerts(r, AgentList.parse(text));
        for (String m : muted) out.mute.add(m);
        return out;
    }

    /** 목록 파일에 적힌 이름들 (묶음 포함) */
    public List<String> names() { return mute.names(); }

    /** 이 패인 이름의 알림을 끈 줄들 */
    public List<String> mutedBy(String name) { return mute.by(name); }

    /** 이 이름(묶음 포함)에 맞는 지금의 패인들 */
    public List<AgentList.Agent> matching(String name) {
        List<AgentList.Agent> out = new ArrayList<>();
        if (agents != null) for (AgentList.Agent a : agents) if (AlertMute.matches(name, a.name)) out.add(a);
        return out;
    }
}
