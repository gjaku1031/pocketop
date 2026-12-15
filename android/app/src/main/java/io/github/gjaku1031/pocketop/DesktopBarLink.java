package io.github.gjaku1031.pocketop;

import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import io.github.gjaku1031.pocketop.guest.LinuxRuntime;
import io.github.gjaku1031.pocketop.ui.DesktopBar;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;

/**
 * 데스크탑 위 막대의 창이 열리고 닫힌 것을 받는 곳 (#421 B4·B5): 유닉스 소켓 {@code files/.wayland-rt/pocketop-bar.sock} = 게스트
 * {@code /run/pocketop/pocketop-bar.sock}. 폴더가 앱 전용이라 Pocketop 의 uid 만 붙고, 붙은 쪽 uid 를 한 번 더 본다 (McpSocket 과 같은 길).
 * 게스트 {@code pocketop-bar-say} 가 줄을 보낸다 (줄마다 "ok" 로 답한다):
 * <ul>
 * <li>{@code open <connect|machine|usage>}: 창을 연 위젯이 띄운 pocketop-bar-say 가 연결을 쥔 채 5초마다 보낸다 ('살아 있음').
 *     그 연결이 창의 주인이다. 주인이 바뀌거나(다른 창) 닫히면 Pocketop 이 옛 연결을 끊어 그 프로세스가 끝난다.</li>
 * <li>{@code open <확장의 위젯 id>}: 확장의 칩이 연 창 (#144). 값은 확장이 적은 간격대로 온다.</li>
 * <li>{@code press <확장의 위젯 id>}: 창이 없는 확장의 칩을 눌렀다 (짧은 연결).</li>
 * <li>{@code desk seen|covered}: 바탕 위 위젯이 보이기 시작했거나 창에 다 가려졌다 (#160, 짧은 연결).</li>
 * <li>{@code close}: 닫힘 (짧은 연결).</li>
 * </ul>
 * 주인 연결이 끊기거나 {@value #LEASE_MS}ms 동안 소식이 없으면 닫힌 것으로 본다 (plasmashell 이 죽어도 빠른 갱신이 남지 않게).
 * 연결마다 스레드 하나라 한 연결이 늦어도 다른 연결을 막지 않는다 (동시에 {@value #MAX_CONN} 개까지).
 * 열린 동안은 {@value #TICK_MS}ms 마다 지금 열린 창을 다시 넘긴다: 값 파일을 새로 쓰고, 화면(Activity)이 다시 만들어진 뒤에도 빠른 갱신이 다시 켜진다.
 * 받은 것은 메인 스레드에서 넘긴다.
 */
final class DesktopBarLink {
    static final String TAG = "PocketopDesktopBar";
    /** 이만큼 소식이 없으면 닫힌 것 (위젯은 5초마다 알린다) */
    static final long LEASE_MS = 15_000;
    /** 창이 열린 동안 다시 넘기는 박자 */
    static final long TICK_MS = 2_000;
    /** 동시에 받는 연결 수 (열린 창 하나 + 닫힘·늦은 것 몇) */
    static final int MAX_CONN = 8;
    private static final int MAX = 256;

    /** 메인 스레드: 열린 창 (connect·machine·usage 나 확장의 위젯 id, 닫히면 null). 바뀔 때와 열린 동안 박자마다 */
    private final Consumer<String> panel;
    /** 메인 스레드: 눌린 확장의 위젯 */
    private final Consumer<String> pressed;
    /** 메인 스레드: 바탕 위 위젯이 보인다(true)·가려졌다 */
    private final Consumer<Boolean> desk;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final java.util.concurrent.atomic.AtomicInteger conns = new java.util.concurrent.atomic.AtomicInteger();
    private Thread thread;
    /** 묶은 소켓 (닫히면 듣는 소켓도 닫혀 쥐고 있는다) */
    private LocalSocket bound;
    /** 메인 스레드 전용: 열린 창, 그 주인 연결, 마지막 소식 */
    private String open;
    private LocalSocket owner;
    private long heardAt;

    DesktopBarLink(Consumer<String> panel, Consumer<String> pressed, Consumer<Boolean> desk) {
        this.desk = desk;
        this.panel = panel;
        this.pressed = pressed;
    }

    synchronized void start() {
        if (thread != null || LinuxRuntime.context() == null) return;
        thread = new Thread(this::serve, "pocketop-bar-sock");
        thread.setDaemon(true);
        thread.start();
    }

    /** 디버그 (gui desktop-bar): 열린 창 */
    String open() { return open; }

