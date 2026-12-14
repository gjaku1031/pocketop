package io.github.gjaku1031.pocketop.gui;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.util.Log;
import android.view.Surface;

import io.github.gjaku1031.pocketop.media.Mic;
import io.github.gjaku1031.pocketop.ui.GuestCursor;

/**
 * 메인 프로세스 쪽: GuiService(:wayland) 에 모니터 Surface 와 입력을 넘긴다.
 * 연결 전·끊긴 동안 무엇을 쥐고 무엇을 버리는지는 {@link GuiLink} 가 정한다 (F-14): 부르는 쪽은 연결을 확인하지 않는다.
 * 이 클래스는 bindService 와 Binder transact(Parcel) 만 한다. 거꾸로 컴포지터가 보내는 것은 게스트 커서 그림(#314, {@link #cursor}),
 * 데스크탑에서 복사한 글(#87, {@link #onGuestClipboard}), Chrome 앞으로 끝남(#355, {@link #chromeStarting})이다.
 * 붙어 있는 동안 메인 프로세스의 마이크 감시({@link Mic}, #420)를 켜 둔다.
 */
public class GuiClient implements GuiCommands {
    static final String TAG = "DeckGui";
    /** evdev 버튼 */
    public static final int BTN_LEFT = 0x110, BTN_RIGHT = 0x111, BTN_MIDDLE = 0x112;
    /** 마우스 옆 버튼: 뒤로·앞으로 (Chrome·Dolphin 이 그대로 뒤로/앞으로로 쓴다, #220) */
    public static final int BTN_SIDE = 0x113, BTN_EXTRA = 0x114;

    private final Context ctx;
    private final GuiLink<Surface> link = new GuiLink<>(this::bind);

    /** 컴포지터 프로세스가 죽었다 다시 연결될 때 (모니터 화면이 SurfaceView 를 새로 만들어야 함) */
    public Runnable onServiceRestarted;

    /** 게스트가 정한 커서 그림 (#314). 아직 모르면(데스크탑이 뜨는 중, 컴포지터와 끊김) null. 메인 스레드 */
    private GuestCursor cursor;
    /** {@link #cursor()} 가 바뀌었을 때 (메인 스레드) */
    public Runnable onCursor;
    /** 데스크탑에서 복사한 글과, 복사한 앱이 비밀로 표시했는지 (#87, #160, 메인 스레드). 없으면 버린다 */
    public java.util.function.BiConsumer<String, Boolean> onGuestClipboard;
    private final Handler main = new Handler(Looper.getMainLooper());

