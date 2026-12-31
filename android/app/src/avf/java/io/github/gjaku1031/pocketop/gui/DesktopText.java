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
 * 차례는 {@link GuestInput} 의 줄 하나로 맞춘다: 앞의 키가 다 들어간 뒤에 넣고, 완성된 글자는 KWin 이 처리했다는 답을 받고서야 뒤의 키를 보낸다.
 * 답이 늦으면 모두 밀리고, 끝내 없으면 그 데몬을 버린다. 뒤의 키가 먼저 가는 일은 없다.
 * <p>
 * 입력란과 앱 메뉴의 표시는 게스트의 입력기가 알려 주는 대로 앱의 {@code files/.wayland-rt} 에 적는다. 메인 프로세스가 키마다 읽는 자리이고
 * ({@code input.DesktopText}), 지금 판은 게스트가 그 폴더에 바로 적는다
 */
final class DesktopText implements SessionLink.Daemon, AutoCloseable {
    /**
     * 누름이 KWin 을 지난 뒤 글자를 넣기까지 (ms). Qt 는 받은 키를 제 줄에 세우고 입력기의 글자는 바로 넣어서, 둘을 한꺼번에 받으면 글자가 먼저
     * 들어간다 (F-194). 놀고 있는 Kate 와 Konsole 은 10ms 부터 맞았다. 사람의 손은 이보다 느려 밀린 것을 몰아 보낼 때만 기다린다
     */
    static final int GAP_MS = 30;
    private static final String FIELD = "pocketop-ime.active", MENU = "pocketop-ime.menu";
    /** 배열을 바꾸는 데 두는 한도 (초). kwriteconfig6 을 세 번 돌린다 */
    private static final int LAYOUT_SECONDS = 30;

