package io.github.gjaku1031.pocketop.web;

import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.text.Texts;

/**
 * 주소를 게스트 데스크탑의 기본 브라우저(KDE 의 기본 앱 설정) 새 탭에 연다 (ADR-0031 결정 4): 폰 게스트의 xdg-open·BROWSER({@code @pocketop-open}, 터미널 링크 Ctrl+클릭 포함).
 * 모니터를 데스크탑으로 바꾼다. 문라이트를 보는 중이면 그 화면은 두고(키가 PC 로 가서 돌아올 길이 다르다) 탭만 열고 폰에 알린다.
 * <p>
 * 화면 쪽 일은 좁은 {@link Port} 하나로 한다: 화면(Activity)이 붙은 동안만 port 가 있다 ({@link #attach}·{@link #detach}).
 * 붙은 화면이 없으면 주소를 버리고 로그에 남긴다 (모니터·컴포지터에 닿는 길이 화면에 있다). 순수 판정이다 (BrowserOpenTest). 메인 스레드 전용.
 */
public final class BrowserOpen {
    static final String TAG = GuestOpen.TAG;

    /** 화면 쪽 일 (운영: PocketopActivity) */
    public interface Port {
        /**
         * 모니터에 문라이트가 앞인가
         *
         * @return 문라이트가 앞이면 참
         */
        boolean moonlightShown();
        /**
         * 기본 브라우저 새 탭에 연다 (데스크탑·브라우저가 아직이면 뜬 뒤에, GuiClient)
         *
         * @param url {@link WebUrls#allowed} 를 지난 주소
         */
        void showBrowser(String url);
        /** 모니터 앱을 데스크탑으로 */
        void showDesktop();
        /**
         * 폰 머리줄 잠깐 알림 한 줄 (종류: 안내·실패)
         *
         * @param kind 안내 또는 실패
         * @param text 보일 글 (주소는 {@link WebUrls#forLog} 나 {@link WebUrls#host} 로 줄인 것)
         */
        void notice(Notice kind, String text);
    }

    /** 폰에 알리는 글의 종류: 연 것 = 안내(회색), 열 수 없음 = 실패(주황) */
    public enum Notice { OPENED, FAILED }

    /** {@link #open} 의 답 */
    @NotShown("디버그 web open 과 로그")
    private static final String OPENED = "브라우저에 엶", OPENED_BEHIND = "브라우저에 엶 (문라이트 중: 탭만)", REFUSED = "열 수 없는 주소",
            NO_SCREEN = "Pocketop 화면이 없어 열지 못함";

    private Port port;

    /**
     * 화면이 붙었다: 그 뒤로 여는 주소는 이 화면으로
     *
     * @param p 붙은 화면의 Port
     */
    public void attach(Port p) { port = p; }

    /**
     * 주소를 받을 화면이 붙어 있는지.
     *
     * @return 붙어 있으면 참 (없으면 {@link #open} 이 주소를 버린다)
     */
    public boolean attached() { return port != null; }

    /**
     * 화면이 떨어졌다. 다른 화면이 먼저 붙었으면 아무것도 안 한다 (새 Activity 의 onCreate 가 옛 onDestroy 보다 먼저 올 수 있다)
     *
     * @param p 떨어진 화면의 Port (지금 붙은 것이 아니면 무시한다)
     */
    public void detach(Port p) { if (port == p) port = null; }

    /**
     * 주소 하나를 연다. 한 줄 답 (디버그 web open 과 로그)
     *
     * @param url 게스트가 넘긴 주소 (믿지 않는다: http·https 가 아니면 열지 않는다)
     * @return 한 줄 답 (디버그 web open 과 로그)
     */
    public String open(String url) {
        Port p = port;
        if (!WebUrls.allowed(url)) {
            Log.i(TAG, "브라우저에 열 수 없는 주소: " + WebUrls.forLog(url));
            if (p != null) p.notice(Notice.FAILED, Texts.get(R.string.web_refused, WebUrls.forLog(url)));
            return REFUSED;
        }
        if (p == null) {
            Log.i(TAG, "브라우저에 열지 못함 (Pocketop 화면이 없음): " + WebUrls.forLog(url));
            return NO_SCREEN;
        }
        Log.i(TAG, "브라우저에 엶: " + WebUrls.forLog(url));
        if (p.moonlightShown()) {
            p.showBrowser(url);
            p.notice(Notice.OPENED, Texts.get(R.string.web_opened_behind, WebUrls.host(url)));
            return OPENED_BEHIND;
        }
        p.showBrowser(url);
        p.showDesktop();
        return OPENED;
    }

    /**
     * 디버그 명령 {@code web} (docs/DEBUGGING.md): open &lt;주소&gt; = 게스트가 연 것과 같은 길. 한 줄 답
     *
     * @param c {@code web} 뒤의 글 (null 이면 빈 글로)
     * @return 한 줄 답
     */
    @NotShown("디버그 답")
    public String debug(String c) {
        String t = c == null ? "" : c.trim();
        if (t.startsWith("open ")) return open(t.substring(5).trim());
        return "모르는 명령: " + t + " (open <주소>)";
    }
}
