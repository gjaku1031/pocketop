package io.github.gjaku1031.pocketop.herdr;

import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

/**
 * 게스트 herdr 의 알림을 받는 곳 (#412): abstract 소켓 {@code @pocketop-alert}.
 * 게스트 {@code pocketop-herdr} 가 herdr TUI 를 pty 거르개(원본 guest/assets/linux/pocketop-herdr-pty)로 감싸, herdr 가 바깥 터미널에 낸
 * 알림(OSC 9·99)을 빼내 여기로 한 줄씩 보낸다: "&lt;머신&gt;\t&lt;제목&gt;\t&lt;본문&gt;" (OSC 9 는 제목이 비어 있다).
 * 머신은 그 herdr 가 붙은 머신이고 로컬 세션이면 비어 있다: 세션이 그 머신에서 패인을 찾는다 (#412 리뷰: 마지막으로 붙은 머신이 아닐 수 있다).
 * 바깥이 폰 터미널·데스크탑 터미널 어느 것이든 같은 길이다 (ADR-0031 결정 6).
 * abstract 소켓은 폰의 다른 앱도 붙을 수 있어 Pocketop 과 같은 uid(= 게스트 프로세스)만 받는다 ({@code @pocketop-open} 과 같은 방식).
 * 거꾸로 다른 앱이 이름을 먼저 열 수도 있다: 거르개는 상대 uid 를 보고 보내지 않고, 여기서는 열기를 다시 해 본다 (#412 리뷰).
 * 열기·받기가 실패하면 소켓을 닫고 {@link #retryAfter} 뒤 다시 연다 (그동안 알림은 거르개가 게스트 ~/.cache/pocketop/herdr-alerts.log 에).
 * 확장 ssh 는 이 길을 쓰지 않고 {@code pocketop-ext notify} 로 알린다 (ADR-0063). 앱이 머신 붙기를 준비해 주던 우분투에만 남은 길이고 #187 에서 지운다.
 * 받은 알림은 메인 스레드에서 {@link Listener}(세션의 herdrNotification)에 넘긴다. 세션이 프로세스에 한 번 연다 (PocketopService).
 */
public final class GuestAlerts {
    static final String TAG = "PocketopHerdr";
    /** abstract 이름 (게스트에서는 "\0pocketop-alert") */
    public static final String SOCKET = "pocketop-alert";
    /** 한 줄의 상한 (거르개의 MAX_ALERT 와 같다) */
    static final int MAX = 8192;
    /** 한 연결에서 줄을 기다리는 상한: 거르개는 붙자마자 한 줄을 다 보낸다. 멈춘 상대가 받는 스레드를 붙잡지 않게 */
    private static final int READ_TIMEOUT_MS = 3000;
    /** 다시 열기까지: 처음 1초, 실패가 이어지면 두 배씩 1분까지 (다른 앱이 이름을 쥐고 있으면 놓을 때까지 1분마다) */
    static final long RETRY_FIRST_MS = 1_000, RETRY_MAX_MS = 60_000;
    /** 머신 이름 (connect/HerdrTarget·pocketop-herdr 와 같은 꼴) */
    private static final Pattern MACHINE = Pattern.compile("[A-Za-z0-9_][A-Za-z0-9_.-]*");

    /** 받은 알림 하나 */
    public interface Listener {
        /** @param machine 그 herdr 가 붙은 머신, 로컬 세션이면 "". 메인 스레드에서 불린다 */
        void onAlert(String machine, String title, String body);
    }

    private final Listener got;
    private final Handler main = new Handler(Looper.getMainLooper());
    private Thread thread;

    public GuestAlerts(Listener got) { this.got = got; }

    public void start() {
        if (thread != null) return;
        thread = new Thread(this::serve, "pocketop-alert");
        thread.setDaemon(true);
        thread.start();
    }

    private void serve() {
        int failures = 0;
        while (true) {
            try (LocalServerSocket server = new LocalServerSocket(SOCKET)) {
                Log.i(TAG, "@" + SOCKET + " 소켓 열림 (게스트 herdr 알림)");
                while (true) {
                    LocalSocket s = server.accept();   // 깨지면 IOException: 소켓을 닫고 다시 연다
                    failures = 0;
                    try (LocalSocket c = s) {
                        handle(c);
                    } catch (IOException e) {
                        Log.w(TAG, "@" + SOCKET + " 요청 실패", e);
                    }
                }
            } catch (IOException e) {
                failures++;
                Log.w(TAG, "@" + SOCKET + " 소켓을 열지 못했거나 받기가 깨짐 (" + failures + "번째): "
                        + retryAfter(failures) / 1000 + "초 뒤 다시 엶", e);
            }
            try { Thread.sleep(retryAfter(failures)); } catch (InterruptedException ie) { return; }
        }
    }

    /** 잇단 실패 n 번(1부터) 뒤 다시 열기까지 ms: {@link #RETRY_FIRST_MS} 에서 두 배씩, {@link #RETRY_MAX_MS} 까지 */
    static long retryAfter(int failures) {
        int doublings = Math.min(Math.max(failures, 1) - 1, 16);
        return Math.min(RETRY_FIRST_MS << doublings, RETRY_MAX_MS);
    }

    @NotShown("게스트의 pocketop-herdr-pty 는 답의 글을 보지 않는다")
    private void handle(LocalSocket s) throws IOException {
        int uid = s.getPeerCredentials().getUid();
        OutputStream out = s.getOutputStream();
        if (uid != android.os.Process.myUid()) {
            Log.w(TAG, "@" + SOCKET + " 다른 앱(uid " + uid + ")의 알림을 거절");
            out.write("거절\n".getBytes(StandardCharsets.UTF_8));
            return;
        }
        s.setSoTimeout(READ_TIMEOUT_MS);
        String[] a = parse(readLine(s.getInputStream()));
        if (a == null) { out.write("틀린 줄\n".getBytes(StandardCharsets.UTF_8)); return; }
        // 받은 때를 남긴다: 머신의 report-agent → 폰 알림 시간을 잴 때 이 줄과 PocketopSession 'herdr 알림:' 줄을 견준다
        Log.i(TAG, "게스트 herdr 알림 받음 (" + (a[0].isEmpty() ? "로컬" : a[0]) + "): " + a[1] + (a[2].isEmpty() ? "" : " — " + a[2]));
        main.post(() -> got.onAlert(a[0], a[1], a[2]));
        out.write("받음\n".getBytes(StandardCharsets.UTF_8));
    }

    /**
     * 한 줄 "머신\t제목\t본문" → {머신, 제목, 본문}. 탭이 둘보다 적거나, 머신 꼴이 틀렸거나, 제목·본문이 모두 비었거나,
     * 너무 길면(null 줄) null. 본문에 탭이 더 있으면 빈칸으로
     */
    static String[] parse(String line) {
        if (line == null) return null;
        String[] f = line.replace("\r", "").replace("\n", "").split("\t", 3);
        if (f.length < 3) return null;
        String machine = f[0].trim(), title = f[1].trim(), body = f[2].replace('\t', ' ').trim();
        if (!machine.isEmpty() && !MACHINE.matcher(machine).matches()) return null;
        if (title.isEmpty() && body.isEmpty()) return null;
        return new String[]{machine, title, body};
    }

    /** 줄 끝(또는 연결 끝)까지. {@link #MAX} 바이트를 넘으면 null */
    static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int c;
        while ((c = in.read()) >= 0 && c != '\n') {
            b.write(c);
            if (b.size() > MAX) return null;
        }
        return b.toString("UTF-8");
    }
}
