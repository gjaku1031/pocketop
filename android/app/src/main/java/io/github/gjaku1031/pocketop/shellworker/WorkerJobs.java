package io.github.gjaku1031.pocketop.shellworker;

import io.github.gjaku1031.pocketop.appstop.StopDesk;
import io.github.gjaku1031.pocketop.panel.PanelDesk;
import io.github.gjaku1031.pocketop.text.NotShown;

import java.util.List;

/**
 * 일꾼 상주가 부탁마다 하는 일 (ADR-0073). 프로그램은 절대 경로와 정해 둔 인자 배열로만 띄운다: 셸을 거치지 않고, 앱이 준 글을 인자로 넘기지 않는다
 * (넘기는 것은 {@link WorkerVerb#FORCE} 의 화면 id 를 수로 다시 적은 것뿐). 출력의 꼴은 앱의 셸 길이 받던 것과 같다: 앱은 같은 코드로 읽는다
 * ({@code memory.MemoryTrim.parse}, {@code pacesetter.SfDump}, {@code usage.ShellUsage}).
 * 폰에 닿는 일은 {@link Phone} 뒤에 있다 (상주는 {@code ShellWorkerMain}, 시험은 가짜). 안드로이드 클래스를 쓰지 않는다.
 */
@NotShown("상주가 앱에 넘기는 출력과 로그")
final class WorkerJobs implements WorkerDoor.Jobs {
    static final String DUMPSYS = "/system/bin/dumpsys", SFDO = "/system/bin/sfdo", AM = "/system/bin/am";
    /** dumpsys 가 스스로 끊는 시한 (초): SF 가 막혀도 문이 서지 않게 */
    static final String DUMP_TIMEOUT_S = "5";
    /** 정리한 뒤 MemAvailable 을 다시 읽기까지 ({@code memory.MemoryTrim} 의 셸 길과 같다) */
    static final long SETTLE_MS = 3_000;
    /** HAL 온도 머리 줄 뒤로 읽는 줄 수 (셸 길의 {@code grep -A8} 과 같다) */
    static final int HAL_LINES = 8;

    /** 상주가 폰에 닿는 길 */
    interface Phone {
        /**
         * 프로그램 하나를 끝까지 돌린다 (시한이 있다).
         *
         * @param argv 절대 경로와 인자
         * @return 종료 값과 합친 출력. 돌리지 못했으면 종료 127 과 "not found" 가 든 글
         */
        WorkerDoor.Done exec(List<String> argv);

        /**
         * 프로그램 하나를 돌려 고른 줄의 끝쪽만 받는다 (로그처럼 긴 출력).
         *
         * @param argv 절대 경로와 인자
         * @param ms   시한
         * @param line 줄을 고쳐 준다. null 이면 버린다
         * @param max  담는 줄의 상한 (끝에서부터)
         * @return 종료 값과 고른 줄들 (시한을 넘겼으면 124 와 그때까지의 줄, 돌리지 못했으면 127 과 빈 글)
         */
        WorkerDoor.Done lines(List<String> argv, long ms, java.util.function.UnaryOperator<String> line, int max);

        /**
         * 작은 파일 하나 (proc, 상주의 기록).
         *
         * @param path 경로
         * @return 내용, 못 읽으면 null
         */
        String read(String path);

        /**
         * @param path 경로
         * @return 그 파일이 있다
         */
        boolean exists(String path);

        /**
         * 쉰다.
         *
         * @param ms 쉴 시간
         */
        void sleep(long ms);
    }

    private final Phone phone;
    private final String apk, pkg;
    private final int appUid, sdk;
    private final Runnable quit;
    private final PanelDesk panel;
    private final StopDesk apps;
    /** 사용량의 {@code dumpsys} 를 마지막으로 돌린 때 (폰이 켜진 뒤의 초). 아직이면 음수 */
    private double dumpedAt = -1;

