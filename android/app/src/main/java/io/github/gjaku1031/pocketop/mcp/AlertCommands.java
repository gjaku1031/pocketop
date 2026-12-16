package io.github.gjaku1031.pocketop.mcp;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.List;

/**
 * 알림을 보고 끄고 켜는 명령 (ADR-0063). 사람이 "그 알림 좀 꺼 줘" 라고 시키면 Claude 가 부른다. 되돌릴 수 있어 폰 허용을 받지 않는다.
 * 확장의 알림을 대상마다 끄고 켠다 ({@link Targets}). 머신과 패인으로 부르던 길은 앱의 herdr 와 함께 없어졌다 (#187).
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

    private AlertCommands() { }

    public static void add(Commands cs, Targets targets) {
        cs.add(Command.of("alerts_list", Texts.get(R.string.alerts_list_title)).desc(Texts.get(R.string.alerts_list_targets_desc)).readOnly()
                .body(call -> Reply.ok(targets(targets))));
        cs.add(edit("alerts_mute", R.string.alerts_mute_title, R.string.alerts_mute_targets_desc).body(call -> set(targets, call, true)));
        cs.add(edit("alerts_unmute", R.string.alerts_unmute_title, R.string.alerts_unmute_targets_desc).body(call -> set(targets, call, false)));
    }

    private static Command edit(String name, int title, int desc) {
        return Command.of(name, Texts.get(title)).desc(Texts.get(desc))
                .str("extension", Texts.get(R.string.alerts_arg_extension)).str("target", Texts.get(R.string.alerts_arg_target));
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
}