    private final SessionLink link;
    private final GuestInput keys;
    private final Path marks;
    private final Relay relay;
    /** 답이 이만큼 없으면 데몬이 죽은 것으로 본다 (ms) */
    private final int stuckMs;
    private final ExecutorService layouts = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "pocketop-layout");
        t.setDaemon(true);
        return t;
    });

    /** 데몬에 마지막으로 보낸 것이 조합 중인 글자다. 줄의 일을 하는 스레드만 */
    private boolean composing;

    // 아래는 모두 this 를 쥐고
    /** 데몬에 청하고 아직 받지 못한 답의 수 */
    private int owed;
    /** 그 가운데 누름을 물은 것이 있다 */
    private boolean confirming;
    /** 이때까지는 글자를 보내지 않는다 ({@link System#nanoTime}) */
    private long go = System.nanoTime();
    /** 입력란에 포커스가 있다 */
    private boolean field;
    /** 아직 묻지 않은 누름이 있다: 입력란이 없을 때 누른 것 */
    private boolean unconfirmed;
    private boolean up;
    private String layout, applied;

    /**
     * 아직 붙지 않는다. 앞 프로세스가 남긴 표시를 지운다.
     *
     * @param dialer 게스트에 거는 길
     * @param keys   키의 줄
     * @param marks  표시를 적을 폴더
     */
    DesktopText(RelayDialer dialer, GuestInput keys, File marks) { this(dialer, keys, marks, GuestInput.STUCK_MS); }

    DesktopText(RelayDialer dialer, GuestInput keys, File marks, int stuckMs) {
        this.keys = keys;
        this.stuckMs = stuckMs;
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

    /** 수식키가 아닌 키나 단추를 눌렀다. 누름을 줄에 넣은 바로 뒤에 부른다. 수식키까지 물으면 겹자음마다 {@link #GAP_MS} 를 기다린다 */
    void pressed() {
        boolean now;
        synchronized (this) {
            now = field;
            unconfirmed = !now;
        }
        if (now) keys.after(this::confirm);   // 다음 글자가 기다리지 않게 미리 묻는다
    }

    /** 조합이 끝난 글자 */
    void commit(String text) { put('C', text); }

    /** 조합 중인 글자. 빈 글이면 조합이 없어졌다 */
    void preedit(String text) { put('P', text); }

    /** 앱 메뉴의 검색칸이 글자를 받을 때까지 뒤의 글자를 쥐게 한다 (F-171) */
    void awaitField() { put('F', ""); }

    /** 키를 풀 XKB 배열 ({@code de}, {@code ch:fr}). 데스크탑이 떠 있지 않으면 뜰 때 넣는다 */
    void layout(String xkb) {
        synchronized (this) { layout = xkb; }
        layouts.execute(this::applyLayout);
    }

    @Override public void close() {
        link.close();
        layouts.shutdownNow();
    }

    private void put(char kind, String text) {
        boolean ask;
        synchronized (this) {
            ask = unconfirmed;
            unconfirmed = false;
        }
        keys.after(() -> {
            if (ask) confirm();
            send(kind, text);
        });
    }

    // ================= GuestInput 의 일을 하는 스레드 =================
    /** 앞의 누름이 KWin 을 지났는지 묻는다. 답은 글자를 보낼 때 기다린다: 이어지는 키끼리는 기다릴 것이 없다 */
    private void confirm() {
        synchronized (this) {
            owed++;
            confirming = true;
        }
        if (!say("C\n")) forget();
    }

    /** 뒤의 키가 앞지르면 안 되는 것은 KWin 이 처리했다는 답이 올 때까지 막힌다 */
    private void send(char kind, String text) {
        settle();
        // 조합하던 것을 지웠으면 그것도 기다린다: KWin 이 아직 쥐고 있을 때 키가 닿으면 지운 글자를 확정한다
        boolean erased = kind == 'P' && text.isEmpty() && composing, wait = kind == 'C' || erased;
        composing = kind == 'P' && !text.isEmpty();
        if (wait) synchronized (this) { owed++; }
        if (!say(kind + text.replace('\n', ' ') + (erased ? "\nC\n" : "\n"))) forget();
        else if (wait) settle();
    }

    private boolean say(String lines) { return link.write(out -> out.write(lines.getBytes(StandardCharsets.UTF_8))); }

    /** 답할 데몬이 없다 */
    private synchronized void forget() {
        owed = 0;
        confirming = false;
        notifyAll();
    }

    /** 물은 것의 답이 다 오고, 그것이 누름을 물은 것이면 프로그램이 그 키를 처리할 틈까지 기다린다 */
    private void settle() {
        long until = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(stuckMs);
        synchronized (this) {
            try {
                for (long left; owed > 0 && (left = until - System.nanoTime()) > 0; ) TimeUnit.NANOSECONDS.timedWait(this, left);
                for (long left; owed == 0 && (left = go - System.nanoTime()) > 0; ) TimeUnit.NANOSECONDS.timedWait(this, left);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            if (owed == 0) return;
        }
        Log.w(DesktopCodes.TAG, "입력기가 " + stuckMs + "ms 동안 답하지 않아 이음을 버리고 다시 붙음");
        link.drop();
        forget();
    }

    // ================= 입력기가 하는 말 =================
    @Override public void talk(InputStream in) throws IOException {
        if (!link.write(out -> out.write("W\n".getBytes(StandardCharsets.UTF_8)))) return;
        while (true) {
            String line = SessionLink.line(in);
            if (line.equals("k")) answered();
            else if (line.startsWith("a")) {
                synchronized (this) { field = line.length() > 1; }
                mark(FIELD, line.substring(1));
            }
            else if (line.startsWith("m")) mark(MENU, line.substring(1));
            else throw new IOException("not the input method: " + line.length() + " bytes");
        }
    }

    @Override public void lost() {
        forget();
        synchronized (this) { field = false; }
        mark(FIELD, "");
        mark(MENU, "");
    }

    private synchronized void answered() {
        if (owed > 0) owed--;
        if (owed == 0 && confirming) {
            confirming = false;
            go = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(GAP_MS);
        }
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
