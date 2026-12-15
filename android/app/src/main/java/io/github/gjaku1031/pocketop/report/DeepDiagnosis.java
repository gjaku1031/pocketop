package io.github.gjaku1031.pocketop.report;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;

import io.github.gjaku1031.pocketop.pacesetter.PhoneCommand;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * 깊은 진단 (#29, 결정 56): 켜면 10분 동안 모니터와 프레임의 상태를 자주 적고, 무선 디버깅이 있으면 시스템의 화면 로그와 SurfaceFlinger 의
 * 상태를 모은다. 메인 프로세스에 하나. 끄는 사람이 없어도 {@link DeepClock} 이 끝나면 멈춘다.
 * <p>
 * 모은 것은 고르고 가린 뒤에 파일({@code files/report/deep.log})에 적는다: 다른 앱의 글은 파일에도 남지 않는다.
 */
public final class DeepDiagnosis {
    /** 우리 상태를 적는 간격, 셸로 모으는 간격 */
    private static final long LOOK_MS = 10_000, SHELL_MS = 60_000;
    private static final long SHELL_TIMEOUT_MS = 20_000;
    /** 모은 파일의 상한. 넘으면 그만 적는다 */
    private static final long MAX_BYTES = 2 << 20;
    /** 이보다 오래된 것은 보고에 담지 않고 지운다 */
    private static final long KEEP_MS = 24 * 3600_000L;
    private static final String DUMP = "dumpsys SurfaceFlinger | head -c 400000", STATS = "dumpsys SurfaceFlinger --timestats ";

    @android.annotation.SuppressLint("StaticFieldLeak")   // 쥐고 있는 것은 앱 Context 다
    private static DeepDiagnosis instance;

    public static synchronized DeepDiagnosis of(Context c) {
        if (instance == null) instance = new DeepDiagnosis(c.getApplicationContext());
        return instance;
    }

    private final Context app;
    private final DeepClock clock;
    private final File file;
    private Thread thread;
    /** 지금 상태의 글. 화면과 세션의 것이라 앱이 넣어 준다 */
    private volatile Supplier<String> state = () -> "";
    /** 시스템 logcat 을 여기까지 담았다 */
    private String seen;
    /** 새로 켰다: 앞에 모은 것을 지우고 시작한다 */
    private boolean fresh;
    private final Handler main = new Handler(Looper.getMainLooper());

    private DeepDiagnosis(Context app) {
        this.app = app;
        file = new File(app.getFilesDir(), "report/deep.log");
        SharedPreferences p = app.getSharedPreferences("pocketop-report", Context.MODE_PRIVATE);
        clock = new DeepClock(new DeepClock.Store() {
            @Override public long get(String key) { return p.getLong(key, 0); }
            @Override public void put(int boot, long until) { p.edit().putLong(DeepClock.BOOT, boot).putLong(DeepClock.UNTIL, until).apply(); }
            @Override public void clear() { p.edit().clear().apply(); }
        }, new DeepClock.Phone() {
            @Override public long elapsedMs() { return SystemClock.elapsedRealtime(); }
            @Override public int boot() { return Settings.Global.getInt(app.getContentResolver(), Settings.Global.BOOT_COUNT, 0); }
        });
    }

    /** 앱이 떴다. 앞 프로세스가 켜 두고 죽었으면 남은 시간만큼 잇는다 */
    public synchronized void follow(Supplier<String> state) {
        this.state = state;
        if (clock.leftMs() > 0) run();
    }

    public long leftMs() { return clock.leftMs(); }

    public synchronized void start() {
        if (clock.leftMs() > 0) return;
        clock.start();
        fresh = true;
        run();   // 앞의 것이 마지막 모으기를 하는 중이면 그것이 끝나며 이어 켠다
    }

    public synchronized void stop() {
        clock.stop();
        if (thread != null) thread.interrupt();
    }

    private static final String TAG = AndroidReport.TAG;

    private void run() {
        if (thread != null) return;
        Log.i(TAG, "깊은 진단 시작: " + clock.leftMs() / 1000 + "초 남음");
        // 이어서 켜졌으면 앞 프로세스가 마지막으로 적은 때부터: 왜 죽었는지가 그 사이에 있다
        seen = AndroidReport.stamp(!fresh && file.exists() ? file.lastModified() : System.currentTimeMillis());
        if (fresh && file.exists() && !file.delete()) Log.w(TAG, "앞의 깊은 진단을 지우지 못함");
        fresh = false;
        thread = new Thread(this::loop, "pocketop-deep");
        thread.setDaemon(true);
        thread.start();
    }

    private void loop() {
        Redactor redactor = AndroidReport.redactor(app);
        try {
            shell(redactor, STATS + "-enable -clear > /dev/null; " + DUMP);
            long next = SystemClock.elapsedRealtime() + SHELL_MS;
            for (long left; (left = clock.leftMs()) > 0; ) {
                main.post(() -> Log.i(TAG, "깊은 진단: " + state.get()));   // 모니터와 세션은 메인 스레드의 것이다
                if (SystemClock.elapsedRealtime() >= next) {
                    system(redactor);
                    next = SystemClock.elapsedRealtime() + SHELL_MS;
                }
                try { Thread.sleep(Math.min(LOOK_MS, left)); } catch (InterruptedException e) { break; }   // 사람이 껐다
            }
            system(redactor);
            shell(redactor, DUMP + "; " + STATS + "-dump -disable");
        } catch (IOException e) {
            Log.w(TAG, "깊은 진단을 적지 못함", e);
        } finally {
            Log.i(TAG, "깊은 진단 끝");
            synchronized (this) {
                thread = null;
                if (clock.leftMs() > 0) run();   // 끝내는 사이에 다시 켰다
            }
        }
    }

    /** 앞에서 담은 뒤의 시스템 로그 */
    private void system(Redactor redactor) throws IOException {
        PhoneCommand.Result r = PhoneCommand.run(app, "logcat -d -v threadtime -T '" + seen + "' " + LogPick.filter() + " | tail -n 4000", SHELL_TIMEOUT_MS);
        if (!r.ran()) { Log.i(TAG, "깊은 진단: 시스템 로그 없음 (" + r.why() + ")"); return; }
        List<String> out = new ArrayList<>();
        String last = seen;
        for (String l : r.out().split("\n")) {
            String at = LogPick.time(l);
            if (at == null || at.compareTo(seen) <= 0) continue;
            last = at;
            String kept = LogPick.system(l);
            if (kept != null) out.add(redactor.clean(kept));
        }
        seen = last;
        write(out);
    }

    private void shell(Redactor redactor, String command) throws IOException {
        PhoneCommand.Result r = PhoneCommand.run(app, command, SHELL_TIMEOUT_MS);
        if (!r.ran()) { Log.i(TAG, "깊은 진단: SurfaceFlinger 상태 없음 (" + r.why() + ")"); return; }
        List<String> out = new ArrayList<>(List.of("-- SurfaceFlinger " + AndroidReport.stamp(System.currentTimeMillis())));
        for (String l : r.out().split("\n")) {
            String kept = LogPick.surfaceFlinger(l);
            if (kept != null) out.add(redactor.clean(kept));
        }
        write(out);
    }

    private synchronized void write(List<String> lines) throws IOException {
        File dir = file.getParentFile();
        if (dir != null && !dir.isDirectory() && !dir.mkdirs()) throw new IOException("폴더를 만들지 못함");
        if (file.length() > MAX_BYTES) { Log.w(TAG, "깊은 진단이 " + MAX_BYTES + "B 를 넘어 " + lines.size() + "줄을 담지 않음"); return; }
        try (FileOutputStream out = new FileOutputStream(file, true)) {
            for (String l : lines) out.write((l + "\n").getBytes(StandardCharsets.UTF_8));
        }
    }

    /** 모은 것. 하루가 지났으면 지우고 없는 것으로 친다 */
    synchronized List<String> collected() {
        if (System.currentTimeMillis() - file.lastModified() > KEEP_MS) {
            if (file.exists() && !file.delete()) Log.w(TAG, "오래된 깊은 진단을 지우지 못함");
            return List.of();
        }
        return GuestLogs.tail(file, Report.SECTION_CHARS * 2, l -> true);
    }
}
