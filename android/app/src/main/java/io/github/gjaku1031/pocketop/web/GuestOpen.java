package io.github.gjaku1031.pocketop.web;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.guest.Guest;
import io.github.gjaku1031.pocketop.guest.GuestStream;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * 폰 게스트가 연 주소를 받는 곳 (스펙 17): {@link Guest#listen} 의 이름 {@code open}.
 * 게스트의 BROWSER(= /usr/local/bin/pocketop-open, 원본 guest/assets/linux/pocketop-open)가 xdg-open·BROWSER 로 연 주소를 한 줄 보내고
 * 답 한 줄을 받는다.
 * 받은 주소는 메인 스레드에서 {@link Opener} 로 넘긴다 (모니터의 게스트 브라우저 새 탭). 열 수 있는 주소인지는 그쪽이 본다.
 */
public final class GuestOpen {
    static final String TAG = "PocketopWeb";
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
    private boolean listening;

    /**
     * 소켓 받기를 만든다. 듣기는 {@link #start} 부터다.
     *
     * @param opener 받은 주소를 넘길 곳 (메인 스레드에서 부른다)
     */
    public GuestOpen(Opener opener) { this.opener = opener; }

    /** 게스트가 부르기를 듣는다. 두 번째부터는 아무것도 하지 않는다. */
    public void start() {
        if (listening) return;
        listening = true;
        // 답은 게스트의 pocketop-open 이 터미널에 찍는다: 터미널 글은 영어만 (결정 128)
        Guest.get().listen(TAG, "open", s -> Texts.inTerminal(() -> { handle(s); return null; }));
    }

    /** 한 요청: 주소 한 줄을 읽고, 답 한 줄 */
    private void handle(GuestStream s) throws IOException {
        OutputStream out = s.out();
        s.readTimeout(3000);
        String url = readLine(s.in());
        if (url == null) {
            Log.w(TAG, "요청이 " + MAX + " 바이트를 넘어 거절");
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
