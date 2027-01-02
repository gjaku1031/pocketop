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

import io.github.gjaku1031.pocketop.media.GuestPulse;
import io.github.gjaku1031.pocketop.phoneoutput.PhoneOutputLayout;

/**
 * 메인 프로세스 쪽: GuiService(:wayland) 에 모니터 Surface 와 입력을 넘긴다.
 * 연결 전·끊긴 동안 무엇을 쥐고 무엇을 버리는지는 {@link GuiLink} 가 정한다 (F-14): 부르는 쪽은 연결을 확인하지 않는다.
 * 이 클래스는 bindService 와 Binder transact(Parcel) 만 한다. 거꾸로 컴포지터가 보내는 것은 게스트 커서 그림({@link #cursor}),
 * 데스크탑에서 복사한 글({@link #onGuestClipboard}), 브라우저 앞으로 끝남({@link #browserStarting})이다.
 * 붙어 있는 동안 메인 프로세스의 게스트 pulseaudio 감시({@link GuestPulse}: 마이크·음량 맞춤)를 켜 둔다.
 */
public class GuiClient implements GuiCommands {
    static final String TAG = "PocketopGui";
    /** evdev 버튼 */
    public static final int BTN_LEFT = 0x110, BTN_RIGHT = 0x111, BTN_MIDDLE = 0x112;
    /** 마우스 옆 버튼: 뒤로·앞으로 (Chrome·Dolphin 이 그대로 뒤로/앞으로로 쓴다) */
    public static final int BTN_SIDE = 0x113, BTN_EXTRA = 0x114;

    private final Context ctx;
    private final GuiLink<Surface> link = new GuiLink<>(this::bind);

    /** 컴포지터 프로세스가 죽었다 다시 연결될 때 (모니터 화면이 SurfaceView 를 새로 만들어야 함) */
    public Runnable onServiceRestarted;

    /** 게스트가 정한 커서 그림. 아직 모르면(데스크탑이 뜨는 중, 컴포지터와 끊김) null. 메인 스레드 */
    private GuestCursor cursor;
    /** {@link #cursor()} 가 바뀌었을 때 (메인 스레드) */
    public Runnable onCursor;
    /** 데스크탑에서 복사한 글과, 복사한 앱이 비밀로 표시했는지 (메인 스레드). 없으면 버린다 */
    public java.util.function.BiConsumer<String, Boolean> onGuestClipboard;
    private final Handler main = new Handler(Looper.getMainLooper());

