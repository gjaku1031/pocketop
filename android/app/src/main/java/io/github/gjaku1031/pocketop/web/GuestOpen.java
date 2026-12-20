package io.github.gjaku1031.pocketop.web;

import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * 폰 게스트가 연 주소를 받는 곳 (스펙 17): abstract 소켓 {@code @pocketop-open}.
 * 게스트의 BROWSER(= /usr/local/bin/pocketop-open, 원본 guest/assets/linux/pocketop-open)가 xdg-open·BROWSER 로 연 주소를 한 줄 보내고
 * 답 한 줄을 받는다. abstract 소켓은 폰의 다른 앱도 붙을 수 있어 Pocketop 과 같은 uid(= 게스트 프로세스)만 받는다.
 * 받은 주소는 메인 스레드에서 {@link Opener} 로 넘긴다 (모니터의 게스트 브라우저 새 탭). 열 수 있는 주소인지는 그쪽이 본다.
 */
public final class GuestOpen {
    static final String TAG = "PocketopWeb";
    /** abstract 이름 (게스트에서는 "\0pocketop-open") */
    public static final String SOCKET = "pocketop-open";
    /** 한 요청의 상한: 주소 한 줄 */
    static final int MAX = 8192;

    /** 받은 주소를 여는 쪽 ({@link BrowserOpen#open}). 메인 스레드에서 불린다. */
    public interface Opener {
        /**
         * 주소를 폰의 브라우저로 연다.
         *
         * @param url 게스트가 보낸 주소 한 줄 ({@value #MAX} 자 이하)
         */
        void open(String url);
    }

    private final Opener opener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private Thread thread;

    /**
     * 소켓 받기를 만든다. 듣기는 {@link #start} 부터다.
     *
     * @param opener 받은 주소를 넘길 곳 (메인 스레드에서 부른다)
     */
    public GuestOpen(Opener opener) { this.opener = opener; }

    /** abstract 소켓 {@value #SOCKET} 을 열고 듣는 스레드를 띄운다. 두 번째부터는 아무것도 하지 않는다. */
    public void start() {
        if (thread != null) return;
        thread = new Thread(this::serve, "pocketop-open");
        thread.setDaemon(true);
        thread.start();
    }

    private void serve() {
        LocalServerSocket server;
        try {
            server = new LocalServerSocket(SOCKET);
        } catch (IOException e) {
            Log.w(TAG, "@" + SOCKET + " 소켓을 열지 못함: 게스트가 연 주소를 받지 못한다", e);
            return;
        }
        Log.i(TAG, "@" + SOCKET + " 소켓 열림 (폰 게스트의 xdg-open·BROWSER)");
        while (true) {
            LocalSocket s;
            try {
                s = server.accept();
            } catch (IOException e) {
                // 받기가 계속 실패하면(소켓이 망가짐 등) 바로 다시 돌지 않게 잠깐 쉰다: 로그와 CPU 가 넘치지 않게
                Log.w(TAG, "@" + SOCKET + " 받기 실패: 1초 쉼", e);
                try { Thread.sleep(1000); } catch (InterruptedException ie) { return; }
                continue;
            }
            try (LocalSocket c = s) {
                // 답은 게스트의 pocketop-open 이 터미널에 찍는다: 터미널 글은 영어만 (결정 128)
                Texts.inTerminal(() -> { handle(c); return null; });
            } catch (IOException e) {
                Log.w(TAG, "@" + SOCKET + " 요청 실패", e);
            }
        }
    }

    /** 한 요청: 같은 uid 인지 보고, 주소 한 줄을 읽고, 답 한 줄 */
    private void handle(LocalSocket s) throws IOException {
        int uid = s.getPeerCredentials().getUid();
        OutputStream out = s.getOutputStream();
        if (uid != android.os.Process.myUid()) {
            Log.w(TAG, "@" + SOCKET + " 다른 앱(uid " + uid + ")의 요청을 거절");
            answer(out, Texts.get(R.string.web_denied));
            return;
        }
        s.setSoTimeout(3000);
        String url = readLine(s.getInputStream());
        if (url == null) {
            Log.w(TAG, "@" + SOCKET + " 요청이 " + MAX + " 바이트를 넘어 거절");
            answer(out, Texts.get(R.string.web_too_long, MAX));
            return;
        }
        if (url.isEmpty()) { answer(out, Texts.get(R.string.web_no_address)); return; }
        // 열 수 없는 주소(file:// 등)는 답에서 바로 실패로: pocketop-open 이 0 이 아닌 값으로 끝나 부른 프로그램이 안다
        if (!WebUrls.allowed(url)) {
            Log.i(TAG, "게스트가 연 주소를 거절 (브라우저에 열 수 없음): " + WebUrls.forLog(url));
            answer(out, Texts.get(R.string.web_only_http));
            return;
        }
        Log.i(TAG, "게스트가 연 주소 " + WebUrls.forLog(url));
        main.post(() -> opener.open(url));
        answer(out, OK);
    }

    /** 성공 답 (pocketop-open 이 이 글과 같을 때만 0 으로 끝난다) */
    @NotShown("게스트의 pocketop-open 이 견주는 값")
    static final String OK = "Pocketop 에 보냄";

    private static void answer(OutputStream out, String line) throws IOException {
        out.write((line + "\n").getBytes(StandardCharsets.UTF_8));
    }

    /** 줄 끝(또는 연결 끝)까지. 너무 길면 null */
    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int c;
        while ((c = in.read()) >= 0 && c != '\n') {
            b.write(c);
            if (b.size() > MAX) return null;
        }
        return b.toString("UTF-8").trim();
    }
}
