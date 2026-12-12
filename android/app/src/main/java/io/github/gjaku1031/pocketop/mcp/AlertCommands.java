package io.github.gjaku1031.pocketop.mcp;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.connect.AgentList;
import io.github.gjaku1031.pocketop.connect.MachineAlerts;
import io.github.gjaku1031.pocketop.failure.FailureText;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.text.Texts;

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
        cs.add(Command.of("alerts_list", Texts.get(R.string.alerts_list_title))
                .desc(Texts.get(R.string.alerts_list_desc))
                .optStr("machine", Texts.get(R.string.alerts_arg_machine_optional))
                .readOnly()
                .body(call -> {
                    if (call.has("machine")) {
                        String m = machine(port, call, "");
                        return Reply.ok(m + "\n" + list(port.read(m)));
                    }
                    List<String> all = port.machines();
                    if (all.isEmpty()) return Reply.ok(Texts.get(R.string.alerts_no_machine));
                    // 닿지 않는 머신 하나가 나머지를 기다리게 하지 않는다
                    return Reply.ok(all.parallelStream().map(m -> {
                        try { return m + "\n" + list(port.read(m)); }
                        catch (IOException e) { return m + "\n  " + FailureText.of(Commands.TAG, Texts.get(R.string.alerts_unread), e); }
                    }).collect(Collectors.joining("\n")));
                }));
        cs.add(Command.of("alerts_mute", Texts.get(R.string.alerts_mute_title))
                .desc(Texts.get(R.string.alerts_mute_desc))
                .str("machine", Texts.get(R.string.alerts_arg_machine))
                .str("pane", Texts.get(R.string.alerts_mute_arg_pane))
                .body(call -> mute(port, call)));
        cs.add(Command.of("alerts_unmute", Texts.get(R.string.alerts_unmute_title))
                .desc(Texts.get(R.string.alerts_unmute_desc))
                .str("machine", Texts.get(R.string.alerts_arg_machine))
                .str("pane", Texts.get(R.string.alerts_unmute_arg_pane))
                .body(call -> unmute(port, call)));
    }

    /** 아는 머신만 받는다: 이름은 ssh 의 인자가 되므로 - 로 시작하는 것 같은 글을 넘기지 않는다 */
    private static String machine(Port port, Call call, String untouched) throws ShownFailure {
        String m = call.str("machine");
        List<String> all = port.machines();
        if (!all.contains(m)) throw new ShownFailure(Texts.get(R.string.alerts_unknown_machine, m, all.isEmpty() ? Texts.get(R.string.alerts_none) : String.join(", ", all)) + untouched);
        return m;
    }

    private static String list(MachineAlerts a) {
        StringBuilder sb = new StringBuilder();
        if (a.agents == null) sb.append("  ").append(Texts.get(R.string.alerts_panes_unread)).append('\n');
        else if (a.agents.isEmpty()) sb.append("  ").append(Texts.get(R.string.alerts_no_panes)).append('\n');
        else for (AgentList.Agent p : a.agents) {
            List<String> by = a.mutedBy(p.name);
            sb.append("  ").append(p.name.isEmpty() ? Texts.get(R.string.alerts_unnamed, p.paneId) : p.name).append(": ")
                    .append(by.isEmpty() ? Texts.get(R.string.alerts_on) : Texts.get(R.string.alerts_off, String.join(", ", by))).append('\n');
        }
        return sb.append("  ").append(Texts.get(R.string.alerts_muted, a.names().isEmpty() ? Texts.get(R.string.alerts_muted_empty) : String.join(", ", a.names()))).toString();
    }

    private static Reply mute(Port port, Call call) throws IOException {
        String m = machine(port, call, Texts.get(R.string.alerts_untouched)), name = call.str("pane");
        MachineAlerts a = port.edit(m, true, name);
        if (a.result == MachineAlerts.Result.FULL) return Reply.fail(Texts.get(R.string.alerts_full, m));
        if (a.result != MachineAlerts.Result.ADDED && a.result != MachineAlerts.Result.SAME) return notWritten(m);
        List<AgentList.Agent> now = a.matching(name);
        return Reply.ok(Texts.get(a.result == MachineAlerts.Result.SAME ? R.string.alerts_already_off : R.string.alerts_turned_off, m, name)
                + (a.agents == null ? "" : now.isEmpty() ? Texts.get(R.string.alerts_no_match) : Texts.get(R.string.alerts_match, names(now))));
    }

    private static Reply unmute(Port port, Call call) throws IOException {
        String m = machine(port, call, Texts.get(R.string.alerts_untouched)), name = call.str("pane");
        MachineAlerts a = port.edit(m, false, name);
        if (a.result != MachineAlerts.Result.REMOVED && a.result != MachineAlerts.Result.NONE) return notWritten(m);
        boolean removed = a.result == MachineAlerts.Result.REMOVED;
        String did = Texts.get(removed ? R.string.alerts_removed : R.string.alerts_not_listed, m, name);
        // 다른 줄(묶음)이 아직 끄고 있으면 켜진 것이 아니다
        List<String> by = a.mutedBy(name);
        List<AgentList.Agent> still = a.matching(name).stream().filter(p -> p.muted).collect(Collectors.toList());
        if (by.isEmpty() && still.isEmpty()) return Reply.ok(did + Texts.get(removed ? R.string.alerts_back_on : R.string.alerts_was_on));
        List<String> lines = new ArrayList<>(by);
        for (AgentList.Agent p : still) lines.addAll(a.mutedBy(p.name));
        return Reply.fail(did + Texts.get(R.string.alerts_still_off, still.isEmpty() ? Texts.get(R.string.alerts_this_name) : names(still),
                lines.stream().distinct().collect(Collectors.joining(", "))));
    }

    private static Reply notWritten(String machine) {
        return Reply.fail(Texts.get(R.string.alerts_not_written, machine));
    }

    private static String names(List<AgentList.Agent> as) { return as.stream().map(p -> p.name).distinct().collect(Collectors.joining(", ")); }
}
