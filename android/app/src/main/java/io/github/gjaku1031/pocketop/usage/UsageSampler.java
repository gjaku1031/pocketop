package io.github.gjaku1031.pocketop.usage;

import android.content.Context;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.PowerManager;
import android.os.Process;
import android.os.SystemClock;
import android.system.Os;
import android.system.OsConstants;
import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.pacesetter.PhoneShell;
import io.github.gjaku1031.pocketop.shellworker.ShellWorker;
import io.github.gjaku1031.pocketop.shellworker.WorkerDoor;
import io.github.gjaku1031.pocketop.shellworker.WorkerRequest;
import io.github.gjaku1031.pocketop.shellworker.WorkerVerb;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/**
 * 폰 사용량 패널의 폰 쪽 수를 {@link #PERIOD_MS} 마다 모은다. 루트 없이:
 * <ul>
 * <li>앱이 바로 읽는 것: Pocketop uid 의 프로세스(/proc/&lt;pid&gt;/stat·statm — hidepid 라 제 uid 것만 보인다), /proc/meminfo,
 *   KGSL gpubusy, 삼성 AP 서미스터, PowerManager 열 상태.
 *   (데스크탑 컴포지터의 fps·끊김은 뺐다: 데스크탑이 화면이 바뀔 때만 그리는 것까지 끊김으로 세어 부정확했다)</li>
 * <li>셸 권한으로만 읽히는 것 (/proc/stat, dumpsys gpu --gpuwork, dumpsys thermalservice): 일꾼 상주가 살아 있으면 표본마다 그에게 묻고
 *   (ADR-0073), 아니면 {@link PhoneShell} 이 폰에서 셸 고리({@link ShellUsage#script})를 돌려 같은 주기로 받는다. 둘 다 없으면 그 칸은 '—'.</li>
 * </ul>
 * 모으기는 뒷 스레드("pocketop-usage", 가장 낮은 우선순위)에서 하고, 표본은 메인 스레드의 {@link Listener} 로 넘긴다:
 * 폰 화면이 모니터 박자를 다투지 않게 그리기는 표본마다 한 번뿐이다. 보이는 동안만 돈다 ({@link #start}·{@link #stop}).
 */
public final class UsageSampler {
    public static final String TAG = "PocketopUsage";
    /** 갱신 주기 (1~2초면 패널로 충분하다고 정했다) */
    public static final long PERIOD_MS = 2_000;

    /** 표본을 받는 쪽 (폰 화면 위젯 {@code widget.WidgetSources}) */
    public interface Listener {
        /**
         * 새 표본이 모였다. 메인 스레드에서 {@link #PERIOD_MS} 마다.
         *
         * @param s 이번 표본 (null 아님, 모르는 값은 NaN·-1·null)
         */
        void onUsage(UsageSnapshot s);
    }

    private static HandlerThread thread;

    /** 사용량을 모으는 뒷 스레드 */
    private static synchronized Handler background() {
        if (thread == null) {
            thread = new HandlerThread("pocketop-usage", Process.THREAD_PRIORITY_LOWEST);
            thread.start();
        }
        return new Handler(thread.getLooper());
    }

    private final Context app;
    private final Listener listener;
    private final Handler bg = background(), main = new Handler(Looper.getMainLooper());
    private final PhoneShell shell;
    private final ShellUsage shellUsage = new ShellUsage(Process.myUid());
    private final String pkg;
    private final long clkTck, pageKb;
    private final int cpus;
    private final Runnable tick = this::sample;
    /** 메인이 바꾸고 뒷 스레드가 읽는다 */
    private volatile boolean running;

    // 뒷 스레드만
    private final Map<Integer, Long> procTicks = new HashMap<>();
    private final Map<Integer, Boolean> guestPid = new HashMap<>();
    private long lastSampleNs;
    /** 이번에 보이는 동안 셸 고리로 간다 (일꾼 상주에 닿지 못했다) */
    private boolean shellStarted;

    // 셸 스레드가 쓰고 뒷 스레드가 읽는다
    private float shCpu = Float.NaN, shGpu = Float.NaN, shAp = Float.NaN, shSkin = Float.NaN;
    private long shAtMs;
    private String shNote = Texts.get(R.string.shell_connecting);

