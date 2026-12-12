package io.github.gjaku1031.pocketop.mcp;

import io.github.gjaku1031.pocketop.connect.AgentList;
import io.github.gjaku1031.pocketop.connect.MachineAlerts;
import io.github.gjaku1031.pocketop.failure.FailureText;
import io.github.gjaku1031.pocketop.failure.ShownFailure;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 패인별 폰 알림 끄기 명령. 원본은 머신의 목록 파일({@code ~/.config/deck/alert-mute}) 하나이고 앱은 기억하지 않는다:
 * 부를 때마다 머신에서 읽고 고친다. 되돌릴 수 있어 폰 허용을 받지 않는다.
 */
public final class AlertCommands {
    /** 머신들. 운영은 connect.MachineLink (막힌다). 못 하면 까닭과 바뀌었는지를 적은 ShownFailure */
    public interface Port {
        /** 게스트 ~/.ssh/config 의 머신 이름들 */
        List<String> machines();
        MachineAlerts read(String machine) throws IOException;
        /** 목록에 이름을 넣거나(mute) 뺀 뒤의 값 */
        MachineAlerts edit(String machine, boolean mute, String name) throws IOException;
    }

    private AlertCommands() { }

    public static void add(Commands cs, Port port) {
        cs.add(Command.of("alerts_list", "패인 알림 보기")
                .desc("herdr 머신마다 에이전트 패인과, 그 패인의 폰 알림(진동·알림)이 꺼졌는지, 머신의 끄기 목록(~/.config/deck/alert-mute)에 적힌 이름을 보인다.")
                .optStr("machine", "머신 이름 (게스트 ~/.ssh/config 의 Host). 비우면 모든 머신")
                .readOnly()
                .body(call -> {
                    if (call.has("machine")) {
                        String m = machine(port, call, "");
                        return Reply.ok(m + "\n" + list(port.read(m)));
                    }
                    List<String> all = port.machines();
                    if (all.isEmpty()) return Reply.ok("머신이 없어요 (게스트 ~/.ssh/config 에 Host 가 없음)");
                    // 닿지 않는 머신 하나가 나머지를 기다리게 하지 않는다
                    return Reply.ok(all.parallelStream().map(m -> {
                        try { return m + "\n" + list(port.read(m)); }
                        catch (IOException e) { return m + "\n  " + FailureText.of(Commands.TAG, "읽지 못함", e); }
                    }).collect(Collectors.joining("\n")));
                }));
        cs.add(Command.of("alerts_mute", "패인 알림 끄기")
                .desc("herdr 패인의 폰 알림(진동·알림)을 끈다. 다음 알림부터 듣는다. 패인 이름은 alerts_list 에 보이는 것, worker-* 처럼 * 로 묶을 수도 있다. 되돌리기는 alerts_unmute.")
                .str("machine", "머신 이름 (게스트 ~/.ssh/config 의 Host)")
                .str("pane", "패인 이름 또는 묶음 (worker-*)")
                .body(call -> mute(port, call)));
        cs.add(Command.of("alerts_unmute", "패인 알림 켜기")
                .desc("alerts_mute 로 끈 이름을 목록에서 빼 폰 알림을 다시 받는다. 목록에 적힌 글 그대로 준다 (묶음 worker-* 로 껐으면 worker-*).")
                .str("machine", "머신 이름 (게스트 ~/.ssh/config 의 Host)")
                .str("pane", "목록에 적힌 이름 (alerts_list 의 '끄기 목록')")
                .body(call -> unmute(port, call)));
    }

    /** 아는 머신만 받는다: 이름은 ssh 의 인자가 되므로 - 로 시작하는 것 같은 글을 넘기지 않는다 */
    private static String machine(Port port, Call call, String untouched) throws ShownFailure {
        String m = call.str("machine");
        List<String> all = port.machines();
        if (!all.contains(m)) throw new ShownFailure("모르는 머신이에요: " + m + " (있는 머신: " + (all.isEmpty() ? "없음" : String.join(", ", all)) + ")" + untouched);
        return m;
    }