    /**
     * 컴포지터 프로세스가 게스트 커서 그림을 보내 오는 곳 ({@code GuiService.sendGuestCursor}): 그림이 바뀔 때만 온다.
     * 연결마다 GuiService 에 넘긴다. 받는 것은 Binder 스레드라 메인 스레드로 옮긴다
     */
    private final Binder cursorWatcher = new Binder() {
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
            if (code == DesktopCodes.T_GUEST_CLIPBOARD) {
                byte[] utf8 = data.createByteArray();
                if (utf8 == null) {
                    main.post(() -> link.guestCopied(null));
                    return true;
                }
                String text = new String(utf8, java.nio.charset.StandardCharsets.UTF_8);
                boolean secret = data.readInt() != 0;
                main.post(() -> {
                    link.guestCopied(secret ? null : text);
                    if (onGuestClipboard != null) onGuestClipboard.accept(text, secret);
                });
                return true;
            }
            if (code == DesktopCodes.T_BROWSER_SHOWN) {
                boolean ok = data.readInt() != 0;
                main.post(() -> browserShown(ok));
                return true;
            }
            if (code == DesktopCodes.T_DESKTOP_STATE) {
                int st = data.readInt();
                main.post(() -> desktopState(st));
                return true;
            }
            if (code == DesktopCodes.T_PHONE_STATE) {
                int st = data.readInt();
                main.post(() -> phoneState(st));
                return true;
            }
            if (code == DesktopCodes.T_PHONE_LAYOUT) {
                PhoneOutputLayout l = PhoneOutputLayout.parse(data.readString());
                main.post(() -> phoneLayout(l));
                return true;
            }
            if (code != DesktopCodes.T_GUEST_CURSOR) return false;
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
            wire = w;
            // 앞 연결의 그림은 버린다: 새 컴포지터는 게스트가 정한 것이 있으면 곧(한 박자 안에) 보낸다
            setCursor(null);
            w.watchCursor(cursorWatcher);
            if (phoneSpec != null) w.phoneSize(phoneSpec);   // Surface 보다 먼저: 컴포지터가 뜰 때 둘째 출력을 안다
            link.connected(w);
            if (phoneSurface != null) w.phoneSurface(phoneSurface, phoneSurfaceW, phoneSurfaceH);
            // 데스크탑의 pulseaudio 가 뜨는 프로세스가 붙었다: 게스트 앱이 Pocketop 마이크를 쓰는지, 데스크탑 음량이 바뀌는지 지켜본다
            GuestPulse.of(ctx).start(link::guestVolume);
        }
        @Override public void onServiceDisconnected(ComponentName n) {
            link.disconnected();
            wire = null;
            Log.w(TAG, "서비스 끊김");
            phoneGone();
            micGone();
            setCursor(null);   // 죽은 컴포지터의 그림을 쥐고 있지 않는다: 다시 뜬 데스크탑이 정할 때까지 Pocketop 화살표
            browserUp = false;
            starting();   // 컴포지터가 다시 붙으면 Surface 를 다시 받아 데스크탑을 띄운다
        }
    };

    /** 컴포지터 프로세스(게스트 pulseaudio)가 내려갔다: 감시를 멈추고 마이크를 끈다, 음량 맞춤도 멈춘다 */
    private void micGone() { GuestPulse.of(ctx).stop(); }

    /** @return 게스트가 정한 커서 그림. 모르면 null (Pocketop 화살표를 쓴다). 메인 스레드 */
    public GuestCursor cursor() { return cursor; }

    private void setCursor(GuestCursor g) {
        if (g == cursor) return;
        cursor = g;
        if (onCursor != null) onCursor.run();
    }

    /**
     * 붙지 않은 채로 만든다. Activity 필드에서 만들어도 되게: 앱 Context 는 쓸 때 꺼낸다.
     *
     * @param ctx 아무 Context (Activity 여도 된다)
     */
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
     * 모니터 Surface 를 컴포지터에 넘긴다 (컴포지터가 데스크탑을 띄운다). 연결될 때마다 다시 보낸다.
     *
     * @param s        모니터 화면의 Surface
     * @param w        Surface 너비 (px)
     * @param h        Surface 높이 (px)
     * @param wantedHz 이 모니터에 바라는 주사율 (SurfaceFlinger 에 요청, 모니터 시계의 출발점)
     * @param activeHz 모니터가 지금 도는 주사율 (게스트에 알림, F-26)
     */
    public void setSurface(Surface s, int w, int h, float wantedHz, float activeHz) {
        if (phoneOutput != null) phoneOutput.monitorSize(w, h);
        if (desktop.surface(now())) desktopChanged();   // 모니터 Surface 를 받으면 컴포지터가 데스크탑을 띄운다
        link.setSurface(s, w, h, wantedHz, activeHz);
    }

    // ================= 데스크탑 상태 (모니터 안내) =================
    /** 메인 스레드 */
    private final DesktopLife desktop = new DesktopLife();
    /** 데스크탑 상태가 바뀜 (메인 스레드): 모니터 안내를 다시 정한다 */
    public Runnable onDesktopState;

    // ================= 폰 출력 (폰 화면을 데스크탑의 둘째 출력으로, screen.phone.PhoneOutput) =================
    /** 폰 출력이 알아야 하는 컴포지터 쪽의 일 (모두 메인 스레드) */
    public interface PhoneOutputEvents {
        /**
         * 모니터 Surface 를 컴포지터에 넘기기 직전.
         *
         * @param w 모니터 출력의 너비 (게스트 픽셀)
         * @param h 높이
         */
        void monitorSize(int w, int h);

        /** 데스크탑이 떴다고 컴포지터가 알렸다. {@link #desktopChanged} 뒤에 온다 */
        void desktopUp();

        /** {@link #desktopUp()}·{@link #desktopGaveUp()} 이 바뀌었을 수 있다 */
        void desktopChanged();

        /** {@link #phoneState()} 가 바뀌었다 */
        void phoneState();

        /** {@link #phoneLayout()} 이 바뀌었다 */
        void phoneLayout();
    }

    /** 폰 출력 (screen.phone.PhoneOutput). 없으면 null */
    public PhoneOutputEvents phoneOutput;
    private BinderWire wire;
    /** 폰 출력의 크기 "너비 높이". 이 프로세스에서 켠 적 없으면 null: 아무것도 보내지 않는다 */
    private String phoneSpec;
    private Surface phoneSurface;
    private int phoneSurfaceW, phoneSurfaceH;
    private int phoneState = DesktopCodes.PHONE_ABSENT;
    private PhoneOutputLayout phoneLayout;

    /** @return 폰 출력의 상태 ({@code DesktopCodes.PHONE_*}) */
    public int phoneState() { return phoneState; }

    /** @return KWin 이 모니터와 폰 출력을 놓은 배치. 폰 출력이 없거나 아직 모르면 null */
    public PhoneOutputLayout phoneLayout() { return phoneLayout; }

    private void phoneLayout(PhoneOutputLayout l) {
        if (java.util.Objects.equals(l, phoneLayout)) return;
        phoneLayout = l;
        Log.i(TAG, "두 화면의 배치: " + l);
        if (phoneOutput != null) phoneOutput.phoneLayout();
    }

    /** 데스크탑 서비스가 없어졌다 */
    private void phoneGone() {
        phoneLayout(null);
        phoneState(DesktopCodes.PHONE_ABSENT);
    }

    private void phoneState(int st) {
        if (st == phoneState) return;
        phoneState = st;
        if (phoneOutput != null) phoneOutput.phoneState();
    }

    /**
     * 폰 출력의 크기를 컴포지터에 넘긴다. 연결 전이면 연결될 때 간다. 같은 크기는 다시 보내지 않는다.
     *
     * @param w 너비 (게스트 픽셀). 0 이면 아직 모른다: 켜져 있어도 꽂지 않는다
     * @param h 높이
     */
    public void phoneSize(int w, int h) {
        String spec = w + " " + h;
        if (spec.equals(phoneSpec)) return;
        phoneSpec = spec;
        if (wire != null) wire.phoneSize(spec);
    }

    /**
     * 폰 출력을 그릴 Surface 를 넘긴다.
     *
     * @param s 폰 화면의 Surface. null 이면 거둔다
     * @param w 너비 (기기 픽셀)
     * @param h 높이
     */
    public void phoneSurface(Surface s, int w, int h) {
        phoneSurface = s;
        phoneSurfaceW = w;
        phoneSurfaceH = h;
        if (wire != null) wire.phoneSurface(s, w, h);
    }

    /**
     * 게스트의 폰 출력을 켜거나 끈다. 데스크탑이 떠 있을 때만 뜻이 있다: 다시 뜨면 부르는 쪽이 다시 정한다.
     *
     * @param on 켜려면 true
     */
    public void phoneOn(boolean on) { if (wire != null) wire.ints(DesktopCodes.T_PHONE_ON, on ? 1 : 0, 0, true); }

    /**
     * 폰 화면의 터치와 폰 출력 위의 마우스 이동.
     *
     * @param action 0 누름, 1 뗌, 2 움직임
     * @param x      폰 출력 안의 가로 자리 (게스트 픽셀)
     * @param y      세로 자리
     * @return 보냈으면 true
     */
    public boolean phoneTouch(int action, int x, int y) {
        return link.input(action == 0 ? DesktopCodes.T_PHONE_DOWN : action == 1 ? DesktopCodes.T_PHONE_UP : DesktopCodes.T_PHONE_MOVE, x, y);
    }

    /** @return 데스크탑이 떠서 받고 있나 (컴포지터가 알림) */
    public boolean desktopUp() { return desktop.up(); }

    /** @return 컴포지터가 띄우기를 그만뒀나. 까닭은 아래의 셋이고, 셋 다 아니면 잇달아 끝난 것이다 */
    public boolean desktopGaveUp() { return desktop.gaveUp(); }

    /**
     * 이 폰에서 켜져 있는 다른 Pocketop 때문에 데스크탑을 띄우지 않았는지.
     *
     * @return 그러면 true. 이때 {@link #desktopGaveUp} 도 true 다
     */
    public boolean desktopOtherApp() { return desktop.otherApp(); }

    /**
     * 누가 우분투를 꺼서 데스크탑이 없는지.
     *
     * @return 그러면 true. 이때 {@link #desktopGaveUp} 도 true 다
     */
    public boolean desktopUbuntuOff() { return desktop.ubuntuOff(); }

    /**
     * 되풀이해 죽은 것이 아니라 띄우지 못한 것인지.
     *
     * @return 그러면 true. 이때 {@link #desktopGaveUp} 도 true 다
     */
    public boolean desktopFailed() { return desktop.failed(); }

    /** @return 떠 있던 데스크탑이 스스로 끝났고 아직 다시 뜨지 않았나 */
    public boolean desktopLost() { return desktop.lost(); }

    /** @return 띄우기 시작한 뒤 흐른 시간 (ms). 떴거나 시작 전이면 0 */
    public long desktopStartingMs() { return desktop.startingMs(now()); }

    /**
     * 데스크탑을 바라는지 정한다.
     *
     * @param on false 면 떠 있는 데스크탑만 내린다: 컴포지터는 남는다
     */
    public void desktopWanted(boolean on) {
        link.desktopWanted(on);
        if (on) return;
        desktop.quit();
        desktopChanged();
    }

    private static long now() { return android.os.SystemClock.elapsedRealtime(); }

    private void desktopChanged() {
        if (onDesktopState != null) onDesktopState.run();
        if (phoneOutput != null) phoneOutput.desktopChanged();
    }

    /**
     * 뜨지 않는 데스크탑을 사용자가 다시 띄운다: 컴포지터 프로세스째 새로. 데스크탑이 죽은 까닭이 컴포지터에 쌓인 것(열린 파일 등)이면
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

    /** 우분투·데스크탑 설치 일이 끝났다: 깔리기 전에 붙은 컴포지터가 이제 데스크탑을 띄운다 */
    public void desktopInstalled() {
        desktop.installed(now());
        link.desktopInstalled();
    }

    private void starting() {
        desktop.starting(now());
        if (desktop.lost()) browserUp = false;   // 데스크탑째 내려갔다: 다음 브라우저 열기는 다시 띄우는 동안 안내한다
        desktopChanged();
    }

    private void desktopState(int st) {
        Log.i(TAG, "데스크탑 상태 " + (st == DesktopCodes.DESKTOP_UP ? "뜸" : st == DesktopCodes.DESKTOP_GAVE_UP ? "그만 띄움 (잇달아 끝남)" : st == DesktopCodes.DESKTOP_OTHER_APP ? "띄우지 않음 (다른 Pocketop 이 켜져 있음)"
                : st == DesktopCodes.DESKTOP_UBUNTU_OFF ? "없음 (우분투가 꺼짐)" : st == DesktopCodes.DESKTOP_FAILED ? "띄우지 못함" : "띄우는 중"));
        if (st == DesktopCodes.DESKTOP_STARTING) { starting(); return; }
        if (st == DesktopCodes.DESKTOP_UP) desktop.cameUp(); else desktop.stopped(st);
        desktopChanged();
        if (st == DesktopCodes.DESKTOP_UP && phoneOutput != null) phoneOutput.desktopUp();
    }

    /**
     * 모니터가 도는 주사율이 바뀌었으면 게스트에 알린 주사율을 따라가게 한다. Surface 를 넘긴 뒤에만 뜻이 있다 (F-26).
     *
     * @param activeHz 모니터가 지금 도는 주사율 (Hz)
     */
    public void monitorRefresh(float activeHz) { link.monitorRefresh(activeHz); }

    /** Surface 가 없어지기 전에 (동기: 컴포지터가 손을 뗄 때까지 기다린다) */
    public void clearSurface() {
        desktop.surfaceGone();
        link.clearSurface();
    }

    /**
     * 데스크탑 커서를 옮긴다. 키·마우스는 연결이 없으면 버린다.
     * @param x 모니터 가로 픽셀
     * @param y 모니터 세로 픽셀
     * @return 보냈으면 true
     */
    public boolean move(int x, int y) { return link.input(DesktopCodes.T_MOVE, x, y); }

    /**
     * 데스크탑의 포인터가 이미 그 자리에 있는지. 버튼과 휠({@link #button}·{@link #axis})에는 자리가 없어 포인터가 있는 곳에 들어간다:
     * 보내기 전에 이것으로 보고, 아니면 먼저 옮긴다.
     *
     * @param phone true 면 폰 출력 안의 자리, false 면 모니터
     * @param x     가로 픽셀
     * @param y     세로 픽셀
     * @return 지금 컴포지터에 마지막으로 보낸 자리가 그 자리면 true. 모르면(컴포지터가 새로 떴다) false
     */
    public boolean pointerAt(boolean phone, int x, int y) { return link.pointerAt(phone, x, y); }

    /**
     * 마우스 버튼을 누르거나 뗀다. 연결이 없으면 버린다.
     * @param btn  버튼 ({@code BTN_LEFT}·{@code BTN_RIGHT} 같은 evdev 번호)
     * @param down 누르면 true, 떼면 false
     * @return 보냈으면 true
     */
    public boolean button(int btn, boolean down) { return link.input(DesktopCodes.T_BUTTON, btn, down ? 1 : 0); }
    /**
     * 휠을 굴린다. 연결이 없으면 버린다.
     *
     * @param v120 세로 굴림 (value120 단위, 한 칸 = 120, 양수 = 아래)
     * @param h120 가로 굴림 (value120 단위, 양수 = 오른쪽)
     * @return 보냈으면 true
     */
    public boolean axis(int v120, int h120) { return link.input(DesktopCodes.T_AXIS, v120, h120); }
    /**
     * 키를 누르거나 뗀다. 연결이 없으면 버린다.
     * @param evdev 리눅스 evdev 키 번호
     * @param down  누르면 true, 떼면 false
     * @return 보냈으면 true
     */
    public boolean key(int evdev, boolean down) { return link.input(DesktopCodes.T_KEY, evdev, down ? 1 : 0); }

    /**
     * 데스크탑 클립보드에 넣는다. 연결될 때마다 다시 넣는다 (비밀은 한 번만). 이것 때문에 컴포지터 프로세스를 띄우지는 않는다.
     *
     * @param text   넣을 글
     * @param secret 복사한 앱이 비밀로 표시했다
     * @return 지금 연결로 보냈으면 true (연결이 없거나 너무 커서 못 보냈으면 false)
     */
    public boolean clipboard(String text, boolean secret) { return link.clipboard(text, secret); }

    /**
     * 소리 출력을 정한다. 연결될 때마다 다시 보낸다.
     *
     * @param t {@link AudioOut#AUTO} 또는 장치 키 ({@link AudioOut#key})
     */
    public void audioTarget(String t) { link.audio(t); }

    /**
     * 데스크탑이 키를 풀 XKB 배열을 정한다. 떠 있는 데스크탑도 바로 바뀐다.
     *
     * @param xkb XKB 배열 ({@code input.KeyboardLayout#xkb}, 예 "de"·"ch:fr")
     */
    public void keyboardLayout(String xkb) { link.keyboardLayout(xkb); }

    /**
     * 커서의 모션 블러를 켜고 끈다. 떠 있는 데스크탑도 바로 바뀐다.
     *
     * @param on 켜면 true
     */
    public void cursorBlur(boolean on) { link.cursorBlur(on); }

    /**
     * 기준 화면이 모니터로 걸렸는지 알린다: wayland.log 의 모니터 기준 끊김을 믿을지. 연결될 때마다 다시 보낸다.
     *
     * @param on 모니터가 기준 화면이면 true
     */
    public void pacesetterMonitor(boolean on) { link.pacesetter(on); }

    /** 디버그: 게스트 명령 (결과는 :wayland 프로세스의 files/gui/cmd.log). 연결 전이면 연결되면 보낸다. 바로 보냈으면 true */
    @Override public boolean cmd(String c) { return link.once(DesktopCodes.T_CMD, c); }

    /** 브라우저를 한 번이라도 앞으로 가져왔다 (이 컴포지터 연결에서). 아니면 다음 요청 동안 "띄우는 중" */
    private boolean browserUp;
    /** 데스크탑·브라우저를 띄우는 중 (게스트가 처음 연 주소, 데스크탑이 없을 때): 모니터가 안내 한 줄을 보인다. 메인 스레드 */
    private boolean browserStarting;
    /** {@link #browserStarting} 이 끝났다 (ok = 브라우저가 앞에 있다). 메인 스레드 */
    public java.util.function.Consumer<Boolean> onBrowserShown;

    /**
     * 게스트 브라우저를 데스크탑 맨 앞에 최대화 (ADR-0031 결정 7). url 이 있으면 새 탭으로 먼저 연다 (null = 앞으로만).
     * 연결 전이면 연결되면 보낸다 (컴포지터 프로세스를 띄운다). 데스크탑이 아직 없으면 GuiService 가 뜰 때까지 쥐었다가 연다
     *
     * @param url 새 탭으로 열 주소, null 이면 앞으로만
     */
    public void showBrowser(String url) {
        if (!browserUp) browserStarting = true;
        link.once(DesktopCodes.T_OPEN, url == null ? "" : url);
    }

    /** @return 데스크탑·브라우저를 띄우는 중인가 (모니터가 데스크탑 위에 안내를 덮는다) */
    public boolean browserStarting() { return browserStarting; }

    private void browserShown(boolean ok) {
        if (ok) browserUp = true;
        boolean was = browserStarting;
        browserStarting = false;
        if (was && onBrowserShown != null) onBrowserShown.accept(ok);
    }

    /** 디버그: 컴포지터 박자 "off" | "on [오프셋us]" | "commit [오프셋us]" | "raw [초] [기다림초]" (ADR-0019). 답 한 줄 */
    @Override public String pace(String setting) { return link.pace(setting); }

    /**
     * 한글: 확정된 글자를 데스크탑에 넣는다.
     *
     * @param text 확정된 글자 (null·빈 글은 보내지 않는다)
     */
    public void commit(String text) { if (text != null && !text.isEmpty()) link.text(DesktopCodes.T_COMMIT, text); }
    /**
     * 한글: 조합 중인 글자를 데스크탑에 보인다.
     *
     * @param text 조합 중인 글자 (빈 글·null = 조합 끝)
     */
    public void preedit(String text) { link.text(DesktopCodes.T_PREEDIT, text == null ? "" : text); }

    /** 앱 메뉴의 검색칸이 포커스를 받을 때까지 뒤의 글자를 쥐게 한다 (pocketop-ime 의 'F', F-171) */
    public void awaitField() { link.text(DesktopCodes.T_AWAIT_FIELD, ""); }

    /** 데스크탑과 컴포지터 프로세스를 끝낸다 */
    public void quit() {
        link.quit();
        wire = null;
        phoneGone();
        micGone();
        setCursor(null);
        browserUp = false;
        browserStarting = false;   // 데스크탑을 끈다: 띄우던 것도 그만
        desktop.quit();   // 다음 Surface 에서 다시 '띄우는 중'
        desktopChanged();
        unbind();
    }

    /** 진짜 길: GuiService 의 Binder 에 transact (Surface·모니터 주사율은 동기, 나머지는 oneway) */
    private static final class BinderWire implements GuiLink.Wire<Surface> {
        private final IBinder b;
        BinderWire(IBinder b) { this.b = b; }

        /** 게스트 커서 그림을 받을 곳을 넘긴다. oneway: 연결 순서(소리·Surface)와 얽히지 않는다 */
        void watchCursor(IBinder to) {
            Parcel d = Parcel.obtain();
            try {
                d.writeStrongBinder(to);
                b.transact(DesktopCodes.T_CURSOR_WATCH, d, null, IBinder.FLAG_ONEWAY);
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
                return b.transact(DesktopCodes.T_SURFACE, d, null, 0);
            } catch (Exception e) {
                Log.w(TAG, "setSurface", e);
                return false;
            } finally { d.recycle(); }
        }

        /** 폰 출력의 크기. 동기: 뒤따르는 Surface 나 끝내기가 앞지르지 않게 */
        void phoneSize(String spec) {
            Parcel d = Parcel.obtain();
            try {
                d.writeString(spec);
                b.transact(DesktopCodes.T_PHONE_OUTPUT, d, null, 0);
            } catch (Exception e) {
                Log.w(TAG, "phoneSize", e);
            } finally { d.recycle(); }
        }

        /** 폰 출력의 Surface (없으면 null) 와 그 크기. 동기: 뒤따르는 말이 앞지르지 않게 */
        void phoneSurface(Surface s, int w, int h) {
            Parcel d = Parcel.obtain();
            try {
                d.writeInt(s != null ? 1 : 0);
                if (s != null) s.writeToParcel(d, 0);
                d.writeInt(w); d.writeInt(h);
                b.transact(DesktopCodes.T_PHONE_SURFACE, d, null, 0);
            } catch (Exception e) {
                Log.w(TAG, "phoneSurface", e);
            } finally { d.recycle(); }
        }

        @Override public boolean refresh(float activeHz) {
            Parcel d = Parcel.obtain();
            try {
                d.writeFloat(activeHz);
                // 동기: oneway 로 보내면 뒤따르는 동기 T_SURFACE 가 앞질러, 늦게 닿은 옛 주사율이 새 값을 덮을 수 있다
                return b.transact(DesktopCodes.T_REFRESH, d, null, 0);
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

        @Override public boolean clipboard(String text, boolean secret) {
            Parcel d = Parcel.obtain();
            try {
                d.writeString(text);
                d.writeInt(secret ? 1 : 0);
                return b.transact(DesktopCodes.T_CLIPBOARD, d, null, IBinder.FLAG_ONEWAY);
            } catch (Exception e) {
                Log.w(TAG, "clipboard", e);
                return false;
            } finally { d.recycle(); }
        }
    }
}