    /**
     * 모을 준비만 한다. 돌리기는 {@link #start} 부터.
     *
     * @param c        아무 Context. 그 앱 Context 만 쥔다
     * @param listener 표본을 받을 곳 (메인 스레드)
     */
    public UsageSampler(Context c, Listener listener) {
        app = c.getApplicationContext();
        this.listener = listener;
        shell = PhoneShell.of(app);
        pkg = app.getPackageName();
        clkTck = Math.max(1, Os.sysconf(OsConstants._SC_CLK_TCK));
        pageKb = Math.max(1, Os.sysconf(OsConstants._SC_PAGESIZE) / 1024);
        cpus = Math.max(1, Runtime.getRuntime().availableProcessors());
    }

    /** 폰 화면이 보이기 시작할 때 (메인 스레드) */
    public void start() {
        if (running) return;
        running = true;
        // 셸 고리는 일꾼 상주에 닿지 못할 때만 띄운다 (sample 이 정한다)
        // 멈춘 동안의 평균이 아니라 지금부터 센다
        bg.post(() -> { procTicks.clear(); lastSampleNs = 0; });
        bg.post(tick);
    }

    /** 폰 화면이 안 보일 때 (메인 스레드): 모으기와 셸을 멈춘다 */
    public void stop() {
        if (!running) return;
        running = false;
        bg.removeCallbacks(tick);
        shell.stop();
        // 다음에 보일 때 일꾼 상주부터 다시 본다
        bg.post(() -> { if (!running) shellStarted = false; });
    }

    private final PhoneShell.Output shellOut = new PhoneShell.Output() {
        @Override public void line(String line) {
            if (!shellUsage.line(line)) return;
            synchronized (UsageSampler.this) {
                shCpu = shellUsage.phoneCpu;
                shGpu = shellUsage.pocketopGpu;
                shAp = shellUsage.apC;
                shSkin = shellUsage.skinC;
                shAtMs = SystemClock.elapsedRealtime();
                shNote = null;   // 묶음이 오면 붙어 있다 (도는 셸에 다시 붙은 새 Activity 는 '붙음' 소식을 못 받았다)
            }
        }

        @Override public void state(String why) {
            String before;
            synchronized (UsageSampler.this) { before = shNote; }
            // 못 붙은 까닭은 바뀔 때만: 폰 셸은 30초마다 다시 붙어 보아 같은 줄이 하루 500줄 넘게 쌓였다
            if (why == null) Log.i(TAG, "셸 붙음");
            else if (!why.equals(before)) Log.i(TAG, "셸: " + why);
            shellUsage.reset();
            synchronized (UsageSampler.this) {
                shNote = why;
                shCpu = shGpu = shAp = shSkin = Float.NaN;
            }
        }
    };

    // ================= 일꾼 상주 (뒷 스레드) =================
    /**
     * 셸 권한으로만 읽히는 묶음을 일꾼 상주에게 한 번 묻는다 (ADR-0073): 패널이 보이는 동안 표본마다 한 번. 상주는 스스로 재지 않는다.
     * 닿지 않으면 예전처럼 폰에서 셸 고리를 띄우고, 패널이 다시 보일 때까지 그 길로 간다
     */
    private void askWorker() {
        WorkerDoor.Reply r = ShellWorker.of(app).call(WorkerRequest.of(WorkerVerb.USAGE));
        if (!r.reached()) {
            shellStarted = true;
            shellUsage.reset();
            shell.start(ShellUsage.script(Process.myUid(), (int) (PERIOD_MS / 1000)), shellOut);
            return;
        }
        if (r.limited() || r.busy()) return;   // 횟수를 넘었거나 상주가 앞 일(메모리 정리)을 하는 중: 다음 표본에 다시
        if (!r.ok()) {
            // 까닭은 로그로만 (화면에는 셸이 끝났을 때와 같은 글)
            Log.i(TAG, "일꾼 상주가 사용량을 못 읽음: " + r.why());
            shellOut.state(Texts.get(R.string.shell_ended));
            return;
        }
        for (String line : r.out().split("\n")) shellOut.line(line);
    }

