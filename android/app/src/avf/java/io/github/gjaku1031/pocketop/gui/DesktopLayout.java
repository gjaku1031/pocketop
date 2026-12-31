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

/** 게스트의 KWin 이 키를 풀 키보드 배열. 데스크탑이 떠 있지 않으면 뜰 때 넣는다 */
final class DesktopLayout implements AutoCloseable {
    /** 배열을 바꾸는 데 두는 한도 (초). kwriteconfig6 을 세 번 돌린다 */
    private static final int SECONDS = 30;

    private final Relay relay;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "pocketop-layout");
        t.setDaemon(true);
        return t;
    });

    // 아래는 모두 this 를 쥐고
    private boolean up;
    private String wanted, applied;

    /** @param dialer 게스트에 거는 길 */
    DesktopLayout(RelayDialer dialer) { relay = new Relay(dialer); }

    /** 데스크탑이 떠 있나 */
    synchronized void up(boolean on) {
        if (on && !up) applied = null;   // 우분투를 새로 깔았을 수도 있다
        up = on;
        if (on) worker.execute(this::apply);
    }

    /** XKB 배열 ({@code de}, {@code ch:fr}) */
    synchronized void set(String xkb) {
        wanted = xkb;
        worker.execute(this::apply);
    }

    @Override public void close() { worker.shutdownNow(); }

    private void apply() {
        String want;
        synchronized (this) {
            if (!up || wanted == null || wanted.equals(applied)) return;
            want = wanted;
        }
        try {
            RelayProcess p = relay.start(new RelayCommand("/run/pocketop/bin/pocketop-keyboard-layout", "--live", want).mergeErrors());
            try {
                if (!p.waitFor(SECONDS, TimeUnit.SECONDS)) throw new IOException("still running");
                if (p.exitValue() != 0) throw new IOException(new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8)).readLine());
            } finally {
                p.destroy();
            }
            synchronized (this) { applied = want; }
            Log.i(DesktopCodes.TAG, "키보드 배열 " + want);
        } catch (IOException e) {
            Log.w(DesktopCodes.TAG, "키보드 배열 " + want + " 를 넣지 못함. 데스크탑이 다시 뜨거나 배열을 고르면 다시 한다", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
