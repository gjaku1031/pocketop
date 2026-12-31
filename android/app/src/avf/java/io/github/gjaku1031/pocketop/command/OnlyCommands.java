package io.github.gjaku1031.pocketop.command;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.appstop.DesktopOnly.App;
import io.github.gjaku1031.pocketop.appstop.DesktopOnly.Fate;
import io.github.gjaku1031.pocketop.appstop.DesktopOnly.Plan;
import io.github.gjaku1031.pocketop.only.OnlyPort;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.stream.Collectors;

/** 데스크탑 전용 모드의 명령 {@code pocketop only …}. 설정의 줄과 켜기 전에 보이는 창도 이것을 부른다 */
public final class OnlyCommands {
    private static volatile OnlyPort port;

    private OnlyCommands() { }

    /**
     * 모드를 꽂는다.
     *
     * @param p 이 폰의 것
     */
    public static void use(OnlyPort p) { port = p; }

    private static String missing(Call call) { return port == null ? Texts.get(R.string.cmd_only_none) : null; }

    static void add(Commands cs) {
        cs.add(Command.of("only_status", Texts.get(R.string.cmd_only_status_title)).grade(Grade.ALWAYS)
                .desc(Texts.get(R.string.cmd_only_status_desc))
                .check(OnlyCommands::missing)
                .body(call -> Reply.ok(port.status())));
        cs.add(Command.of("only_list", Texts.get(R.string.cmd_only_list_title)).grade(Grade.DEVELOPER)   // 폰에 깔린 앱의 이름을 내보낸다
                .desc(Texts.get(R.string.cmd_only_list_desc))
                .check(OnlyCommands::missing)
                .body(call -> Reply.ok(list(port.plan()))));
        cs.add(Command.of("only_on", Texts.get(R.string.only_title))
                .desc(Texts.get(R.string.cmd_only_on_desc))
                .dangerous().freeByHand()   // 화면에서는 끌 앱을 보인 창의 단추가 부른다
                .warn(call -> warning(port.plan()))
                .check(OnlyCommands::missing)
                .body(call -> {
                    port.turn(true);
                    return Reply.ok(Texts.get(R.string.only_turned_on));
                }));
        cs.add(Command.of("only_off", Texts.get(R.string.cmd_only_off_title)).grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.cmd_only_off_desc))
                .check(OnlyCommands::missing)
                .body(call -> {
                    port.turn(false);
                    return Reply.ok(Texts.get(R.string.only_turned_off));
                }));
        cs.add(Command.of("only_keep", Texts.get(R.string.cmd_only_keep_title)).grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.cmd_only_keep_desc))
                .str("app", Texts.get(R.string.cmd_only_app_arg))
                .check(OnlyCommands::missing)
                .body(call -> {
                    port.keep(call.str("app"), true);
                    return Reply.ok(Texts.get(R.string.only_now_kept, call.str("app")));
                }));
        cs.add(Command.of("only_unkeep", Texts.get(R.string.cmd_only_unkeep_title)).grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.cmd_only_unkeep_desc))
                .str("app", Texts.get(R.string.cmd_only_app_arg))
                .check(OnlyCommands::missing)
                .body(call -> {
                    port.keep(call.str("app"), false);
                    return Reply.ok(Texts.get(R.string.only_now_unkept, call.str("app")));
                }));
    }

    private static boolean stops(App a) { return a.fate() == Fate.STOP || a.fate() == Fate.BUSY; }

    private static String warning(Plan p) {
        return p.notice() + "\n\n" + Texts.get(R.string.only_stop_head, p.apps().stream().filter(OnlyCommands::stops).count()) + "\n"
                + p.apps().stream().filter(OnlyCommands::stops).map(OnlyCommands::name).collect(Collectors.joining(", "));
    }

    private static String name(App a) { return a.fate() == Fate.BUSY ? a.label() + " (" + Texts.get(R.string.only_in_use) + ")" : a.label(); }

    private static String list(Plan p) {
        StringBuilder b = new StringBuilder(p.notice()).append("\n\n").append(Texts.get(R.string.only_stop_head, p.apps().stream().filter(OnlyCommands::stops).count()));
        for (App a : p.apps()) if (stops(a)) b.append("\n  ").append(a.pkg()).append("  ").append(name(a));
        b.append("\n\n").append(Texts.get(R.string.only_keep_head, p.apps().stream().filter(a -> !stops(a)).count()));
        for (App a : p.apps()) if (!stops(a)) b.append("\n  ").append(a.pkg()).append("  ").append(a.label()).append(": ").append(a.why());
        return b.toString();
    }
}
