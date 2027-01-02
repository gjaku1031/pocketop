package io.github.gjaku1031.pocketop.cpumode;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.cpulimit.CpuChoice;
import io.github.gjaku1031.pocketop.pacesetter.Monitor;
import io.github.gjaku1031.pocketop.pacesetter.MonitorFeed;
import io.github.gjaku1031.pocketop.session.Session;
import io.github.gjaku1031.pocketop.shellworker.ShellWorker;
import io.github.gjaku1031.pocketop.shellworker.WorkerDoor;
import io.github.gjaku1031.pocketop.shellworker.WorkerRequest;
import io.github.gjaku1031.pocketop.shellworker.WorkerVerb;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.vm.VmClient;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** {@link CpuMode} 를 이 폰의 모니터, 가상 머신, 일꾼 상주에 잇는다 */
public final class AndroidCpu implements CpuChoice, CpuMode.Port, CpuMode.Store {
    private static final String TAG = "PocketopCpu", PREFS = "pocketop-cpu", COOL = "cool", OWED = "owed", CHANNEL = "cpu-limit";
    /** 고르지 않았을 때. 온도를 잰 뒤 바꿀 수 있어 여기 한 곳에만 둔다 */
    private static final boolean COOL_FIRST = false;
    private static final int NOTICE = 0x0A12;
    /** 상주를 내리기 전에 되돌리기를 기다리는 한도. 상주가 스스로도 되돌린다 */
    private static final long LAST_MS = 12_000;

    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final CpuMode mode = new CpuMode(this, this);
    private final List<Runnable> observers = new CopyOnWriteArrayList<>();
    private Handler worker;
    /** 아래는 메인 스레드에서만. 가상 머신은 '발열 줄이기' 를 고른 뒤에만 묶는다: 묶으면 {@code :vm} 프로세스가 뜬다 */
    private boolean started, up, shown;
    private VmClient vm;
    private Monitor monitor;

    /**
     * 만들기만 하고, {@link #start} 전에는 아무 일도 하지 않는다.
     *
     * @param c 아무 Context
     */
    public AndroidCpu(Context c) { app = c.getApplicationContext(); }

    /** @return 이 폰에 이 길이 있다. 절전 모드로 CPU 를 얼마나 낮출지 고르는 설정은 삼성의 것이다 */
    public static boolean supported() { return "samsung".equalsIgnoreCase(Build.MANUFACTURER); }

    private SharedPreferences prefs() { return app.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }

    /** 판단과 상주에 묻기는 모두 여기서 */
    private synchronized Handler worker() {
        if (worker == null) {
            HandlerThread t = new HandlerThread("pocketop-cpu");
            t.start();
            worker = new Handler(t.getLooper());
        }
        return worker;
    }

