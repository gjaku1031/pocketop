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
import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** 떠 있는 데스크탑에 게스트의 명령으로 넣는 설정 하나 (키보드 배열, 커서의 모션 블러). 데스크탑이 떠 있지 않으면 뜰 때 넣는다 */
final class DesktopSetting implements AutoCloseable {
    /** 명령 하나에 두는 한도 (초). 키보드 배열은 kwriteconfig6 을 세 번 돌린다 */
    private static final int SECONDS = 30;

    private final Relay relay;
    /** 명령의 파일 이름 (로그) */
    private final String name;
    private final String[] command;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "pocketop-setting");
        t.setDaemon(true);
        return t;
    });

    // 아래는 모두 this 를 쥐고
    private boolean up;
    private String wanted, applied;

    /**
     * 설정 하나를 만든다. 값은 {@link #set} 으로 정한다.
     *
     * @param dialer  게스트에 거는 길
     * @param command 게스트의 명령. 값은 마지막 인자로 붙는다
     */
    DesktopSetting(RelayDialer dialer, String... command) {
        relay = new Relay(dialer);
        this.command = command;
        name = command[0].substring(command[0].lastIndexOf('/') + 1);
    }

    /** 데스크탑이 떠 있나 */
    synchronized void up(boolean on) {
        if (on && !up) applied = null;   // 우분투를 새로 깔았을 수도 있다
        up = on;
        if (on) worker.execute(this::apply);
    }

    /** 바라는 값. 떠 있는 데스크탑에는 바로 넣는다 */
    synchronized void set(String value) {
        wanted = value;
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
            String[] argv = Arrays.copyOf(command, command.length + 1);
            argv[command.length] = want;
            String answer;
            RelayProcess p = relay.start(new RelayCommand(argv).mergeErrors());
            try {
                if (!p.waitFor(SECONDS, TimeUnit.SECONDS)) throw new IOException("still running");
                answer = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8)).readLine();
                if (p.exitValue() != 0) throw new IOException(answer);
            } finally {
                p.destroy();
            }
            synchronized (this) { applied = want; }
            Log.i(DesktopCodes.TAG, name + " " + want + (answer == null || answer.equals(want) ? "" : ": " + answer));
        } catch (IOException e) {
            Log.w(DesktopCodes.TAG, name + " " + want + " 를 넣지 못함. 데스크탑이 다시 뜨거나 값을 고르면 다시 한다", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
