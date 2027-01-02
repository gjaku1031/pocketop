package io.github.gjaku1031.pocketop.command;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.cpulimit.CpuChoice;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.List;

/** 'CPU 성능' 의 명령 {@code pocketop cpu …}. 설정의 줄도 이것을 부른다 */
public final class CpuCommands {
    private static final String COOL = "cool";
    private static final String[] MODES = {"normal", COOL};

    private CpuCommands() { }

    private static String missing(Call call) { return CpuChoice.get() == null ? Texts.get(R.string.cmd_cpu_none) : null; }

    static void add(Commands cs) {
        cs.add(Command.of("cpu_status", Texts.get(R.string.cmd_cpu_status_title)).grade(Grade.ALWAYS)
                .desc(Texts.get(R.string.cmd_cpu_status_desc))
                .check(CpuCommands::missing)
                .body(call -> Reply.ok(CpuChoice.get().status())));
        cs.add(Command.of("cpu_set", Texts.get(R.string.cpu_title)).grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.cmd_cpu_set_desc))
                .choice("mode", Texts.get(R.string.cmd_cpu_mode_arg), true, MODES)
                .check(call -> {
                    String no = missing(call);
                    return no != null || List.of(MODES).contains(call.str("mode")) ? no : Texts.get(R.string.cmd_cpu_bad, call.str("mode"));
                })
                .body(call -> {
                    boolean cool = call.str("mode").equals(COOL);
                    CpuChoice.get().choose(cool);
                    return Reply.ok(Texts.get(cool ? R.string.cpu_set_cool : R.string.cpu_set_normal));
                }));
    }
}
