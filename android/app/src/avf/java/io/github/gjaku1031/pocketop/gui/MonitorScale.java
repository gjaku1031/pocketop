package io.github.gjaku1031.pocketop.gui;

import android.util.Log;

import io.github.gjaku1031.pocketop.relay.Relay;
import io.github.gjaku1031.pocketop.relay.RelayCommand;
import io.github.gjaku1031.pocketop.relay.RelayDialer;
import io.github.gjaku1031.pocketop.relay.RelayProcess;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * 데스크탑의 배율을 꽂힌 모니터에 맞춘다. 게스트의 가상 모니터는 바뀌어도 같은 모니터로 보여 KWin 이 배율을 그대로 둔다. 그래서 데스크탑이 뜰 때와
 * 모니터가 바뀔 때마다 크기와 인치를 게스트의 {@code pocketop-screens monitor} 에 알리고, 배율은 거기서 정한다 (docs/avf/PROTOCOL.md). 맞추는 사이
 * 또 바뀌면 앞의 것은 끝낸다: 게스트는 오지 않을 크기를 기다리고 있을 수 있다
 */
final class MonitorScale implements AutoCloseable {
    private static final String PROGRAM = "/run/pocketop/bin/pocketop-screens";
    /** 한 번에 두는 한도 (초). KWin 이 새 크기를 받아들이기를 기다리는 것까지다 */
    private static final int SECONDS = 60;

    private final Relay relay;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "pocketop-scale");
        t.setDaemon(true);
        return t;
    });

    // 아래는 모두 this 를 쥐고
    private boolean up;
    /** 지금 모니터의 "너비 높이 dpi" 와, 게스트가 마지막으로 맞춘 것 */
    private String wanted, applied;
    /** 게스트에서 {@link #fitting} 에 맞추는 중인 것. 없으면 null */
    private RelayProcess running;
    private String fitting;

    /** @param dialer 게스트에 거는 길 */
    MonitorScale(RelayDialer dialer) { relay = new Relay(dialer); }

    /** 데스크탑이 떠 있나 */
    synchronized void up(boolean on) {
        if (on && !up) applied = null;
        up = on;
        if (on) worker.execute(this::apply);
    }

    /**
     * 데스크탑이 이 모니터의 크기가 됐다
     *
     * @param w   너비 (px)
     * @param h   높이
     * @param dpi 1인치에 든 픽셀. 모르면 0
     */
    synchronized void monitor(int w, int h, int dpi) {
        wanted = w + " " + h + " " + dpi;
        if (running != null && !wanted.equals(fitting)) running.destroy();   // SIGTERM: 기다리는 중이면 그만두고, 바꾸는 중이면 마치고 끝난다
        worker.execute(this::apply);
    }

    @Override public void close() { worker.shutdownNow(); }

    private void apply() {
        String want;
        synchronized (this) {
            if (!up || wanted == null || wanted.equals(applied)) return;
            want = wanted;
        }
        String[] f = want.split(" ");
        try {
            RelayProcess p = relay.start(new RelayCommand(PROGRAM, "monitor", f[0], f[1], f[2]).mergeErrors());
            try {
                synchronized (this) {
                    running = p;
                    fitting = want;
                    if (!want.equals(wanted)) p.destroy();   // 띄우는 사이 또 바뀌었다
                }
                if (!p.waitFor(SECONDS, TimeUnit.SECONDS)) throw new IOException("still running");
                String said = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8)).readLine();
                if (p.exitValue() != 0) throw new IOException(said);
                Log.i(DesktopCodes.TAG, "모니터 " + want + ": 배율 " + said);
            } finally {
                synchronized (this) { running = null; }
                p.destroy();
            }
            synchronized (this) { applied = want; }
        } catch (IOException e) {
            synchronized (this) {
                if (!want.equals(wanted)) {
                    Log.i(DesktopCodes.TAG, "모니터 " + want + " 은 지나갔다: 배율은 다음 것에 맞춘다");
                    return;
                }
            }
            Log.w(DesktopCodes.TAG, "모니터 " + want + " 에 배율을 맞추지 못함. 데스크탑이 다시 뜨거나 모니터가 바뀌면 다시 한다", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
