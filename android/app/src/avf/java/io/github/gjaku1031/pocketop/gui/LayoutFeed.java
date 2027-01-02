package io.github.gjaku1031.pocketop.gui;

import android.util.Log;

import io.github.gjaku1031.pocketop.phoneoutput.PhoneOutputLayout;
import io.github.gjaku1031.pocketop.relay.Relay;
import io.github.gjaku1031.pocketop.relay.RelayCommand;
import io.github.gjaku1031.pocketop.relay.RelayDialer;
import io.github.gjaku1031.pocketop.relay.RelayProcess;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;

/**
 * KWin 이 두 화면을 어떻게 놓았는지 듣는다: 둘째가 꽂혀 있는 동안만 게스트의 {@code pocketop-screens} 를 돌려, 바뀔 때마다 나오는 줄을 읽는다
 * (docs/avf/PROTOCOL.md "두 화면의 배치"). 끊기면 꽂혀 있는 동안 다시 돌린다
 */
final class LayoutFeed implements AutoCloseable {
    private static final String PROGRAM = "/run/pocketop/bin/pocketop-screens";
    /** 끝나거나 붙지 못한 뒤 다시 돌리기까지 (ms) */
    private static final int AGAIN_MS = 1000;

    private final Relay relay;
    private final Consumer<PhoneOutputLayout> heard;

    // 아래는 모두 this 를 쥐고
    private boolean on, closed;
    private RelayProcess running;
    /** 도는 것을 우리가 끝냈다: 쉬지 않고 다시 본다 */
    private boolean cut;

    /**
     * @param dialer 게스트에 거는 길
     * @param heard  새 배치를 받을 곳. 읽는 스레드에서 부르고, 끈 뒤에는 부르지 않는다
     */
    LayoutFeed(RelayDialer dialer, Consumer<PhoneOutputLayout> heard) {
        relay = new Relay(dialer);
        this.heard = heard;
        Thread t = new Thread(this::run, "pocketop-layout-in");
        t.setDaemon(true);
        t.start();
    }

    /** 듣기 시작하거나 그만둔다. 켤 때마다 처음부터 다시 들으므로 바뀐 것이 없어도 지금 배치가 한 번 온다 */
    synchronized void on(boolean on) {
        this.on = on;
        stop();
        notifyAll();
    }

    @Override public synchronized void close() {
        closed = true;
        stop();
        notifyAll();
    }

    private void stop() {
        if (running != null) running.hangUp();
        running = null;
        cut = true;
    }

    private void run() {
        boolean told = false;   // 데스크탑이 바쁜 동안 1초마다 같은 줄을 남기지 않는다
        while (awaitOn()) {
            try {
                RelayProcess p = relay.start(new RelayCommand(PROGRAM).mergeErrors());
                try {
                    if (hold(p)) told = read(p) || told;
                } finally {
                    p.hangUp();
                }
            } catch (IOException e) {
                if (!told) Log.w(DesktopCodes.TAG, "두 화면의 배치를 듣지 못함: 다시 해 봄", e);
                told = true;
            }
            rest();
        }
    }

    /** 끝날 때까지 읽는다. 배치가 아닌 줄은 그 프로그램이 안 되는 까닭이다. 남겼으면 참 */
    private boolean read(RelayProcess p) throws IOException {
        BufferedReader in = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8));
        boolean told = false;
        for (String line; (line = in.readLine()) != null; ) {
            PhoneOutputLayout l = PhoneOutputLayout.parse(line);
            if (l == null) {
                if (!told) Log.w(DesktopCodes.TAG, "두 화면의 배치: " + line);
                told = true;
                continue;
            }
            synchronized (this) {
                if (running == p) heard.accept(l);
            }
        }
        return told;
    }

    /** 도는 동안 꺼졌으면 거짓 */
    private synchronized boolean hold(RelayProcess p) {
        if (!on || closed || cut) return false;
        running = p;
        return true;
    }

    private synchronized boolean awaitOn() {
        try {
            while (!on && !closed) wait();
        } catch (InterruptedException e) {
            return false;
        }
        cut = false;
        return !closed;
    }

    private synchronized void rest() {
        running = null;
        try {
            if (on && !closed && !cut) wait(AGAIN_MS);
        } catch (InterruptedException e) {
            closed = true;
        }
    }
}
