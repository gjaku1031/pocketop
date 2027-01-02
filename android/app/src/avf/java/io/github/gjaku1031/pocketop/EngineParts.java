package io.github.gjaku1031.pocketop;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import io.github.gjaku1031.pocketop.appstop.DesktopOnly;
import io.github.gjaku1031.pocketop.backup.GuestBackup;
import io.github.gjaku1031.pocketop.backup.AvfGuestBackup;
import io.github.gjaku1031.pocketop.backup.ImportResults;
import io.github.gjaku1031.pocketop.capability.Capabilities;
import io.github.gjaku1031.pocketop.command.PortCommands;
import io.github.gjaku1031.pocketop.command.OnlyCommands;
import io.github.gjaku1031.pocketop.command.ImportCommands;
import io.github.gjaku1031.pocketop.command.VmCommands;
import io.github.gjaku1031.pocketop.guest.AvfGuest;
import io.github.gjaku1031.pocketop.guest.AvfSetup;
import io.github.gjaku1031.pocketop.guest.Guest;
import io.github.gjaku1031.pocketop.guest.UbuntuSetup;
import io.github.gjaku1031.pocketop.gui.GpuDriver;
import io.github.gjaku1031.pocketop.gui.VideoNow;
import io.github.gjaku1031.pocketop.memory.MemoryHost;
import io.github.gjaku1031.pocketop.memory.MemoryKeeper;
import io.github.gjaku1031.pocketop.monitorapp.MonitorApps;
import io.github.gjaku1031.pocketop.monitorapp.MonitorNotice;
import io.github.gjaku1031.pocketop.monitorapp.UbuntuBoot;
import io.github.gjaku1031.pocketop.net.AndroidPorts;
import io.github.gjaku1031.pocketop.only.OnlyPort;
import io.github.gjaku1031.pocketop.pacesetter.AppAdb;
import io.github.gjaku1031.pocketop.pacesetter.PhoneCommand;
import io.github.gjaku1031.pocketop.report.AndroidCrash;
import io.github.gjaku1031.pocketop.screen.monitor.PhoneSide;
import io.github.gjaku1031.pocketop.session.Session;
import io.github.gjaku1031.pocketop.shellworker.ShellWorker;
import io.github.gjaku1031.pocketop.shellworker.WorkerOutputs;
import io.github.gjaku1031.pocketop.shellworker.WorkerVerb;
import io.github.gjaku1031.pocketop.update.Channel;
import io.github.gjaku1031.pocketop.update.Updater;
import io.github.gjaku1031.pocketop.usage.UsageSampler;
import io.github.gjaku1031.pocketop.vm.PhoneSpare;
import io.github.gjaku1031.pocketop.vm.VmClient;
import io.github.gjaku1031.pocketop.vm.VmDisks;
import io.github.gjaku1031.pocketop.vm.VmFacts;
import io.github.gjaku1031.pocketop.vm.VmHints;
import io.github.gjaku1031.pocketop.vm.VmPort;
import io.github.gjaku1031.pocketop.vm.VmService;
import io.github.gjaku1031.pocketop.vm.VmStage;

/** avf 판의 부품을 꽂는다: 우분투가 가상 머신에서 돈다 */
final class EngineParts {
    @android.annotation.SuppressLint("StaticFieldLeak")   // 쥐고 있는 것은 앱 Context 다
    private static VmHints hints;
    /** 앱의 메모리 한도를 셸에 묻는 한도 (ms) */
    private static final long LIMITER_MS = 20_000;
    /** 데스크탑 전용 모드 */
    private static OnlyPort only;
    /** 가상 머신이 도는 동안 폰에 남아 있어야 하는 메모리 */
    @android.annotation.SuppressLint("StaticFieldLeak")   // 쥐고 있는 것은 앱 Context 다
    private static PhoneSpare spare;
    /** 아래 둘이 함께 쓰는, 가상 머신의 상태를 듣는 길 */
    @android.annotation.SuppressLint("StaticFieldLeak")   // 쥐고 있는 것은 앱 Context 다
    private static VmClient machine;
    private static volatile VmStage stage;