    /**
     * @param apk    상주가 띄워진 APK 경로 ({@link WorkerVerb#WHO} 의 답)
     * @param pkg    앱의 패키지 이름 ({@link WorkerVerb#GRANT_SECURE}, 띄울 때 받아 꼴을 본 것)
     * @param appUid 앱 uid ({@link WorkerVerb#USAGE} 의 GPU 시간)
     * @param sdk    안드로이드 API 수준 ({@link WorkerVerb#CHILD_LIMIT})
     * @param quit   {@link WorkerVerb#QUIT}: 답을 보낸 뒤 끝내는 일
     * @param panel  {@link WorkerVerb#PANEL_OFF}·{@link WorkerVerb#PANEL_ON}: 폰 패널을 끄고 켜는 자리
     * @param apps   {@link WorkerVerb#APPS_STOP} 들: 다른 앱을 끄고 되돌리는 자리. 이 판에 없으면 null
     */
    WorkerJobs(Phone phone, String apk, String pkg, int appUid, int sdk, Runnable quit, PanelDesk panel, StopDesk apps) {
        this.phone = phone;
        this.apk = apk;
        this.pkg = pkg;
        this.appUid = appUid;
        this.sdk = sdk;
        this.quit = quit;
        this.panel = panel;
        this.apps = apps;
    }

    @Override public WorkerDoor.Done run(WorkerRequest r) {
        switch (r.verb()) {
            case WHO: return new WorkerDoor.Done(0, apk);
            case TRIM: return trim();
            case DISPLAYS: return phone.exec(List.of(DUMPSYS, "-t", DUMP_TIMEOUT_S, "SurfaceFlinger", "--displays"));
            case SCHEDULER: return phone.exec(List.of(DUMPSYS, "-t", DUMP_TIMEOUT_S, "SurfaceFlinger", "--scheduler"));
            case FORCE: return phone.exec(List.of(SFDO, "force-pacesetter", Long.toString(r.id())));
            case RESET: return phone.exec(List.of(SFDO, "reset-forced-pacesetter"));
            case USAGE: return usage();
            case QUIT:
                if (apps != null) apps.restore(List.of());   // 끄던 상주가 없어지면 되돌릴 쪽도 없다
                quit.run();
                return new WorkerDoor.Done(0, "");
            case GRANT_SECURE: return phone.exec(WorkerOutputs.grantSecure(pkg));
            case GRANT_VM: return inOrder(WorkerOutputs.grantVm(pkg));
            case MEMORY_LIMITER: return phone.exec(WorkerOutputs.memoryLimiter());
            case CAPABILITY:
                return new WorkerDoor.Done(0, WorkerOutputs.capabilityBlock(phone.exists(SFDO), phone.exec(WorkerOutputs.halCheck()).out()));
            case CHILD_LIMIT: return inOrder(WorkerOutputs.childLimitOff(sdk));
            case DEX: return phone.exec(WorkerOutputs.dex());
            case DEBUG_FLAGS: return debugFlags();
            case DISPLAY_LOG: return new WorkerDoor.Done(0, DisplayLog.collect(phone));
            case PANEL_OFF: return panel(panel.off());
            case PANEL_ON: return panel(panel.on());
            case APPS_LIST:
            case APPS_STOP:
            case APPS_STATE:
            case APPS_RESTORE: return apps(r);
            default: return new WorkerDoor.Done(2, "unknown");
        }
    }

    private WorkerDoor.Done debugFlags() {
        List<String> values = new java.util.ArrayList<>();
        for (String s : WorkerOutputs.DEBUG_SETTINGS) values.add(phone.exec(WorkerOutputs.debugFlag(s)).out());
        return new WorkerDoor.Done(0, WorkerOutputs.debugFlagsBlock(values));
    }
    private WorkerDoor.Done apps(WorkerRequest r) {
        if (apps == null) return new WorkerDoor.Done(2, "unknown");   // 이 판에 없는 일이다
        StopDesk.Answer a = switch (r.verb()) {
            case APPS_LIST -> apps.list(r.names());
            case APPS_STOP -> apps.start(r.names());
            case APPS_RESTORE -> apps.restore(r.names());
            default -> apps.state();
        };
        return new WorkerDoor.Done(a.ok() ? 0 : 1, a.text());
    }
    private static WorkerDoor.Done panel(PanelDesk.Answer a) { return new WorkerDoor.Done(a.ok() ? 0 : 1, a.text()); }

    /** 셸 길의 {@code a; b; c} 처럼 차례대로 돌려 출력을 잇는다. 종료 값은 마지막 것 */
    private WorkerDoor.Done inOrder(List<List<String>> commands) {
        StringBuilder b = new StringBuilder();
        int exit = 0;
        for (List<String> argv : commands) {
            WorkerDoor.Done d = phone.exec(argv);
            b.append(d.out());
            if (!d.out().isEmpty() && !d.out().endsWith("\n")) b.append('\n');
            exit = d.exit();
        }
        return new WorkerDoor.Done(exit, b.toString());
    }

