package io.github.gjaku1031.pocketop.command;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.gui.GpuDriver;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.vm.VmPort;

import java.util.List;

/** 가상 머신의 명령 {@code pocketop vm …}. 켜고 끄기를 화면 없이 확인하는 길이라 일꾼과 개발자가 쓴다 */
public final class VmCommands {
    private static final int LOG_LINES = 100;
    private static final String[] SWAP_USES = {"auto", "on", "off"};
    private static final String[] GPU_DRIVERS = {"system", "radv"};

    private static volatile VmPort port;
    private static volatile GpuDriver gpu;

    private VmCommands() { }

    /**
     * 가상 머신을 꽂는다. 앱의 모든 프로세스에서 불려도 되고, 꽂는 것만으로는 아무것도 켜지 않는다.
     *
     * @param p      이 폰의 것
     * @param driver 렌더러의 GPU 드라이버를 고르는 것
     */
    public static void use(VmPort p, GpuDriver driver) {
        gpu = driver;
        port = p;
    }

    /** @return 꽂힌 것이 없으면 그 까닭 (문서를 만들 때와 단위 시험) */
    private static String missing(Call call) { return port == null ? Texts.get(R.string.cmd_vm_none) : null; }

    /**
     * 가상 머신의 명령을 넣는다.
     *
     * @param cs 넣을 명령 코어
     */
    static void add(Commands cs) {
        cs.add(Command.of("vm_status", Texts.get(R.string.cmd_vm_status_title)).grade(Grade.ALWAYS)
                .desc(Texts.get(R.string.cmd_vm_status_desc))
                .check(VmCommands::missing)
                .body(call -> Reply.ok(port.status())));
        cs.add(Command.of("vm_start", Texts.get(R.string.cmd_vm_start_title)).grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.cmd_vm_start_desc))
                .optInt("memory", Texts.get(R.string.cmd_vm_start_memory_arg))
                .task()
                .check(VmCommands::missing)
                .body(call -> Reply.ok(port.start(call.has("memory") ? call.integer("memory", 0) : 0, call::progress))));
        cs.add(Command.of("vm_stop", Texts.get(R.string.cmd_vm_stop_title)).grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.cmd_vm_stop_desc))
                .optFlag("force", Texts.get(R.string.cmd_vm_stop_force_arg))
                .task()
                .check(VmCommands::missing)
                .body(call -> Reply.ok(port.stop(call.bool("force", false), call::progress))));
        cs.add(Command.of("vm_swap", Texts.get(R.string.cmd_vm_swap_title)).grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.cmd_vm_swap_desc))
                .choice("use", Texts.get(R.string.cmd_vm_swap_use_arg), false, SWAP_USES)
                .check(call -> {
                    String no = missing(call), use = call.str("use");
                    return no != null || use.isEmpty() || List.of(SWAP_USES).contains(use) ? no : Texts.get(R.string.cmd_vm_swap_bad, use);
                })
                .body(call -> Reply.ok(port.swap(call.str("use").isEmpty() ? null : call.str("use")))));
        cs.add(Command.of("vm_gpu", Texts.get(R.string.cmd_vm_gpu_title)).grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.cmd_vm_gpu_desc))
                .choice("driver", Texts.get(R.string.cmd_vm_gpu_driver_arg), false, GPU_DRIVERS)
                .check(call -> {
                    String no = missing(call), driver = call.str("driver");
                    return no != null || driver.isEmpty() || List.of(GPU_DRIVERS).contains(driver) ? no : Texts.get(R.string.cmd_vm_gpu_bad, driver);
                })
                .body(call -> Reply.ok(gpu.choose(call.str("driver").isEmpty() ? null : call.str("driver")))));
        cs.add(Command.of("vm_log", Texts.get(R.string.cmd_vm_log_title)).grade(Grade.DEVELOPER)
                .desc(Texts.get(R.string.cmd_vm_log_desc))
                .optInt("lines", Texts.get(R.string.cmd_vm_log_lines_arg))
                .optFlag("previous", Texts.get(R.string.cmd_vm_log_previous_arg))
                .check(VmCommands::missing)
                .body(call -> {
                    List<String> l = port.log(call.bool("previous", false), Math.max(1, call.integer("lines", LOG_LINES)));
                    return Reply.ok(l.isEmpty() ? Texts.get(R.string.cmd_vm_log_empty) : String.join("\n", l));
                }));
    }
}