    private void serve() {
        File path = LinuxRuntime.guestRun(DesktopBar.SOCKET);
        LocalServerSocket listen;
        try {
            File dir = path.getParentFile();
            if (dir != null) dir.mkdirs();
            if (path.exists() && !path.delete()) throw new IOException("옛 소켓 파일을 지우지 못함");
            LocalSocket s = bound = new LocalSocket(LocalSocket.SOCKET_STREAM);
            s.bind(new LocalSocketAddress(path.getPath(), LocalSocketAddress.Namespace.FILESYSTEM));
            listen = new LocalServerSocket(s.getFileDescriptor());
        } catch (IOException e) {
            Log.w(TAG, path + " 소켓을 열지 못함: 데스크탑 위 막대의 창이 빨리 갱신되지 않는다", e);
            return;
        }
        Log.i(TAG, path + " 열림 (게스트의 /run/pocketop/" + DesktopBar.SOCKET + ")");
        while (true) {
            LocalSocket c;
            try {
                c = listen.accept();
            } catch (IOException e) {
                Log.w(TAG, "받기 실패: 1초 쉼", e);
                try { Thread.sleep(1000); } catch (InterruptedException ie) { return; }
                continue;
            }
            if (conns.incrementAndGet() > MAX_CONN) {
                conns.decrementAndGet();
                Log.w(TAG, "연결이 너무 많음: 끊음");
                closeQuietly(c);
                continue;
            }
            Thread t = new Thread(() -> { try { talk(c); } finally { conns.decrementAndGet(); } }, "pocketop-bar-conn");
            t.setDaemon(true);
            t.start();
        }
    }

    /** 연결 하나: uid 를 보고 줄마다 메인 스레드로 넘긴다. 끝나면(끊김·시간 넘김) 그 연결이 주인이었으면 닫힘 */
    private void talk(LocalSocket c) {
        try {
            int uid = c.getPeerCredentials().getUid();
            if (uid != android.os.Process.myUid()) { Log.w(TAG, "다른 uid(" + uid + ")의 연결을 끊음"); return; }
            c.setSoTimeout((int) LEASE_MS);
            InputStream in = c.getInputStream();
            String line;
            while ((line = readLine(in)) != null) {
                String l = line;
                main.post(() -> heard(l, c));
                c.getOutputStream().write("ok\n".getBytes(StandardCharsets.UTF_8));
            }
        } catch (IOException e) {
            // 끊김·시간 넘김: 아래에서 정리
        } finally {
            closeQuietly(c);
            main.post(() -> gone(c));
        }
    }

    /** 메인 스레드: 받은 한 줄 */
    private void heard(String line, LocalSocket from) {
        String want = null;
        if (line.startsWith("press ")) { pressed.accept(line.substring(6).trim()); return; }
        if (line.equals("desk seen") || line.equals("desk covered")) { desk.accept(line.endsWith("seen")); return; }
        if (line.startsWith("open ")) {
            want = line.substring(5).trim();
            // 연결 창은 보기만 한다 (#412 ②): 여는 것만 받고, 머신 고르기 같은 말은 없다
            if (!want.equals("connect") && !want.equals("machine") && !want.equals("usage") && want.indexOf('/') < 0) { Log.w(TAG, "모르는 창: " + want); return; }
        } else if (!line.equals("close")) { Log.w(TAG, "모르는 말: " + line); return; }
        heardAt = SystemClock.elapsedRealtime();
        if (want != null && from == owner && want.equals(open)) return;   // 살아 있음
        set(want, want == null ? null : from);   // 새 주인 (옛 주인은 끊는다) 또는 닫힘
    }

    /** 메인 스레드: 연결이 끝남 */
    private void gone(LocalSocket c) {
        if (c != owner) return;
        Log.i(TAG, "데스크탑 위 막대 창: 연결 끊김 — 닫힌 것으로 (" + open + ")");
        set(null, null);
    }

    private void set(String want, LocalSocket from) {
        if (owner != null && owner != from) closeQuietly(owner);   // 옛 주인(pocketop-bar-say open)을 끝낸다
        owner = from;
        if (want == null ? open == null : want.equals(open)) return;
        Log.i(TAG, "데스크탑 위 막대 창: " + (want == null ? "닫힘 (" + open + ")" : "열림 " + want));
        open = want;
        main.removeCallbacks(beat);
        panel.accept(want);
        if (want != null) main.postDelayed(beat, TICK_MS);
    }

    /** 열린 동안: 박자마다 지금 창을 다시 넘기고, 소식이 끊겼으면 닫는다 */
    private final Runnable beat = new Runnable() {
        @Override public void run() {
            if (open == null) return;
            if (SystemClock.elapsedRealtime() - heardAt > LEASE_MS) {
                Log.i(TAG, "데스크탑 위 막대 창: " + LEASE_MS + "ms 소식 없음 — 닫힌 것으로 (" + open + ")");
                set(null, null);
                return;
            }
            panel.accept(open);
            main.postDelayed(this, TICK_MS);
        }
    };

    private static void closeQuietly(LocalSocket c) {
        try { c.shutdownInput(); } catch (IOException | RuntimeException ignored) { }
        try { c.close(); } catch (IOException ignored) { }
    }

    /** 줄 끝까지. 연결 끝이거나 너무 길면 null */
    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int c;
        while ((c = in.read()) >= 0 && c != '\n') {
            b.write(c);
            if (b.size() > MAX) return null;
        }
        if (c < 0 && b.size() == 0) return null;
        return b.toString("UTF-8").trim();
    }
}
