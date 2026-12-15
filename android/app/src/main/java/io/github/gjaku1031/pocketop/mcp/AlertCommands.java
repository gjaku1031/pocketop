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
 * 알림을 보고 끄고 켜는 명령 (ADR-0063). 사람이 "그 알림 좀 꺼 줘" 라고 시키면 Claude 가 부른다. 되돌릴 수 있어 폰 허용을 받지 않는다.
 * 확장의 알림은 대상마다 ({@link Targets}). 앱이 머신 붙기를 준비해 준 우분투에서만 머신과 패인으로도 부른다 ({@link Port}):
 * 그 원본은 머신의 목록 파일({@code ~/.config/pocketop/alert-mute}) 하나이고 앱은 기억하지 않는다. 앱의 herdr 와 함께 없어진다 (#187).
 */
public final class AlertCommands {
    /** 확장의 알림의 대상. 운영은 extension.AlertTargets */
    public interface Targets {
        record Item(String target, boolean off) { }
        /** @param off 이 확장의 알림을 통째로 꺼 두었다 */
        record Ext(String id, String name, boolean off, List<Item> targets) { }
        /** @param heard 이 대상의 알림이 온 적이 있거나 꺼 둔 것이다. extensionOff 확장이 통째로 꺼져 있다 */
        record Change(boolean changed, boolean heard, boolean extensionOff) { }

        /** 앱이 켜진 뒤 알림이 온 대상과 꺼 둔 대상 */
        List<Ext> list();
        Change set(String extension, String target, boolean off) throws ShownFailure;
    }

    /** 머신들. 운영은 connect.MachineLink (막힌다). 못 하면 까닭과 바뀌었는지를 적은 ShownFailure */
    public interface Port {
        /** 게스트 ~/.ssh/config 의 머신 이름들 */
        List<String> machines();
        MachineAlerts read(String machine) throws IOException;
        /** 목록에 이름을 넣거나(mute) 뺀 뒤의 값 */
        MachineAlerts edit(String machine, boolean mute, String name) throws IOException;
    }

    private AlertCommands() { }

    /** @param herdr 머신의 패인. 앱이 머신 붙기를 준비해 준 우분투가 아니면 null 이고, 그때는 그런 말이 도구의 설명에도 없다 */
    public static void add(Commands cs, Targets targets, Port herdr) {
        Command list = Command.of("alerts_list", Texts.get(R.string.alerts_list_title)).desc(desc(R.string.alerts_list_targets_desc, R.string.alerts_list_desc, herdr)).readOnly();
        if (herdr != null) list.optStr("machine", Texts.get(R.string.alerts_arg_machine_optional));
        cs.add(list.body(call -> {
            if (herdr == null) return Reply.ok(targets(targets));
            if (call.has("machine")) {
                String m = machine(herdr, call, "");
                return Reply.ok(m + "\n" + list(herdr.read(m)));
            }
            return Reply.ok(machines(herdr) + "\n" + targets(targets));
        }));
        cs.add(edit("alerts_mute", R.string.alerts_mute_title, desc(R.string.alerts_mute_targets_desc, R.string.alerts_mute_desc, herdr), R.string.alerts_mute_arg_pane, herdr)
                .body(call -> herdr != null && call.has("machine") ? mute(herdr, call) : set(targets, call, true)));
        cs.add(edit("alerts_unmute", R.string.alerts_unmute_title, desc(R.string.alerts_unmute_targets_desc, R.string.alerts_unmute_desc, herdr), R.string.alerts_unmute_arg_pane, herdr)
                .body(call -> herdr != null && call.has("machine") ? unmute(herdr, call) : set(targets, call, false)));
    }

    private static String desc(int targets, int panes, Port herdr) { return Texts.get(targets) + (herdr == null ? "" : " " + Texts.get(panes)); }

    private static Command edit(String name, int title, String desc, int pane, Port herdr) {
        Command c = Command.of(name, Texts.get(title)).desc(desc);
        String extension = Texts.get(R.string.alerts_arg_extension), target = Texts.get(R.string.alerts_arg_target);
        if (herdr == null) return c.str("extension", extension).str("target", target);
        return c.optStr("machine", Texts.get(R.string.alerts_arg_machine)).optStr("pane", Texts.get(pane)).optStr("extension", extension).optStr("target", target);
    }

    // ================= 확장의 대상 =================
    private static String targets(Targets targets) {
        List<Targets.Ext> all = targets.list();
        if (all.isEmpty()) return Texts.get(R.string.alerts_no_targets);
        StringBuilder sb = new StringBuilder();
        for (Targets.Ext e : all) {
            sb.append(e.id()).append(" (").append(e.name()).append(")\n");
            if (e.off()) sb.append("  ").append(Texts.get(R.string.alerts_extension_off)).append('\n');
            for (Targets.Item t : e.targets()) sb.append("  ").append(t.target()).append(": ").append(Texts.get(t.off() ? R.string.alerts_target_off : R.string.alerts_on)).append('\n');
        }
        return sb.append(Texts.get(R.string.alerts_own_filter)).toString();
    }

    private static Reply set(Targets targets, Call call, boolean off) throws ShownFailure {
        String ext = call.str("extension"), target = call.str("target");
        if (ext.isEmpty() || target.isEmpty()) return Reply.fail(Texts.get(R.string.alerts_need_target));
        Targets.Change c = targets.set(ext, target, off);
        String did = Texts.get(off ? c.changed() ? R.string.alerts_turned_off : R.string.alerts_already_off : c.changed() ? R.string.alerts_turned_on : R.string.alerts_already_on, ext, target);
        // 잘못 친 이름을 알아채게
        if (!c.heard()) did += Texts.get(R.string.alerts_not_heard);
        if (off) return Reply.ok(did);
        if (c.extensionOff()) return Reply.fail(did + ". " + Texts.get(R.string.alerts_extension_off));
        return Reply.ok(did + ". " + Texts.get(R.string.alerts_own_filter));
    }

    // ================= 머신의 패인 =================
    private static String machines(Port port) {
        List<String> all = port.machines();
        if (all.isEmpty()) return Texts.get(R.string.alerts_no_machine);
        // 닿지 않는 머신 하나가 나머지를 기다리게 하지 않는다
        return all.parallelStream().map(m -> {
            try { return m + "\n" + list(port.read(m)); }
            catch (IOException e) { return m + "\n  " + FailureText.of(Commands.TAG, Texts.get(R.string.alerts_unread), e); }
        }).collect(Collectors.joining("\n"));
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
