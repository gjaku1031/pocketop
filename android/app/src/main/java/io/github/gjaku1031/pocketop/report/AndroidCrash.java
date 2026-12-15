package io.github.gjaku1031.pocketop.report;

import android.app.ActivityManager;
import android.app.Application;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.util.Log;

import io.github.gjaku1031.pocketop.BuildConfig;
import io.github.gjaku1031.pocketop.capability.Capabilities;
import io.github.gjaku1031.pocketop.notice.AndroidNotices;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.setup.Guide;
import io.github.gjaku1031.pocketop.text.NotShown;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * 이 폰의 크래시 자동 보고 (#23, ADR-0056). 죽는 순간에는 파일만 남기고({@link #watch}), 메인 프로세스가 뜰 때와 한 시간마다
 * 남은 것을 보고로 만들어 보낸다({@link CrashSender}). 안 돼도 알리지 않는다: 로그(태그 PocketopReport)에만 적는다.
 */
public final class AndroidCrash {
    private static final long EVERY_MIN = 60;
    /** 죽기 전 이만큼의 로그에서 고른다 */
    private static final long LOG_BEFORE_MS = 30 * 60_000, LOG_AFTER_MS = 1000;
    /** 스택은 기록의 앞쪽에 있고, 뒤는 메모리와 로그다 */
    private static final int TRACE_BYTES = 8 << 20;
    /**
     * 모두 달라는 뜻의 0 을 쓰지 않는다 (#169). 앞 크래시 뒤 1분 안에 또 죽으면 안드로이드(12+)는 네이티브 크래시도 종료 까닭을 4(CRASH)로 적고,
     * 따로 있던 네이티브의 기록은 돌려줄 수가 이 수보다 적을 때만 5(CRASH_NATIVE) 한 건으로 더해 준다. 0 이면 늘 버린다
     * (NativeTombstoneManager.collectTombstones). 안드로이드가 앱마다 두는 종료 기록은 열여섯이다
     */
    private static final int ALL_EXITS = 1000;

    @android.annotation.SuppressLint("StaticFieldLeak")   // 쥐고 있는 것은 앱 Context 다
    private static AndroidCrash instance;

    /** 메인 프로세스에서만 */
    public static synchronized AndroidCrash of(Context c) {
        if (instance == null) instance = new AndroidCrash(c.getApplicationContext());
        return instance;
    }

    // ================= 죽는 순간 =================
    /** 우리 프로세스마다 맨 먼저. 안드로이드가 걸어 둔 것이 이어서 프로세스를 끝낸다 */
    public static void watch(Application app) {
        Thread.UncaughtExceptionHandler android = Thread.getDefaultUncaughtExceptionHandler();
        CrashBox box = new CrashBox(dir(app));
        String process = process(app, Application.getProcessName());
        Thread.setDefaultUncaughtExceptionHandler((thread, e) -> {
            try {
                box.keep(new Crash(Crash.Kind.JAVA, System.currentTimeMillis(), process, thread.getName(), version(), CrashText.of(e)), Process.myPid());
            } catch (Throwable failed) {
                Log.w(AndroidReport.TAG, "크래시를 적어 두지 못함", failed);   // 여기서 또 던지면 원래의 크래시가 묻힌다
            } finally {
                if (android != null) android.uncaughtException(thread, e);
            }
        });
    }

    private static File dir(Context c) { return new File(c.getFilesDir(), "crash"); }

    private static Crash.App version() { return new Crash.App(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE); }

    /** 메인 프로세스는 빈 글, 나머지는 ":wayland" 처럼 */
    private static String process(Context c, String name) { return name.replace(c.getPackageName(), ""); }

    // ================= 보내기 =================
    private final Context app;
    private final CrashBox box;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(r -> new Thread(() -> {
        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
        r.run();
    }, "pocketop-crash"));
    private boolean started;

    private AndroidCrash(Context app) {
        this.app = app;
        box = new CrashBox(dir(app));
    }

    /** {@code PocketopApp} 이 메인 프로세스에서 한 번 */
    public synchronized void start() {
        if (started) return;
        started = true;
        worker.execute(this::ask);
        worker.scheduleWithFixedDelay(this::look, 0, EVERY_MIN, TimeUnit.MINUTES);
    }

    /** 동의가 바뀌었다 */
    public void changed() {
        worker.execute(this::ask);
        worker.execute(this::look);
    }

    private void ask() {
        try {
            new CrashAsk(new File(dir(app), "asked"), AndroidNotices.of(app).notices, new CrashAsk.Port() {
                @Override public boolean answered() { return PocketopSettings.crashReportsAnswered(app); }
                @Override public boolean guided() { return Guide.of(app).pending(); }
            }).look();
        } catch (IOException e) {
            Log.w(AndroidReport.TAG, "크래시 보고의 동의를 알리지 못함", e);
        }
    }

    private void look() {
        try {
            if (sender().look()) worker.schedule(this::look, CrashSender.TRACE_WAIT, TimeUnit.MILLISECONDS);
        } catch (IOException | RuntimeException e) {
            Log.w(AndroidReport.TAG, "크래시 보고를 다루지 못함", e);   // 던지면 되풀이가 멈추거나 앱이 죽는다
        }
    }

    private CrashSender sender() { return new CrashSender(box, new ReportServer(address()), port); }

    private final CrashSender.Port port = new CrashSender.Port() {
        @Override public boolean agreed() { return PocketopSettings.crashReports(app); }
        @Override public long now() { return System.currentTimeMillis(); }
        @Override public Crash.App version() { return AndroidCrash.version(); }
        @Override public long installedAt() {
            try {
                return app.getPackageManager().getPackageInfo(app.getPackageName(), 0).lastUpdateTime;
            } catch (PackageManager.NameNotFoundException e) {
                return 0;   // 우리 패키지다: 없을 수 없다
            }
        }
        @Override public List<CrashSender.Exit> nativeExits() {
            List<CrashSender.Exit> out = new ArrayList<>();
            for (ApplicationExitInfo i : app.getSystemService(ActivityManager.class).getHistoricalProcessExitReasons(null, 0, ALL_EXITS))
                if (i.getReason() == ApplicationExitInfo.REASON_CRASH_NATIVE) out.add(exit(i));
            return out;
        }
        @Override public CrashReport.Facts facts(Crash c, boolean least) {
            // 로그를 읽고 GPU 를 여는 데 1초쯤 걸린다
            if (least) return new CrashReport.Facts(PocketopSettings.updateChannel(app), Capabilities.phone(), List.of());
            return new CrashReport.Facts(PocketopSettings.updateChannel(app), Capabilities.of(app).device(), appLog(c.at()));
        }
        @Override public Redactor redactor() { return AndroidReport.redactor(app); }
    };

    private CrashSender.Exit exit(ApplicationExitInfo i) {
        return new CrashSender.Exit() {
            @Override public long at() { return i.getTimestamp(); }
            @Override public String process() { return AndroidCrash.process(app, i.getProcessName()); }
            @Override public String status() { return "native crash, status=" + i.getStatus(); }
            @Override public String trace() {
                try (InputStream in = i.getTraceInputStream()) {
                    if (in == null) return null;
                    ByteArrayOutputStream all = new ByteArrayOutputStream();
                    byte[] b = new byte[64 << 10];
                    for (int n; all.size() < TRACE_BYTES && (n = in.read(b)) > 0; ) all.write(b, 0, n);
                    return Tombstone.read(all.toByteArray());
                } catch (IOException e) {
                    Log.w(AndroidReport.TAG, "네이티브 크래시의 기록을 읽지 못함", e);
                    return null;
                }
            }
            @Override public String log() {
                StringBuilder sb = new StringBuilder();
                for (String l : near(i.getTimestamp(), 10_000, 10_000, LogPick::crash, "-b", "crash")) {
                    String text = LogPick.nativeCrash(l);
                    if (text != null) sb.append(text).append('\n');
                }
                return sb.toString();
            }
        };
    }

    private static List<String> appLog(long at) { return near(at, LOG_BEFORE_MS, LOG_AFTER_MS, LogPick::beforeCrash); }

    /** 그때 앞뒤의 로그. 로그에는 해가 없어 글로 견준다: 해가 바뀌는 사이면 차례가 뒤집힌다 */
    private static List<String> near(long at, long before, long after, Predicate<String> pick, String... more) {
        String from = AndroidReport.stamp(at - before), to = AndroidReport.stamp(at + after);
        return AndroidReport.logcat(l -> pick.test(l) && LogPick.between(LogPick.time(l), from, to), more);
    }

    // ================= 화면 =================
    /** 보낸 보고(새것이 앞)와 아직 보내지 못한 수를 읽어 메인 스레드에서 건넨다 */
    public void mine(BiConsumer<List<SentCrash>, Integer> done) {
        // 읽기만 한다: 일꾼에 맡기면 서버가 답하지 않는 동안 화면이 빈다
        new Thread(() -> {
            CrashSender.Mine m = sender().mine();
            main.post(() -> done.accept(m.sent(), m.waiting()));
        }, "pocketop-crash-list").start();
    }

    /** 서버에서 지우고, 됐는지를 메인 스레드에서 건넨다 */
    public void delete(String id, Consumer<Boolean> done) {
        worker.execute(() -> {
            boolean gone = false;
            try {
                gone = sender().delete(id);
            } catch (IOException | RuntimeException e) {
                Log.w(AndroidReport.TAG, "보낸 크래시 보고를 지우지 못함", e);
            }
            boolean ok = gone;
            main.post(() -> done.accept(ok));
        });
    }

    // ================= 디버그 =================
    /**
     * {@code gui "crash …"} (docs/DEBUGGING.md): {@code java}·{@code native} 는 앱을 죽인다. {@code server} 는 debug 종류에서만, 이 기계 안의 주소만 받는다:
     * 다른 앱이 이 인텐트로 보고를 제 쪽으로 돌리지 못하게
     */
    @NotShown("디버그 인텐트의 답")
    public String debug(String command) {
        String[] a = command.split("\\s+");
        switch (a[0]) {
            case "java":
                main.post(() -> { throw new IllegalStateException("crash java"); });
                return "곧 죽음 (Java)";
            case "native":
                main.postDelayed(() -> Process.sendSignal(Process.myPid(), 6), 200);   // SIGABRT: 안드로이드가 네이티브 크래시로 적는다
                return "곧 죽음 (네이티브)";
            case "look":
                changed();
                return "지금 봄 (결과는 로그 PocketopReport)";
            case "server":
                if (!BuildConfig.DEBUG) return "실패: debug 종류에서만 받음";
                if (a.length != 2 || !a[1].matches("http://127\\.0\\.0\\.1:\\d{1,5}|off")) return "쓰는 법: crash server http://127.0.0.1:<포트>|off";
                try {
                    Files.createDirectories(other().getParentFile().toPath());
                    if (a[1].equals("off")) Files.deleteIfExists(other().toPath());
                    else Files.write(other().toPath(), a[1].getBytes(StandardCharsets.UTF_8));
                } catch (IOException e) {
                    Log.w(AndroidReport.TAG, "보고 서버의 주소를 적지 못함", e);
                    return "실패: 주소를 적지 못함";
                }
                return "보낼 곳 " + address();
            case "":
            case "status":
                return sender().describe() + ", 보낼 곳 " + address();
            default:
                return "쓰는 법: crash java|native|look|status|server <주소>";
        }
    }

    /** 시험용 주소를 적어 둔 파일. 앱이 죽었다 다시 떠도 남아야 시험이 된다 */
    private File other() { return new File(dir(app), "server"); }

    private String address() {
        if (!BuildConfig.DEBUG || !other().isFile()) return ReportServer.ADDRESS;
        try {
            return new String(Files.readAllBytes(other().toPath()), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return ReportServer.ADDRESS;
        }
    }
}