    private static String list(MachineAlerts a) {
        StringBuilder sb = new StringBuilder();
        if (a.agents == null) sb.append("  패인을 읽지 못했어요 (herdr 가 없거나 꺼져 있음)\n");
        else if (a.agents.isEmpty()) sb.append("  에이전트 패인 없음\n");
        else for (AgentList.Agent p : a.agents) {
            List<String> by = a.mutedBy(p.name);
            sb.append("  ").append(p.name.isEmpty() ? p.paneId + " (이름 없음)" : p.name).append(": ")
                    .append(by.isEmpty() ? "알림 옴" : "꺼짐 (" + String.join(", ", by) + ")").append('\n');
        }
        return sb.append("  끄기 목록: ").append(a.names().isEmpty() ? "비어 있음" : String.join(", ", a.names())).toString();
    }

    private static Reply mute(Port port, Call call) throws IOException {
        String m = machine(port, call, ". 바꾸지 않았어요"), name = call.str("pane");
        MachineAlerts a = port.edit(m, true, name);
        if (a.result == MachineAlerts.Result.FULL) return Reply.fail(m + " 의 끄기 목록이 가득 찼어요 (200줄). 바꾸지 않았어요");
        if (a.result != MachineAlerts.Result.ADDED && a.result != MachineAlerts.Result.SAME) return notWritten(m);
        List<AgentList.Agent> now = a.matching(name);
        return Reply.ok(m + ": '" + name + "' 알림" + (a.result == MachineAlerts.Result.SAME ? "은 이미 꺼져 있어요" : "을 껐어요")
                + (a.agents == null ? "" : now.isEmpty() ? ". 지금 이 이름에 맞는 에이전트 패인은 없어요 (이름은 alerts_list 로 봐요)" : ". 지금 맞는 패인: " + names(now)));
    }

    private static Reply unmute(Port port, Call call) throws IOException {
        String m = machine(port, call, ". 바꾸지 않았어요"), name = call.str("pane");
        MachineAlerts a = port.edit(m, false, name);
        if (a.result != MachineAlerts.Result.REMOVED && a.result != MachineAlerts.Result.NONE) return notWritten(m);
        boolean removed = a.result == MachineAlerts.Result.REMOVED;
        String did = m + ": " + (removed ? "'" + name + "' 을(를) 끄기 목록에서 뺐어요" : "끄기 목록에 '" + name + "' 이(가) 없어 바꾸지 않았어요");
        // 다른 줄(묶음)이 아직 끄고 있으면 켜진 것이 아니다
        List<String> by = a.mutedBy(name);
        List<AgentList.Agent> still = a.matching(name).stream().filter(p -> p.muted).collect(Collectors.toList());
        if (by.isEmpty() && still.isEmpty()) return Reply.ok(did + (removed ? ". 다음 알림부터 다시 와요" : ". 이 이름의 알림은 꺼져 있지 않아요"));
        List<String> lines = new ArrayList<>(by);
        for (AgentList.Agent p : still) lines.addAll(a.mutedBy(p.name));
        return Reply.fail(did + ". 그런데 " + (still.isEmpty() ? "이 이름" : names(still)) + " 의 알림은 다른 줄로 아직 꺼져 있어요: "
                + lines.stream().distinct().collect(Collectors.joining(", ")) + " (켜려면 그 이름을 alerts_unmute)");
    }

    private static Reply notWritten(String machine) {
        return Reply.fail(machine + " 의 ~/.config/deck/alert-mute 를 고치지 못했어요 (파일·폴더 권한을 보세요). 바꾸지 않았어요");
    }

    private static String names(List<AgentList.Agent> as) { return as.stream().map(p -> p.name).distinct().collect(Collectors.joining(", ")); }
}