    private EngineParts() { }

    /**
     * 우분투를 돌리는 것, 까는 것, 백업하는 것과 무선 디버깅에 붙는 adb 를 꽂는다. 앱의 모든 프로세스에서, 우분투를 쓰는 다른 것보다 먼저.
     *
     * @param app 앱
     */
    static void plug(Context app) {
        MonitorApps.use(boot(app));
        UsageSampler.ubuntu(() -> {
            VmStage s = stage;   // 모니터 안내가 먼저 듣기 시작한다
            return s == null ? -1 : s.ubuntuKb();
        });
        VmService.onCaught(e -> AndroidCrash.caught(app, e));
        Guest.use(new AvfGuest(app));
        VmPort vm = VmPort.of(app);   // 꽂기만 한다. 켜는 것은 부를 때다
        UbuntuSetup setup = new AvfSetup(app, vm, new VmGrants(app), () -> VideoNow.shown(app));
        UbuntuSetup.use(c -> setup);
        GuestBackup.use(AvfGuestBackup::new);
        ImportCommands.use(() -> new ImportResults(app));
        AppAdb.plugIn();
        Capabilities.use(VmFacts.ability(app));
        PhoneSide.lead();
        VmCommands.use(vm, new GpuDriver(app.getFilesDir()));
        only = OnlyPort.of(app);
        OnlyCommands.use(only);
        DesktopOnly.use(only);
        VmDisks disks = VmService.disks(app);
        Updater.only(Channel.AVF, disks::olderThan);
        Updater.hold(new UpdateHold(vm, () -> {
            Session s = Session.ifMade();
            return s == null ? null : s.apps();
        }, new Handler(Looper.getMainLooper())::post));
    }

    /**
     * 앱의 서비스가 떴다. 메인 스레드.
     *
     * @param app 앱
     */
    static void serviceStarted(Context app) {
        PortCommands.use(AndroidPorts.start(app));
        only.start();
        if (spare != null) return;   // 서비스만 다시 떴다
        spare = new PhoneSpare(machine(app), MemoryKeeper.of(app)::makeRoom);
        MemoryKeeper.use(new MemoryHost() {
            @Override public boolean elsewhere() { return spare.live(); }
            @Override public boolean clearing() { return only.clearing(); }
        });
    }

    /** 메인 스레드 */
    private static VmClient machine(Context c) { return machine == null ? machine = new VmClient(c) : machine; }

    /** 메인 스레드 */
    private static VmStage stage(Context c) { return stage == null ? stage = new VmStage(machine(c)) : stage; }

    /** @return 가상 머신이 어디까지 켜졌는지를 모니터 안내에 대는 쪽. 처음 부를 때 듣기 시작한다 */
    private static UbuntuBoot boot(Context app) {
        return new UbuntuBoot() {
            @Override public void read(MonitorNotice.State st) {
                VmStage.Now now = stage(app).now(SystemClock.elapsedRealtime());
                st.step = now.step() == null ? null : switch (now.step()) {
                    case UBUNTU -> MonitorNotice.Step.UBUNTU;
                    case DISK -> MonitorNotice.Step.DISK;
                    case DESKTOP -> MonitorNotice.Step.DESKTOP;
                };
                if (now.step() != null) st.startingMs = Math.min(st.startingMs, now.stepMs());
                st.diskBroken = now.diskBroken();
                VmStage.Why why = now.why();
                st.why = why == null ? null : new MonitorNotice.Why(why.title(), why.message(), why.phone(), why.tile());
            }
            @Override public void watch(Runnable r) { stage(app).add(r); }
            @Override public void unwatch(Runnable r) { stage(app).remove(r); }
        };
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