    // ================= 모으기 (뒷 스레드) =================
    private void sample() {
        if (!running) return;
        long t0 = SystemClock.elapsedRealtimeNanos();
        if (!shellStarted) askWorker();
        UsageSnapshot s = new UsageSnapshot();
        try {
            readProcesses(s, t0);
            long[] mem = UsageMath.memInfo(read("/proc/meminfo"));
            if (mem != null) { s.memTotalKb = mem[0]; s.memUsedKb = mem[0] - mem[1]; }
            s.phoneGpu = UsageMath.gpuBusyPct(read("/sys/class/kgsl/kgsl-3d0/gpubusy"));
            PowerManager pm = app.getSystemService(PowerManager.class);
            if (pm != null) s.thermalStatus = pm.getCurrentThermalStatus();
            synchronized (this) {
                // 셸 표본이 두 주기 넘게 끊겼으면 옛 값을 보이지 않는다
                boolean fresh = SystemClock.elapsedRealtime() - shAtMs < 3 * PERIOD_MS;
                s.phoneCpu = fresh ? shCpu : Float.NaN;
                s.pocketopGpu = fresh ? shGpu : Float.NaN;
                s.apC = fresh ? shAp : Float.NaN;
                s.skinC = fresh ? shSkin : Float.NaN;
                s.shellNote = shNote;
            }
            // 셸이 없으면 AP 는 삼성 AP 서미스터 (HAL 의 AP 와 0.5°C 안에서 같다, 12-01 실측)
            if (Float.isNaN(s.apC)) s.apC = UsageMath.tenthsC(read("/sys/class/sec/sec-ap-thermistor/temperature"));
        } catch (RuntimeException e) {
            Log.w(TAG, "사용량 모으기 실패", e);
        }
        main.post(() -> { if (running) listener.onUsage(s); });
        long spent = (SystemClock.elapsedRealtimeNanos() - t0) / 1_000_000;
        bg.postDelayed(tick, Math.max(PERIOD_MS / 2, PERIOD_MS - spent));
    }

    /**
     * Pocketop uid 의 프로세스 모두: CPU 는 직전 표본 뒤로 쓴 틱의 합을 폰 전체 용량(코어 수 × 지난 시간)으로 나눈 것,
     * 우분투 메모리는 앱 프로세스(이름이 패키지 이름으로 시작)가 아닌 것의 상주 합. 그 사이에 생긴 프로세스는 처음부터의 틱을 다 친다
     */
    private void readProcesses(UsageSnapshot s, long nowNs) {
        String[] names = new File("/proc").list();
        if (names == null) return;
        long ticks = 0, rssPages = 0;
        Map<Integer, Long> seen = new HashMap<>();
        for (String n : names) {
            if (n.isEmpty() || !Character.isDigit(n.charAt(0))) continue;
            int pid;
            try { pid = Integer.parseInt(n); } catch (NumberFormatException e) { continue; }
            long t = UsageMath.procTicks(read("/proc/" + pid + "/stat"));
            if (t < 0) continue;   // 그새 끝났거나 남의 것
            Long before = procTicks.get(pid);
            ticks += before == null ? t : Math.max(0, t - before);
            seen.put(pid, t);
            Boolean guest = guestPid.get(pid);
            if (guest == null) {
                String cmd = read("/proc/" + pid + "/cmdline");
                guest = cmd == null || !cmd.startsWith(pkg);
                guestPid.put(pid, guest);
            }
            if (guest) {
                long rss = UsageMath.statmRssPages(read("/proc/" + pid + "/statm"));
                if (rss > 0) rssPages += rss;
            }
        }
        boolean first = lastSampleNs == 0 || procTicks.isEmpty();
        long dtNs = nowNs - lastSampleNs;
        procTicks.clear();
        procTicks.putAll(seen);
        guestPid.keySet().retainAll(seen.keySet());
        lastSampleNs = nowNs;
        if (!first && dtNs > 0) s.pocketopCpu = UsageMath.clampPct(ticks * 1e9f / clkTck / dtNs / cpus * 100);
        s.ubuntuKb = rssPages * pageKb;
    }

    // ================= 파일 =================
    /** 작은 파일 하나 (proc·sysfs). 못 읽으면 null */
    static String read(String path) {
        try (FileInputStream in = new FileInputStream(path)) {
            byte[] buf = new byte[8192];
            int n, off = 0;
            while (off < buf.length && (n = in.read(buf, off, buf.length - off)) > 0) off += n;
            return new String(buf, 0, off, StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }
}
