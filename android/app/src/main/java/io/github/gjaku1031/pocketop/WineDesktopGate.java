package io.github.gjaku1031.pocketop;

import android.os.Handler;
import android.os.Looper;

import io.github.gjaku1031.pocketop.guest.GuestInstall;
import io.github.gjaku1031.pocketop.session.Session;

/**
 * Windows 프로그램 준비({@link GuestInstall.Job#WINE_FINISH}) 동안 데스크톱을 내린 채 두는 조립 (사용자 S24U 시험 12-20).
 * 백업·우분투 갱신이 쓰는 모니터 앱 module 의 hold·release 를 그대로 쓴다: 모니터에는 'Windows 프로그램 준비 중' 안내, 데스크톱 타일·명령 {@code desktop open}·
 * 모니터를 꽂을 때의 자동 열기는 끝날 때까지 기다린다. 제 까닭 하나만 걸고 푼다: 그 사이 다른 주인(우분투 갱신 등)이 건 까닭은 그 주인이 푼다.
 * 세션이 아직 없으면(화면 없이 뜬 앱) 세션이 생길 때 건다. 모두 메인 스레드에서 한다
 */
final class WineDesktopGate implements GuestInstall.DesktopGate {
    private static final int WHY = R.string.notice_wine_preparing, HINT = R.string.notice_wine_preparing_hint;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final android.content.Context app;
    /** 붙잡아 달라는 말을 받았다 (풀 때까지) */
    private boolean closed;
    /** 세션이 생기기를 기다리고 있다 */
    private boolean waiting;
    /** 미룬 마무리를 묻게 해 둔 세션 */
    private Session hooked;
    /** 미뤄 달라는 말을 받았다 */
    private boolean deferred;

    @android.annotation.SuppressLint("StaticFieldLeak")   // 쥐고 있는 것은 앱 Context 다
    private static WineDesktopGate instance;

    /**
     * @param c 아무 Context (앱 Context 를 쥔다)
     * @return 이 프로세스의 하나 (PocketopApp 이 처음 만들어 {@link GuestInstall#desktopGate} 에 단다)
     */
    static synchronized WineDesktopGate get(android.content.Context c) {
        if (instance == null) instance = new WineDesktopGate(c.getApplicationContext());
        return instance;
    }

    private WineDesktopGate(android.content.Context app) { this.app = app; }

    @Override public void close() {
        onMain(() -> {
            closed = true;
            bind();
        });
    }

    @Override public void open() {
        onMain(() -> {
            if (!closed) return;
            closed = false;
            Session s = Session.ifMade();
            if (s != null) s.apps().release(WHY);   // 제 까닭만 뺀다
        });
    }

    @Override public void deferToDesktop() {
        onMain(() -> {
            deferred = true;
            bind();
        });
    }

    /** 세션에 건다. 세션이 아직 없으면 생길 때 */
    private void bind() {
        Session s = Session.ifMade();
        if (s == null) {
            if (!waiting) {
                waiting = true;
                Session.whenMade(made -> {
                    waiting = false;
                    bind();
                });
            }
            return;
        }
        if (deferred && hooked != s) {
            s.apps().beforeDesktop(GuestInstall.get(app)::beforeDesktop);
            hooked = s;
        }
        if (closed) s.apps().hold(WHY, HINT);
    }

    private void onMain(Runnable r) {
        if (Looper.myLooper() == Looper.getMainLooper()) r.run();
        else main.post(r);
    }
}
