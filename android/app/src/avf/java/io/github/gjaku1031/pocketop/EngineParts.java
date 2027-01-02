package io.github.gjaku1031.pocketop;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import io.github.gjaku1031.pocketop.appstop.DesktopOnly;
import io.github.gjaku1031.pocketop.backup.GuestBackup;
import io.github.gjaku1031.pocketop.backup.AvfGuestBackup;
import io.github.gjaku1031.pocketop.backup.ImportResults;
import io.github.gjaku1031.pocketop.capability.Capabilities;
import io.github.gjaku1031.pocketop.cpulimit.CpuChoice;
import io.github.gjaku1031.pocketop.cpumode.AndroidCpu;
import io.github.gjaku1031.pocketop.command.PortCommands;
import io.github.gjaku1031.pocketop.command.OnlyCommands;
import io.github.gjaku1031.pocketop.command.ImportCommands;
import io.github.gjaku1031.pocketop.command.VmCommands;
import io.github.gjaku1031.pocketop.guest.AvfGuest;
import io.github.gjaku1031.pocketop.guest.AvfSetup;
import io.github.gjaku1031.pocketop.guest.Guest;
import io.github.gjaku1031.pocketop.guest.UbuntuSetup;
import io.github.gjaku1031.pocketop.gui.VideoNow;
import io.github.gjaku1031.pocketop.memory.MemoryHost;
import io.github.gjaku1031.pocketop.memory.MemoryKeeper;
import io.github.gjaku1031.pocketop.net.AndroidPorts;
import io.github.gjaku1031.pocketop.only.OnlyPort;
import io.github.gjaku1031.pocketop.pacesetter.AppAdb;
import io.github.gjaku1031.pocketop.pacesetter.PhoneCommand;
import io.github.gjaku1031.pocketop.screen.monitor.PhoneSide;
import io.github.gjaku1031.pocketop.session.Session;
import io.github.gjaku1031.pocketop.shellworker.ShellWorker;
import io.github.gjaku1031.pocketop.shellworker.WorkerOutputs;
import io.github.gjaku1031.pocketop.shellworker.WorkerVerb;
import io.github.gjaku1031.pocketop.update.Channel;
import io.github.gjaku1031.pocketop.update.Updater;
import io.github.gjaku1031.pocketop.vm.PhoneSpare;
import io.github.gjaku1031.pocketop.vm.VmDisks;
import io.github.gjaku1031.pocketop.vm.VmFacts;
import io.github.gjaku1031.pocketop.vm.VmHints;
import io.github.gjaku1031.pocketop.vm.VmPort;
import io.github.gjaku1031.pocketop.vm.VmService;

/** avf 판의 부품을 꽂는다: 우분투가 가상 머신에서 돈다. 지금 판의 짝은 {@code src/hook} 에 있다 */
final class EngineParts {
    @android.annotation.SuppressLint("StaticFieldLeak")   // 쥐고 있는 것은 앱 Context 다
    private static VmHints hints;
    /** 앱의 메모리 한도를 셸에 묻는 한도 (ms) */
    private static final long LIMITER_MS = 20_000;
    /** 데스크탑 전용 모드 */
    private static OnlyPort only;
    /** CPU 성능. 삼성 폰이 아니면 null */
    @android.annotation.SuppressLint("StaticFieldLeak")   // 쥐고 있는 것은 앱 Context 다
    private static AndroidCpu cpu;
    /** 가상 머신이 도는 동안 폰에 남아 있어야 하는 메모리 */
    @android.annotation.SuppressLint("StaticFieldLeak")   // 쥐고 있는 것은 앱 Context 다
    private static PhoneSpare spare;

    private EngineParts() { }

    /**
     * 우분투를 돌리는 것, 까는 것, 백업하는 것과 무선 디버깅에 붙는 adb 를 꽂는다. 앱의 모든 프로세스에서, 우분투를 쓰는 다른 것보다 먼저.
     *
     * @param app 앱
     */
    static void plug(Context app) {
        Guest.use(new AvfGuest(app));
        VmPort vm = VmPort.of(app);   // 꽂기만 한다. 켜는 것은 부를 때다
        UbuntuSetup setup = new AvfSetup(app, vm, new VmGrants(app), () -> VideoNow.shown(app));
        UbuntuSetup.use(c -> setup);
        GuestBackup.use(AvfGuestBackup::new);
        ImportCommands.use(() -> new ImportResults(app));
        AppAdb.plugIn();
        Capabilities.use(VmFacts.ability(app));
        PhoneSide.lead();
        VmCommands.use(vm);
        only = OnlyPort.of(app);
        OnlyCommands.use(only);
        DesktopOnly.use(only);
        cpu = AndroidCpu.supported() ? new AndroidCpu(app) : null;
        CpuChoice.use(cpu);
        VmDisks disks = VmService.disks(app);
        Updater.only(Channel.AVF, disks::olderThan);
        Updater.hold(new UpdateHold(vm, () -> {
            Session s = Session.ifMade();
            return s == null ? null : s.apps();
        }, new Handler(Looper.getMainLooper())::post));
    }

    /**
     * 우분투의 일이 데스크탑을 붙잡는 길을 단다. 메인 프로세스에서 한 번.
     *
     * @param gate 데스크탑의 문
     */
    static void desktopGate(UbuntuSetup.DesktopGate gate) { }

    /**
     * 앱의 서비스가 떴다. 메인 스레드.
     *
     * @param app 앱
     */
    static void serviceStarted(Context app) {
        PortCommands.use(AndroidPorts.start(app));
        only.start();
        if (cpu != null) cpu.start();
        if (spare != null) return;   // 서비스만 다시 떴다
        spare = new PhoneSpare(app);
        MemoryKeeper.use(new MemoryHost() {
            @Override public long spareMb() { return spare.mb(); }
            @Override public boolean clearing() { return only.clearing(); }
        });
    }

    /**
     * 설정 '화면 꺼져도 세션 유지' 를 지킬 쪽에 전한다. 메인 스레드.
     *
     * @param app     앱
     * @param setting 설정이 켜져 있는지
     * @return 앱의 서비스가 깨워 둘지. 이 판에서는 우분투가 도는 동안 가상 머신을 쥔 프로세스가 깨워 두므로 늘 false
     */
    static boolean keepAwake(Context app, boolean setting) {
        if (hints == null) hints = new VmHints(app, () -> {
            PhoneCommand.Result r = ShellWorker.of(app).orShell(WorkerVerb.MEMORY_LIMITER, String.join(" ", WorkerOutputs.memoryLimiter()), LIMITER_MS);
            return r.ran() ? r.out() : null;
        });
        hints.keepAwake(setting);
        return false;
    }

    /**
     * 앞 프로세스가 하다 죽은 일을 다 이은 뒤. 뒷 스레드.
     *
     * @param app 앱
     */
    static void resumed(Context app) { ImportResultActivity.showUnseen(app); }
}