    /** 듣기 시작한다. 메인 프로세스의 메인 스레드에서 한 번. 앞에서 되돌리지 못한 것이 있으면 이어서 한다 */
    public void start() {
        if (started) return;   // 서비스만 다시 떴다
        started = true;
        monitor = MonitorFeed.of(app).monitor();
        monitor.listen(this::seen);
        Session.whenMade(made -> {
            made.apps().addObserver(this::seen);
            seen();
        });
        PowerManager power = app.getSystemService(PowerManager.class);
        Runnable saver = () -> mode.saver(power.isPowerSaveMode());
        app.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) { worker().post(saver); }
        }, new IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED));
        ShellWorker s = ShellWorker.of(app);
        s.addObserver(() -> { if (s.alive()) worker().post(mode::shell); });
        s.beforeQuit(this::shellEnds);
        if (cool()) watchVm();
        worker().post(saver);
        worker().post(mode::settings);
    }

    private void watchVm() {
        if (vm != null) return;
        vm = new VmClient(app);
        vm.listen((now, why) -> main.post(() -> {
            up = now == VmClient.State.UP;
            seen();
        }));
    }

    /** 모니터에 우분투 데스크탑이 보이는지 다시 본다 */
    private void seen() {
        Session s = Session.ifMade();
        boolean now = up && monitor.connected() && s != null && s.apps().guiSurface();
        if (now == shown) return;
        shown = now;
        worker().post(() -> mode.desktop(now));
    }

    private void shellEnds() {
        CountDownLatch done = new CountDownLatch(1);
        worker().post(() -> {
            mode.shellEnds();
            done.countDown();
        });
        try {
            if (!done.await(LAST_MS, TimeUnit.MILLISECONDS)) Log.w(TAG, "상주를 내리기 전에 다 되돌리지 못함: 상주가 끝나며 되돌린다");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // ================= CpuMode.Store =================
    @Override public boolean cool() { return prefs().getBoolean(COOL, COOL_FIRST); }
    @Override public boolean owed() { return prefs().getBoolean(OWED, false); }
    @android.annotation.SuppressLint("ApplySharedPref")   // 앱이 죽어도 되돌릴 것이 남아야 한다
    @Override public void owed(boolean owed) { if (owed != owed()) prefs().edit().putBoolean(OWED, owed).commit(); }

    // ================= CpuMode.Port =================
    @Override public long now() { return SystemClock.elapsedRealtime(); }
    @Override public void later(long ms, Runnable r) { worker().postDelayed(r, ms); }

    @Override public CpuMode.Said ask(WorkerVerb verb) {
        ShellWorker s = ShellWorker.of(app);
        WorkerRequest r = WorkerRequest.of(verb);
        // 되돌리기는 무선 디버깅을 쓰지 않기로 한 뒤에도 한다
        WorkerDoor.Reply a = verb == WorkerVerb.CPU_RELEASE ? s.callToRelease(r) : s.call(r);
        return new CpuMode.Said(a.reached(), a.ok(), a.out());
    }

    @Override public void warn(boolean stuck) {
        NotificationManager nm = app.getSystemService(NotificationManager.class);
        if (!stuck) {
            nm.cancel(NOTICE);
            return;
        }
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, Texts.get(R.string.cpu_title), NotificationManager.IMPORTANCE_DEFAULT));
        String text = Texts.get(R.string.cpu_stuck_notice);
        // Pocketop 이 뜨면 셸에 붙는 대로 이어서 되돌린다
        PendingIntent open = PendingIntent.getActivity(app, NOTICE, app.getPackageManager().getLaunchIntentForPackage(app.getPackageName()), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        nm.notify(NOTICE, new Notification.Builder(app, CHANNEL).setContentIntent(open).setSmallIcon(android.R.drawable.stat_notify_error).setContentTitle(Texts.get(R.string.cpu_stuck))
                .setContentText(text).setStyle(new Notification.BigTextStyle().bigText(text)).setOnlyAlertOnce(true).build());
    }

    @Override public void changed() { main.post(() -> { for (Runnable r : observers) r.run(); }); }

    @Override public void log(String line) { Log.i(TAG, line); }

    // ================= 화면과 명령 =================
    @Override public void addObserver(Runnable r) { observers.add(r); }
    @Override public void removeObserver(Runnable r) { observers.remove(r); }

    @Override public Look look() {
        boolean cool = cool();
        Integer sub = switch (mode.now()) {
            case STUCK -> R.string.cpu_stuck;
            case LIMITED -> R.string.cpu_limited;
            case YOURS -> R.string.cpu_yours;
            case LET_GO -> R.string.cpu_let_go;
            case NO_SHELL -> R.string.cpu_no_shell;
            case REFUSED -> R.string.cpu_refused;
            case OFF -> cool ? R.string.cpu_waiting : null;
        };
        return new Look(cool, sub == null ? null : Texts.get(sub));
    }

    @Override public void choose(boolean cool) {
        prefs().edit().putBoolean(COOL, cool).apply();
        if (cool) main.post(this::watchVm);
        worker().post(mode::settings);
        changed();
    }

    @Override public String status() { return CpuStatus.text(look(), ask(WorkerVerb.CPU_STATE).out()); }

    @Override public void remind() { if (owed()) warn(true); }

    @Override public boolean giveBack(Runnable done) {
        if (!owed()) return false;
        worker().post(() -> {
            mode.shellEnds();
            done.run();
        });
        return true;
    }
}