    /**
     * 컴포지터 프로세스가 게스트 커서 그림을 보내 오는 곳 (#314, {@code GuiService.sendGuestCursor}): 그림이 바뀔 때만 온다.
     * 연결마다 GuiService 에 넘긴다. 받는 것은 Binder 스레드라 메인 스레드로 옮긴다
     */
    private final Binder cursorWatcher = new Binder() {
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
            if (code == GuiService.T_GUEST_CLIPBOARD) {
                byte[] utf8 = data.createByteArray();
                if (utf8 == null) return true;
                String text = new String(utf8, java.nio.charset.StandardCharsets.UTF_8);
                boolean secret = data.readInt() != 0;
                main.post(() -> {
                    link.guestCopied(text);
                    if (onGuestClipboard != null) onGuestClipboard.accept(text, secret);
                });
                return true;
            }
            if (code == GuiService.T_CHROME_SHOWN) {
                boolean ok = data.readInt() != 0;
                main.post(() -> chromeShown(ok));
                return true;
            }
            if (code == GuiService.T_DESKTOP_STATE) {
                int st = data.readInt();
                main.post(() -> desktopState(st));
                return true;
            }
            if (code == GuiService.T_FRONT_SHOWN) {
                String run = data.readString();
                main.post(() -> { if (onFrontShown != null) onFrontShown.accept(run); });
                return true;
            }
            if (code != GuiService.T_GUEST_CURSOR) return false;
            int[] snap = data.createIntArray();
            GuestCursor g = snap == null ? null : GuestCursor.parse(snap, snap.length);
            main.post(() -> setCursor(g));
            return true;
        }
    };

    private final ServiceConnection conn = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName n, IBinder b) {
            Log.i(TAG, "서비스 연결" + (link.lost() ? " (다시)" : ""));
            BinderWire w = new BinderWire(b);
            // 앞 연결의 그림은 버린다: 새 컴포지터는 게스트가 정한 것이 있으면 곧(한 박자 안에) 보낸다
            setCursor(null);
            w.watchCursor(cursorWatcher);
            link.connected(w);
            // 데스크탑의 pulseaudio 가 뜨는 프로세스가 붙었다: 게스트 앱이 Deck 마이크를 쓰는지 지켜본다 (#420)
            Mic.of(ctx).start();
        }
        @Override public void onServiceDisconnected(ComponentName n) {
            link.disconnected();
            Log.w(TAG, "서비스 끊김");
            micGone();
            setCursor(null);   // 죽은 컴포지터의 그림을 쥐고 있지 않는다: 다시 뜬 데스크탑이 정할 때까지 Deck 화살표
            chromeUp = false;
            tellServices(false);
            starting();   // 컴포지터가 다시 붙으면 Surface 를 다시 받아 데스크탑을 띄운다
        }
    };

    /** 컴포지터 프로세스(게스트 pulseaudio)가 내려갔다: 마이크 감시를 멈추고 끈다 (#420) */
    private void micGone() { Mic.of(ctx).stop(); }

    /** 게스트가 정한 커서 그림 (#314). 모르면 null (Deck 화살표를 쓴다). 메인 스레드 */
    public GuestCursor cursor() { return cursor; }

    private void setCursor(GuestCursor g) {
        if (g == cursor) return;
        cursor = g;
        if (onCursor != null) onCursor.run();
    }

    /** Activity 필드에서 만들어도 되게: 앱 Context 는 쓸 때 꺼낸다 */
    public GuiClient(Context ctx) {
        this.ctx = ctx;
        link.onRestarted = () -> { if (onServiceRestarted != null) onServiceRestarted.run(); };
    }

    private Context app() { Context a = ctx.getApplicationContext(); return a != null ? a : ctx; }

    /** 컴포지터 프로세스를 미리 띄운다 (데스크탑을 고를 때). 보내는 일은 연결을 스스로 청하므로 꼭 부를 필요는 없다 */
    public void bind() {
        if (link.connected()) return;
        app().bindService(new Intent(ctx, GuiService.class), conn, Context.BIND_AUTO_CREATE | Context.BIND_IMPORTANT);
    }

    /**
     * @param wantedHz 이 모니터에 바라는 주사율 (SurfaceFlinger 에 요청, 모니터 시계의 출발점)
     * @param activeHz 모니터가 지금 도는 주사율 (게스트에 알림, F-26)
     */
    public void setSurface(Surface s, int w, int h, float wantedHz, float activeHz) {
        if (desktop.surface(now())) desktopChanged();   // 모니터 Surface 를 받으면 컴포지터가 데스크탑을 띄운다
        link.setSurface(s, w, h, wantedHz, activeHz);
    }

    // ================= 데스크탑 상태 (#412 ②, 모니터 안내) =================
    /** 메인 스레드 */
    private final DesktopLife desktop = new DesktopLife();
    /** 데스크탑 상태가 바뀜 (메인 스레드): 모니터 안내를 다시 정한다 */
    public Runnable onDesktopState;

    /** 데스크탑이 떠서 받고 있다 (컴포지터가 알림) */
    public boolean desktopUp() { return desktop.up(); }

    /** 잇달아 끝나 컴포지터가 다시 띄우기를 그만뒀다 */
    public boolean desktopGaveUp() { return desktop.gaveUp(); }

    /** 떠 있던 데스크탑이 스스로 끝났고 아직 다시 뜨지 않았다 (#114) */
    public boolean desktopLost() { return desktop.lost(); }

    /** 띄우기 시작한 뒤 흐른 시간 (ms). 떴거나 시작 전이면 0 */
    public long desktopStartingMs() { return desktop.startingMs(now()); }

    /** 앞으로 낸 확장의 모니터 앱이 창을 띄웠다 (그 실행 표시, #40). 메인 스레드 */
    public java.util.function.Consumer<String> onFrontShown;

    /** 모니터의 앞 (#40): 확장의 모니터 앱의 실행 표시, 데스크탑이면 빈 글 */
    public void front(String run) { link.front(run); }

    /** 데스크탑을 바라나 (#40). false 면 떠 있는 데스크탑만 내린다: 컴포지터와 그 위의 확장의 모니터 앱은 남는다 */
    public void desktopWanted(boolean on) {
        link.desktopWanted(on);
        if (on) return;
        desktop.quit();
        desktopChanged();
    }

    private static long now() { return android.os.SystemClock.elapsedRealtime(); }

    private void desktopChanged() { if (onDesktopState != null) onDesktopState.run(); }

    /**
     * 뜨지 않는 데스크탑을 사용자가 다시 띄운다 (#114): 컴포지터 프로세스째 새로. 데스크탑이 죽은 까닭이 컴포지터에 쌓인 것(열린 파일 등)이면
     * 같은 프로세스에서는 다시 띄워도 또 죽는다. 내려가면 안드로이드가 다시 띄우고 모니터 화면이 새 Surface 를 넘긴다
     */
    public void restartDesktop() {
        Log.i(TAG, "데스크탑을 컴포지터째 다시 띄움");
        desktop.quit();
        if (!link.restart()) {   // 붙어 있지 않다: 안드로이드가 다시 띄우기를 미뤘거나 그만뒀을 수 있어 새로 청한다
            unbind();
            bind();
        }
        starting();
    }

    private void unbind() { try { app().unbindService(conn); } catch (Exception ignored) { } }

    /** 우분투·데스크탑 설치 일이 끝났다: 깔리기 전에 붙은 컴포지터가 이제 데스크탑을 띄운다 (pocketop #48) */
    public void desktopInstalled() {
        desktop.installed(now());
        link.desktopInstalled();
    }

    private void starting() {
        desktop.starting(now());
        if (desktop.lost()) chromeUp = false;   // 데스크탑째 내려갔다: 다음 Chrome 열기는 다시 띄우는 동안 안내한다
        desktopChanged();
    }

    private void desktopState(int st) {
        Log.i(TAG, "데스크탑 상태 " + (st == GuiService.DESKTOP_UP ? "뜸" : st == GuiService.DESKTOP_GAVE_UP ? "그만 띄움 (잇달아 끝남)" : "띄우는 중"));
        tellServices(st == GuiService.DESKTOP_UP);
        if (st == GuiService.DESKTOP_STARTING) { starting(); return; }
        if (st == GuiService.DESKTOP_UP) desktop.cameUp(); else desktop.stopped();
        desktopChanged();
    }

    /**
     * 확장의 데스크탑 서비스에 알린다 (#36). 컴포지터가 한 말과 끊김에서만 부른다: {@link #setSurface} 의 '띄우는 중' 은 짐작이라,
     * 화면(Activity)만 새로 떴고 데스크탑은 그대로일 때 멀쩡한 서비스를 내리게 된다
     */
    private void tellServices(boolean up) {
        var deck = (io.github.gjaku1031.pocketop.DeckApp) app();
        deck.services().desktop(up);
        if (up) new Thread(deck.extensions()::desktopUp, "deck-theme").start();
    }

    /** 모니터가 도는 주사율이 바뀌었으면 게스트에 알린 주사율을 따라가게 한다. Surface 를 넘긴 뒤에만 뜻이 있다 (F-26) */
    public void monitorRefresh(float activeHz) { link.monitorRefresh(activeHz); }

    /** Surface 가 없어지기 전에 (동기: 컴포지터가 손을 뗄 때까지 기다린다) */
    public void clearSurface() {
        desktop.surfaceGone();
        link.clearSurface();
    }

    /** 키·마우스는 연결이 없으면 버린다. 보냈으면 true (디버그 명령의 답) */
    @Override public boolean move(int x, int y) { return link.input(GuiService.T_MOVE, x, y); }
    @Override public boolean button(int btn, boolean down) { return link.input(GuiService.T_BUTTON, btn, down ? 1 : 0); }
    /** value120 단위, 양수 = 아래/오른쪽 */
    public boolean axis(int v120, int h120) { return link.input(GuiService.T_AXIS, v120, h120); }
    @Override public boolean key(int evdev, boolean down) { return link.input(GuiService.T_KEY, evdev, down ? 1 : 0); }

    /** 데스크탑 클립보드에 넣는다 (#87). 연결될 때마다 다시 넣는다. 이것 때문에 컴포지터 프로세스를 띄우지는 않는다. 지금 보냈으면 true (#371) */
    public boolean clipboard(String text) { return link.clipboard(text); }

    /** 소리 출력: AudioOut.AUTO 또는 장치 키. 연결될 때마다 다시 보낸다 */
    public void audioTarget(String t) { link.audio(t); }

    /** 데스크탑이 키를 풀 XKB 배열 ({@code input.KeyboardLayout#xkb}, #30). 떠 있는 데스크탑도 바로 바뀐다 */
    public void keyboardLayout(String xkb) { link.keyboardLayout(xkb); }

    /** 기준 화면이 모니터로 걸렸는지 (#342): wayland.log 의 모니터 기준 끊김을 믿을지. 연결될 때마다 다시 보낸다 */
    public void pacesetterMonitor(boolean on) { link.pacesetter(on); }

    /** 디버그: 게스트 명령 (결과는 :wayland 프로세스의 files/gui/cmd.log). 연결 전이면 연결되면 보낸다. 바로 보냈으면 true */
    @Override public boolean cmd(String c) { return link.once(GuiService.T_CMD, c); }

    /** Chrome 을 한 번이라도 앞으로 가져왔다 (이 컴포지터 연결에서). 아니면 다음 요청 동안 "띄우는 중" (#355) */
    private boolean chromeUp;
    /** 데스크탑·Chrome 을 띄우는 중 (게스트가 처음 연 주소, 데스크탑이 없을 때): 모니터가 안내 한 줄을 보인다. 메인 스레드 */
    private boolean chromeStarting;
    /** {@link #chromeStarting} 이 끝났다 (ok = Chrome 이 앞에 있다). 메인 스레드 */
    public java.util.function.Consumer<Boolean> onChromeShown;

    /**
     * 게스트 Chrome 을 데스크탑 맨 앞에 최대화 (#355, ADR-0031 결정 7). url 이 있으면 새 탭으로 먼저 연다 (null = 앞으로만).
     * 연결 전이면 연결되면 보낸다 (컴포지터 프로세스를 띄운다). 데스크탑이 아직 없으면 GuiService 가 뜰 때까지 쥐었다가 연다
     */
    public void showChrome(String url) {
        if (!chromeUp) chromeStarting = true;
        link.once(GuiService.T_OPEN, url == null ? "" : url);
    }

    /** 데스크탑·Chrome 을 띄우는 중인가 (#355): 모니터가 데스크탑 위에 안내를 덮는다 */
    public boolean chromeStarting() { return chromeStarting; }

    private void chromeShown(boolean ok) {
        if (ok) chromeUp = true;
        boolean was = chromeStarting;
        chromeStarting = false;
        if (was && onChromeShown != null) onChromeShown.accept(ok);
    }

    /** 디버그: 컴포지터 박자 "off" | "on [오프셋us]" | "commit [오프셋us]" | "raw [초] [기다림초]" (#13, ADR-0019). 답 한 줄 */
    @Override public String pace(String setting) { return link.pace(setting); }

    /** 한글: 확정된 글자 / 조합 중인 글자 (빈 문자열 = 조합 끝) */
    public void commit(String text) { if (text != null && !text.isEmpty()) link.text(GuiService.T_COMMIT, text); }
    public void preedit(String text) { link.text(GuiService.T_PREEDIT, text == null ? "" : text); }

    /** 입력란이 없어 영문 키로 보낸 글자들 ("" = 잊는다) / 새로 생긴 입력란에서 그 글자들을 지운다 (deck-ime 의 'L'·'R', F-171) */
    public void latin(String typed) { link.text(GuiService.T_LATIN, "L" + typed); }
    public void eraseLatin(String typed) { link.text(GuiService.T_LATIN, "R" + typed); }

    /** 데스크탑과 컴포지터 프로세스를 끝낸다 */
    public void quit() {
        link.quit();
        tellServices(false);
        micGone();
        setCursor(null);
        chromeUp = false;
        chromeStarting = false;   // 데스크탑을 끈다: 띄우던 것도 그만
        desktop.quit();   // 다음 Surface 에서 다시 '띄우는 중'
        desktopChanged();
        unbind();
    }

    /** 진짜 길: GuiService 의 Binder 에 transact (Surface·모니터 주사율은 동기, 나머지는 oneway) */
    private static final class BinderWire implements GuiLink.Wire<Surface> {
        private final IBinder b;
        BinderWire(IBinder b) { this.b = b; }

        /** 게스트 커서 그림을 받을 곳을 넘긴다 (#314). oneway: 연결 순서(소리·Surface)와 얽히지 않는다 */
        void watchCursor(IBinder to) {
            Parcel d = Parcel.obtain();
            try {
                d.writeStrongBinder(to);
                b.transact(GuiService.T_CURSOR_WATCH, d, null, IBinder.FLAG_ONEWAY);
            } catch (Exception e) {
                Log.w(TAG, "watchCursor", e);
            } finally { d.recycle(); }
        }

        @Override public boolean surface(Surface s, int w, int h, float wantedHz, float activeHz) {
            Parcel d = Parcel.obtain();
            try {
                d.writeInt(1);
                s.writeToParcel(d, 0);
                d.writeInt(w); d.writeInt(h); d.writeFloat(wantedHz); d.writeFloat(activeHz);
                return b.transact(GuiService.T_SURFACE, d, null, 0);
            } catch (Exception e) {
                Log.w(TAG, "setSurface", e);
                return false;
            } finally { d.recycle(); }
        }

        @Override public boolean refresh(float activeHz) {
            Parcel d = Parcel.obtain();
            try {
                d.writeFloat(activeHz);
                // 동기: oneway 로 보내면 뒤따르는 동기 T_SURFACE 가 앞질러, 늦게 닿은 옛 주사율이 새 값을 덮을 수 있다
                return b.transact(GuiService.T_REFRESH, d, null, 0);
            } catch (Exception e) {
                Log.w(TAG, "monitorRefresh", e);
                return false;
            } finally { d.recycle(); }
        }

        @Override public boolean ints(int code, int a, int c, boolean oneway) {
            Parcel d = Parcel.obtain();
            try {
                d.writeInt(a); d.writeInt(c);
                return b.transact(code, d, null, oneway ? IBinder.FLAG_ONEWAY : 0);
            } catch (Exception e) {   // DeadObjectException: 컴포지터 프로세스가 죽음 (onServiceDisconnected 가 뒤따른다)
                Log.w(TAG, "call " + code, e);
                return false;
            } finally { d.recycle(); }
        }

        @Override public boolean text(int code, String text) {
            Parcel d = Parcel.obtain();
            try {
                d.writeString(text);
                return b.transact(code, d, null, IBinder.FLAG_ONEWAY);
            } catch (Exception e) {
                Log.w(TAG, "text " + code, e);
                return false;
            } finally { d.recycle(); }
        }
    }
}
