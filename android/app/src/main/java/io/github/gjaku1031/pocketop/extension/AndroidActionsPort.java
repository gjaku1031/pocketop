package io.github.gjaku1031.pocketop.extension;

import io.github.gjaku1031.pocketop.guest.MarkedProcesses;
import android.content.Context;
import android.os.SystemClock;
import android.util.Log;

import io.github.gjaku1031.pocketop.gui.GuiService;

import java.io.IOException;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.IntConsumer;
import java.util.function.Predicate;

/** {@link Actions} 의 폰 쪽 */
public final class AndroidActionsPort implements Actions.Port {
    private final Context app;
    private final Services services;
    private final ScheduledExecutorService thread = Executors.newSingleThreadScheduledExecutor(r -> new Thread(r, "pocketop-ext-actions"));

    private AndroidActionsPort(Context app, Services services) {
        this.app = app.getApplicationContext();
        this.services = services;
    }

    public static Actions actions(Context app, Services services) { return new Actions(new AndroidActionsPort(app, services)); }

    @Override public long turn(String ext) { return services.turn(ext); }
    @Override public boolean desktopUp() { return GuiService.desktopListening(); }
    @Override public boolean monitorUp() { return GuiService.monitorListening(); }

    @Override public void start(ExtensionRun run, Actions.Screen screen, Map<String, String> more, IntConsumer ended) throws IOException {
        AndroidExtensionPort.launch(app, run.args(), run.mark(), screen, more, ended);
    }

    @Override public ProcessBuilder terminal(ExtensionRun run) throws IOException { return AndroidExtensionPort.run(run.args(), run.mark(), Actions.Screen.NONE); }

    @Override public List<Integer> marked(Predicate<String> mark) { return MarkedProcesses.find(Paths.get("/proc"), mark); }
    @Override public void signal(int pid, boolean kill) { android.os.Process.sendSignal(pid, kill ? android.os.Process.SIGNAL_KILL : 15); }
    @Override public long now() { return SystemClock.elapsedRealtime(); }
    @Override public void pause(long ms) { SystemClock.sleep(ms); }

    @Override public void post(long delay, Runnable r) {
        thread.schedule(() -> {
            try { r.run(); } catch (RuntimeException e) { Log.e("PocketopExtRun", "확장의 명령 일 실패", e); }   // 던지면 조용히 사라진다
        }, delay, TimeUnit.MILLISECONDS);
    }
}