    /** 셸 길의 {@code grep MemAvailable; am kill-all; sleep 3; grep MemAvailable} 과 같은 출력 */
    private WorkerDoor.Done trim() {
        StringBuilder b = new StringBuilder();
        b.append(memAvailable(phone.read("/proc/meminfo")));
        // 다른 앱 끄기가 도는 동안에는 사람이 남긴 앱을 가려야 한다: kill-all 은 쉬고 있으면 그것까지 죽인다
        WorkerDoor.Done kill = apps != null && apps.clearing() ? new WorkerDoor.Done(0, apps.trim()) : phone.exec(List.of(AM, "kill-all"));
        b.append(kill.out());
        if (!kill.out().isEmpty() && !kill.out().endsWith("\n")) b.append('\n');
        phone.sleep(SETTLE_MS);
        b.append(memAvailable(phone.read("/proc/meminfo")));
        return new WorkerDoor.Done(kill.exit(), b.toString());
    }

    /** 셸 길의 고리({@code usage.ShellUsage.script})가 한 바퀴에 내는 묶음과 같은 줄들 */
    private WorkerDoor.Done usage() {
        String up = phone.read("/proc/uptime"), stat = phone.read("/proc/stat");
        String gpu = "", thermal = "";
        double now = seconds(up);
        if (now < 0 || dumpedAt < 0 || now - dumpedAt >= WorkerVerb.DUMP_EVERY_S) {
            dumpedAt = now;
            gpu = phone.exec(List.of(DUMPSYS, "-t", DUMP_TIMEOUT_S, "gpu", "--gpuwork")).out();
            thermal = phone.exec(List.of(DUMPSYS, "-t", DUMP_TIMEOUT_S, "thermalservice")).out();
        }
        return new WorkerDoor.Done(0, usageBlock(up, stat, phone.read(WorkerVerb.GPU_BUSY), gpu, thermal, appUid));
    }

    /** {@code /proc/uptime} 의 첫 칸. 못 읽으면 -1 */
    private static double seconds(String uptime) {
        try {
            return uptime == null ? -1 : Double.parseDouble(uptime.trim().split("\\s+")[0]);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /**
     * 사용량 한 묶음의 글.
     *
     * @param uptime  {@code /proc/uptime} (null 이면 그 줄을 뺀다)
     * @param stat    {@code /proc/stat} (첫 줄만 쓴다)
     * @param busy    {@link WorkerVerb#GPU_BUSY} (null 이면 그 줄을 뺀다)
     * @param gpu     {@code dumpsys gpu --gpuwork} 출력 (앱 uid 가 든 줄만 남긴다)
     * @param thermal {@code dumpsys thermalservice} 출력 (HAL 온도 머리 줄과 그 뒤 {@value #HAL_LINES}줄)
     * @param uid     앱 uid
     * @return {@code @up …} … {@code @end} 줄들
     */
    static String usageBlock(String uptime, String stat, String busy, String gpu, String thermal, int uid) {
        StringBuilder b = new StringBuilder();
        if (uptime != null && !uptime.trim().isEmpty()) b.append("@up ").append(uptime.trim().split("\\s+")[0]).append('\n');
        if (stat != null) {
            int nl = stat.indexOf('\n');
            b.append(nl < 0 ? stat : stat.substring(0, nl)).append('\n');
        }
        if (busy != null) b.append("@gpu ").append(busy.trim()).append('\n');
        String mine = " " + uid + " ";
        for (String l : gpu.split("\n")) if (l.contains(mine)) b.append(l).append('\n');
        String[] t = thermal.split("\n");
        for (int i = 0; i < t.length; i++) {
            if (!t[i].contains("Current temperatures from HAL")) continue;
            for (int j = i; j < t.length && j <= i + HAL_LINES; j++) b.append(t[j]).append('\n');
            break;
        }
        return b.append("@end\n").toString();
    }

    /** {@code grep MemAvailable /proc/meminfo} 과 같은 줄 (없으면 빈 글) */
    static String memAvailable(String meminfo) {
        if (meminfo == null) return "";
        for (String l : meminfo.split("\n")) if (l.startsWith("MemAvailable:")) return l + "\n";
        return "";
    }
}
