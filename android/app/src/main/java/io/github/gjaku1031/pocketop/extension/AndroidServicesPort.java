package io.github.gjaku1031.pocketop.extension;

import android.content.Context;
import android.os.SystemClock;
import android.util.Log;

import io.github.gjaku1031.pocketop.guest.LinuxRuntime;
import io.github.gjaku1031.pocketop.gui.GuiService;

import java.io.File;
import java.io.IOException;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.IntConsumer;
import java.util.function.Predicate;

/** {@link Services} 의 폰 쪽. 프로그램은 늘 엔진의 {@code run} 으로 띄운다: 확장의 환경(규격 4.2)을 만드는 곳이 하나다 */
public final class AndroidServicesPort implements Services.Port {
    private static final String TAG = "PocketopExtRun";

    private final Context app;
    private final ScheduledExecutorService thread = Executors.newSingleThreadScheduledExecutor(r -> new Thread(r, "pocketop-ext-services"));

    public AndroidServicesPort(Context app) { this.app = app.getApplicationContext(); }

    @Override public Map<String, Records.Entry> records() { return Records.read(new File(LinuxRuntime.hostHome())); }
    @Override public boolean placed(Records.Entry e) { return new File(LinuxRuntime.root(), e.dir()).isDirectory(); }
    @Override public boolean outdated(Records.Entry e) { return OldNamesInBundle.find(new File(LinuxRuntime.root(), e.dir()).toPath(), e.digest()) != null; }
    @Override public Fit.Ubuntu ubuntu() { return AndroidExtensionPort.ubuntu(); }
    @Override public boolean desktopUp() { return GuiService.desktopListening(); }

    @Override public void start(Services.Key key, boolean desktop, IntConsumer ended) throws IOException {
        AndroidExtensionPort.launch(app, List.of("run", key.ext(), key.kind().word, key.name()), key.mark(), desktop ? Actions.Screen.DESKTOP : Actions.Screen.NONE, Map.of(), ended);
    }

    @Override public List<Integer> marked(Predicate<String> mark) { return MarkedProcesses.find(Paths.get("/proc"), mark); }
    @Override public void signal(int pid, boolean kill) { android.os.Process.sendSignal(pid, kill ? android.os.Process.SIGNAL_KILL : 15); }
    @Override public long now() { return SystemClock.elapsedRealtime(); }
    @Override public void pause(long ms) { SystemClock.sleep(ms); }

    @Override public void post(long delay, Runnable r) {
        thread.schedule(() -> {
            try { r.run(); } catch (RuntimeException e) { Log.e(TAG, "서비스 일 실패", e); }   // 던지면 조용히 사라진다
        }, delay, TimeUnit.MILLISECONDS);
    }
}
