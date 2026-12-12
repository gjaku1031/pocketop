package io.github.gjaku1031.pocketop.extension;

import android.content.Context;
import android.os.SystemClock;
import android.util.Log;

import io.github.gjaku1031.pocketop.guest.LinuxRuntime;
import io.github.gjaku1031.pocketop.gui.GuiService;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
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
    private static final String TAG = "DeckExtRun";
    private static final int LOG_CHARS = 2000;

    private final Context app;
    private final ScheduledExecutorService thread = Executors.newSingleThreadScheduledExecutor(r -> new Thread(r, "deck-ext-services"));

    public AndroidServicesPort(Context app) { this.app = app.getApplicationContext(); }

    @Override public Map<String, Records.Entry> installed() {
        Map<String, Records.Entry> all = Records.read(new File(LinuxRuntime.hostHome()));
        all.values().removeIf(e -> !new File(LinuxRuntime.root(), e.dir()).isDirectory());
        return all;
    }

    @Override public Fit.Ubuntu ubuntu() { return AndroidExtensionPort.ubuntu(); }
    @Override public boolean desktopUp() { return GuiService.desktopListening(); }

    @Override public void start(Services.Key key, boolean desktop, IntConsumer ended) throws IOException {
        ProcessBuilder pb = AndroidExtensionPort.engine(List.of("run", key.ext(), key.kind().word, key.name()));
        Map<String, String> env = pb.environment();
        env.put(MarkedProcesses.VARIABLE, key.mark());   // 엔진도 넣지만, 파이썬이 뜨는 동안에 내려도 찾을 수 있게
        if (desktop) {
            env.put("XDG_RUNTIME_DIR", "/run/deck");
            env.put("WAYLAND_DISPLAY", "wayland-1");
            env.put("XDG_SESSION_TYPE", "wayland");
            env.put("XDG_CURRENT_DESKTOP", "KDE");
            // 데스크탑이 뜰 때마다 달라진다 (guest/assets/linux/deck-desktop.sh 가 적는다)
            env.put("DBUS_SESSION_BUS_ADDRESS", new String(Files.readAllBytes(LinuxRuntime.guestRun("deck-session-bus").toPath()), StandardCharsets.UTF_8).strip());
        }
        // 프로그램의 출력은 엔진이 상태 폴더의 log/ 로 돌린다. 여기 남는 것은 그 전에 안 된 까닭뿐이다
        File out = File.createTempFile("ext-run-", ".out", app.getCacheDir());
        Process p;
        try {
            p = pb.redirectErrorStream(true).redirectInput(new File("/dev/null")).redirectOutput(out).start();
        } catch (IOException e) {
            Files.deleteIfExists(out.toPath());
            throw e;
        }
        new Thread(() -> {
            int code = -1;
            try {
                code = p.waitFor();
                String text = new String(Files.readAllBytes(out.toPath()), StandardCharsets.UTF_8).strip();
                if (!text.isEmpty()) Log.w(TAG, key.mark() + ": " + text.substring(Math.max(0, text.length() - LOG_CHARS)));
                Files.deleteIfExists(out.toPath());
            } catch (IOException | InterruptedException e) {
                Log.w(TAG, key.mark() + " 의 끝을 보지 못함", e);
            }
            ended.accept(code);
        }, "deck-ext-" + key.name()).start();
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
