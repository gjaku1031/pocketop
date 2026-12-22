package io.github.gjaku1031.pocketop;

import android.os.Handler;
import android.os.Looper;

import io.github.gjaku1031.pocketop.guest.GuestInstall;
import io.github.gjaku1031.pocketop.session.Session;

/**
 * Windows 프로그램 준비({@link GuestInstall.Job#WINE_FINISH})와 KWin 바꾸기({@link GuestInstall.Job#KWIN}) 동안 데스크톱을 내린 채 두는 조립.
 * 백업·우분투 갱신이 쓰는 모니터 앱 module 의 hold·release 를 그대로 쓴다: 모니터에는 그 일의 안내, 데스크톱 타일·명령 {@code desktop open}·
 * 모니터를 꽂을 때의 자동 열기는 끝날 때까지 기다린다. 제 까닭 하나만 걸고 푼다: 그 사이 다른 주인(우분투 갱신 등)이 건 까닭은 그 주인이 푼다.
 * 세션이 아직 없으면(화면 없이 뜬 앱) 세션이 생길 때 건다. 모두 메인 스레드에서 한다
 */
final class DesktopGateOnScreen implements GuestInstall.DesktopGate {
    private final Handler main = new Handler(Looper.getMainLooper());
    private final android.content.Context app;
    /** 붙잡아 달라고 한 일들 (풀 때까지). 저마다 제 까닭을 걸고 풀어, 한 일이 끝나도 다른 일의 것은 남는다 */
    private final java.util.Set<GuestInstall.Job> closed = java.util.EnumSet.noneOf(GuestInstall.Job.class);
    /** 세션이 생기기를 기다리고 있다 */
    private boolean waiting;
    /** 미룬 마무리를 묻게 해 둔 세션 */
    private Session hooked;
    /** 미뤄 달라는 말을 받았다 */
    private boolean deferred;

    @android.annotation.SuppressLint("StaticFieldLeak")   // 쥐고 있는 것은 앱 Context 다
    private static DesktopGateOnScreen instance;

    /**
     * @param c 아무 Context (앱 Context 를 쥔다)
     * @return 이 프로세스의 하나 (PocketopApp 이 처음 만들어 {@link GuestInstall#desktopGate} 에 단다)
     */
    static synchronized DesktopGateOnScreen get(android.content.Context c) {
        if (instance == null) instance = new DesktopGateOnScreen(c.getApplicationContext());
        return instance;
    }

    private DesktopGateOnScreen(android.content.Context app) { this.app = app; }

    @Override public void close(GuestInstall.Job why) {
        onMain(() -> {
            closed.add(why);
            bind();
        });
    }

    @Override public void open(GuestInstall.Job why) {
        onMain(() -> {
            if (!closed.remove(why)) return;
            Session s = Session.ifMade();
            if (s != null) s.apps().release(notice(why));   // 제 까닭만 뺀다
        });
    }

    private static int notice(GuestInstall.Job why) {
        return why == GuestInstall.Job.KWIN ? R.string.notice_kwin_updating : R.string.notice_wine_preparing;
    }

    private static int hint(GuestInstall.Job why) {
        return why == GuestInstall.Job.KWIN ? R.string.notice_kwin_updating_hint : R.string.notice_wine_preparing_hint;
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
        for (GuestInstall.Job why : closed) s.apps().hold(notice(why), hint(why));
    }

    private void onMain(Runnable r) {
        if (Looper.myLooper() == Looper.getMainLooper()) r.run();
        else main.post(r);
    }
}
