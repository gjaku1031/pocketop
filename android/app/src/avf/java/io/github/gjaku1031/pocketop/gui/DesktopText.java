package io.github.gjaku1031.pocketop.gui;

import android.util.Log;

import io.github.gjaku1031.pocketop.relay.Relay;
import io.github.gjaku1031.pocketop.relay.RelayCommand;
import io.github.gjaku1031.pocketop.relay.RelayDialer;
import io.github.gjaku1031.pocketop.relay.RelayProcess;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Pocketop 이 조합한 글자와 키보드 배열을 게스트의 KWin 에 넣는다 (ADR-0008, docs/avf/PROTOCOL.md "세션의 데몬"). 글자는 키와 다른 길로 가므로
 * 차례는 {@link GuestInput} 의 줄 하나로 맞춘다: 앞의 키를 다 보낸 뒤에 넣고, 완성된 글자는 KWin 이 처리했다는 답을 받고서야 뒤의 키를 보낸다.
 * <p>
 * 입력란과 앱 메뉴의 표시는 게스트의 입력기가 알려 주는 대로 앱의 {@code files/.wayland-rt} 에 적는다. 메인 프로세스가 키마다 읽는 자리이고
 * ({@code input.DesktopText}), 지금 판은 게스트가 그 폴더에 바로 적는다
 */
final class DesktopText implements SessionLink.Daemon, AutoCloseable {
    /** 완성된 글자의 답을 기다리는 한도 (ms). 그동안 뒤따르는 키는 줄에서 기다린다. 지금 판과 같다 */
    static final int WAIT_MS = 150;
    private static final String FIELD = "pocketop-ime.active", MENU = "pocketop-ime.menu";
    /** 배열을 바꾸는 데 두는 한도 (초). kwriteconfig6 을 세 번 돌린다 */
    private static final int LAYOUT_SECONDS = 30;

    private final SessionLink link;
    private final GuestInput keys;
    private final Path marks;
    private final Relay relay;
    private final ExecutorService layouts = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "pocketop-layout");
        t.setDaemon(true);
        return t;
    });

    // 아래는 모두 this 를 쥐고
    /** 완성된 글자를 보내고 아직 받지 못한 답의 수. 기다리다 지나친 답은 다음 것의 답보다 먼저 온다 */
    private int owed;
    private boolean up;
    private String layout, applied;

    /**
     * 아직 붙지 않는다. 앞 프로세스가 남긴 표시를 지운다.
     *
     * @param dialer 게스트에 거는 길
     * @param keys   키의 줄
     * @param marks  표시를 적을 폴더
     */
    DesktopText(RelayDialer dialer, GuestInput keys, File marks) {
        this.keys = keys;
        this.marks = marks.toPath();
        relay = new Relay(dialer);
        lost();
        link = new SessionLink(dialer, "pocketop-ime.sock", "pocketop-ime", this);
    }

    /** 데스크탑이 떠 있나 */
    void up(boolean on) {
        link.up(on);
        synchronized (this) {
            if (on && !up) applied = null;   // 우분투를 새로 깔았을 수도 있다
            up = on;
        }
        if (on) layouts.execute(this::applyLayout);
    }

    /** 조합이 끝난 글자 */
    void commit(String text) { keys.after(() -> send('C', text)); }

    /** 조합 중인 글자. 빈 글이면 조합이 없어졌다 */
    void preedit(String text) { keys.after(() -> send('P', text)); }

    /** 앱 메뉴의 검색칸이 글자를 받을 때까지 뒤의 글자를 쥐게 한다 (F-171) */
    void awaitField() { keys.after(() -> send('F', "")); }

    /** 키를 풀 XKB 배열 ({@code de}, {@code ch:fr}). 데스크탑이 떠 있지 않으면 뜰 때 넣는다 */
    void layout(String xkb) {
        synchronized (this) { layout = xkb; }
        layouts.execute(this::applyLayout);
    }

    @Override public void close() {
        link.close();
        layouts.shutdownNow();
    }

    private void send(char kind, String text) {
        byte[] line = (kind + text.replace('\n', ' ') + "\n").getBytes(StandardCharsets.UTF_8);
        if (kind == 'C') synchronized (this) { owed++; }
        boolean sent = link.write(out -> out.write(line));
        if (kind != 'C') return;
        long until = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(WAIT_MS);
        synchronized (this) {
            if (!sent) owed = 0;   // 붙어 있지 않다: 답할 데몬이 없다
            try {
                for (long left; owed > 0 && (left = until - System.nanoTime()) > 0; ) TimeUnit.NANOSECONDS.timedWait(this, left);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            // 이 뒤의 키는 글자보다 먼저 닿을 수 있다. 글의 차례가 바뀌었다는 말이 있으면 이 줄부터 본다
            if (owed > 0) Log.w(DesktopCodes.TAG, "글자의 답이 " + WAIT_MS + "ms 안에 오지 않아 다음 것을 보냄 (밀린 답 " + owed + ")");
        }
    }

    // ================= 입력기가 하는 말 =================
    @Override public void talk(InputStream in) throws IOException {
        if (!link.write(out -> out.write("W\n".getBytes(StandardCharsets.UTF_8)))) return;
        while (true) {
            String line = SessionLink.line(in);
            if (line.equals("k")) answered();
            else if (line.startsWith("a")) mark(FIELD, line.substring(1));
            else if (line.startsWith("m")) mark(MENU, line.substring(1));
            else throw new IOException("not the input method: " + line.length() + " bytes");
        }
    }

    @Override public void lost() {
        synchronized (this) {
            owed = 0;
            notifyAll();
        }
        mark(FIELD, "");
        mark(MENU, "");
    }

    private synchronized void answered() {
        if (owed > 0) owed--;
        notifyAll();
    }

    /** 표시를 적거나 (번호가 비었으면) 지운다. 메인은 아무 때나 읽으므로 이름을 바꿔 한 번에 놓는다 */
    private void mark(String name, String number) {
        try {
            if (number.isEmpty()) {
                Files.deleteIfExists(marks.resolve(name));
                return;
            }
            Files.createDirectories(marks);
            Path part = marks.resolve(name + ".tmp");
            Files.write(part, number.getBytes(StandardCharsets.UTF_8));
            Files.move(part, marks.resolve(name), StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            Log.w(DesktopCodes.TAG, "표시 " + name + " 를 적지 못함", e);
        }
    }

    // ================= 키보드 배열 =================
    private void applyLayout() {
        String want;
        synchronized (this) {
            if (!up || layout == null || layout.equals(applied)) return;
            want = layout;
        }
        try {
            RelayProcess p = relay.start(new RelayCommand("/run/pocketop/bin/pocketop-keyboard-layout", "--live", want).mergeErrors());
            try {
                if (!p.waitFor(LAYOUT_SECONDS, TimeUnit.SECONDS)) throw new IOException("still running");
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
