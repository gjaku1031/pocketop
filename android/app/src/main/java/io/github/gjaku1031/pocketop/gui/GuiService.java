package io.github.gjaku1031.pocketop.gui;

import android.app.Service;
import android.content.Intent;
import android.os.Binder;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Parcel;
import android.system.Os;
import android.util.Log;
import android.view.Choreographer;
import android.view.Surface;

import com.droiddeck.launcher.wayland.WaylandCompositor;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.guest.GuestFiles;
import io.github.gjaku1031.pocketop.guest.GuestScripts;
import io.github.gjaku1031.pocketop.guest.LinuxRuntime;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * 우분투 GUI 앱(데스크탑, KDE Plasma)을 모니터에 띄우는 서비스. 별도 프로세스(:wayland)에서
 * DroidDeck 의 Wayland 컴포지터(libdroiddeckwayland)를 돌리고, 게스트 앱을 그 위에 직접 붙인다.
 * 컴포지터는 멈출 수 없어서(wl_display_run) 끝낼 때는 이 프로세스를 통째로 내린다.
 * 메인 프로세스와는 Binder.transact 로 주고받는다 (Surface 는 동기, 입력은 oneway).
 */
public class GuiService extends Service {
    static final String TAG = "PocketopGui";
    public static final int T_SURFACE = 1, T_CLEAR = 2, T_MOVE = 3, T_BUTTON = 4, T_AXIS = 5, T_KEY = 6, T_QUIT = 7, T_COMMIT = 8, T_PREEDIT = 9, T_AUDIO = 10, T_CMD = 11, T_PACE = 13, T_REFRESH = 14, T_OPEN = 15, T_CURSOR_WATCH = 16, T_PACESETTER = 17, T_CLIPBOARD = 18, T_INSTALLED = 20, T_KEYBOARD_LAYOUT = 21, T_FRONT = 22, T_DESKTOP = 23, T_AWAIT_FIELD = 24, T_GUEST_VOLUME = 25,
            /** 폰 출력 (폰 화면을 데스크탑의 둘째 출력으로): 크기·배치 글, Surface, 터치와 폰 위의 마우스 이동(0 누름·1 뗌·2 움직임) */
            T_PHONE_OUTPUT = 26, T_PHONE_SURFACE = 27, T_PHONE_DOWN = 28, T_PHONE_UP = 29, T_PHONE_MOVE = 30;   // 12 는 없앤 T_APP(브라우저/데스크탑 고르기)
    /**
     * 메인 프로세스의 받는 쪽 Binder({@link GuiClient}) 에 보내는 것: 게스트 커서 그림,
     * 데스크탑에서 복사한 글 (UTF-8 바이트), 브라우저 앞으로 끝남, 데스크탑 상태 ({@link #DESKTOP_UP} 등),
     * 앞으로 낸 확장의 모니터 앱이 창을 띄웠다 (그 실행 표시)
     */
    static final int T_GUEST_CURSOR = 1, T_GUEST_CLIPBOARD = 2, T_BROWSER_SHOWN = 3, T_DESKTOP_STATE = 4, T_FRONT_SHOWN = 5, T_PHONE_STATE = 6;
    /**
     * 폰 출력의 상태 (T_PHONE_STATE). 지금 데스크탑에 둘째 출력이 없음 / 그림을 기다림 / 폰 화면에 보임 / 올릴 수 없음 (까닭은 wayland.log).
     * 뒤의 셋은 컴포지터의 {@code enum pocketop_phone_state} 와 같은 수
     */
    public static final int PHONE_ABSENT = -1, PHONE_WAITING = 0, PHONE_SHOWN = 1, PHONE_FAILED = 2;
    /**
     * {@link #T_DESKTOP_STATE} 의 값: 데스크탑이 떴다(중첩 KWin 이 wayland-1 에서 받는다), 띄우는 중(처음이든 끝나서 다시든),
     * 잇달아 끝나 그만 띄움 ({@link DesktopRestarts}). 모니터 안내(MonitorNotice)가 읽는다
     */
    static final int DESKTOP_UP = 1, DESKTOP_STARTING = 0, DESKTOP_GAVE_UP = 2;
    /** nativeSendSceneInput 종류 */
    static final int SCENE_MOVE = 2, SCENE_BUTTON = 3, SCENE_AXIS = 11;

    private final Object lock = new Object();
    private boolean started;
    private int outW, outH;
    private HandlerThread vsyncThread;
    /** 데스크탑을 띄우고 지키는 곳은 여기 하나다 */
    private final DesktopOwner desktop = new DesktopOwner(new GuestDesktop(), RELAUNCH_DELAY_MS);
    private Thread desktopThread;
    /** 아래 둘은 {@link #startPulse} 만 만든다 */
    private volatile Process pulse;
    private volatile AudioOut audio;
    private volatile String audioTarget = AudioOut.AUTO;
    /** 게스트 'Pocketop' 출력의 지금 음량 (pulseaudio 날값, 메인의 media.GuestVolume 이 읽어 알린다). 새로 뜬 pulseaudio 는 100% */
    private volatile int guestVolume = io.github.gjaku1031.pocketop.media.VolumeSync.NORM;
    /**
     * 데스크탑(KWin)이 키를 풀 XKB 배열 ("de"·"ch:fr"). 메인 프로세스가 연결될 때마다, 그리고 바뀔 때 알린다
     * ({@code input.KeyboardLayout#xkb}). 아직 모르면 null: 게스트의 배열을 건드리지 않는다
     */
    private volatile String keyboardLayout;
    /** 떠 있는 데스크탑에 배열을 넣는 일은 한 번에 하나: 잇달아 바꿀 때 앞의 것이 나중에 덮지 않게 */
    private final Object layoutLock = new Object();
    /** 모니터의 앞: 확장의 모니터 앱의 실행 표시, 데스크탑이면 빈 글. 컴포지터가 그 표시를 가진 창만 보인다 */
    private volatile String front = "";
    /** 창이 떴다고 알린 앞. 박자 스레드만 쓴다 */
    private String frontTold = "";
    /** 데스크탑을 바라나, Surface 를 쥐고 있나. lock */
    private boolean desktopWanted = true, attached;
    /** 컴포지터 박자를 어디서 받을지 (ADR-0019). 디버그 명령으로 바꾸고 이 프로세스의 설정 파일에 남는다 */
    private PaceSetting pace;
    private float outHz;
    private static final String PACE_PREFS = "gui-pace", PACE_KEY = "pace";

    /** 게스트 커서 그림과 데스크탑 복사를 받을 메인 프로세스의 Binder. 연결마다 GuiClient 가 새로 준다 */
    private volatile IBinder cursorWatcher;
    /** 받는 쪽이 바뀌었다: 지금 그림을 serial 과 상관없이 한 번 보낸다 */
    private volatile boolean cursorResend;
    /** 데스크탑 클립보드에 넣을 폰 클립보드 글. 컴포지터가 뜨기 전에 오면 뜰 때 넣는다. lock */
    private String clipboard;
    /** 아래 둘은 박자 스레드만 쓴다 */
    private int cursorSent;
    private int[] cursorSnap;

    private final Binder binder = new Binder() {
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
            try {
                switch (code) {
                    case T_SURFACE: {
                        Surface s = data.readInt() != 0 ? Surface.CREATOR.createFromParcel(data) : null;
                        int w = data.readInt(), h = data.readInt();
                        float wantedHz = data.readFloat(), activeHz = data.readFloat();
                        attach(s, w, h, new OutputRefresh(wantedHz, activeHz));
                        return true;
                    }
                    case T_REFRESH: guestRefresh(data.readFloat()); return true;
                    case T_PHONE_OUTPUT: setPhoneOutput(data.readString()); return true;
                    case T_PHONE_SURFACE: {
                        Surface ps = data.readInt() != 0 ? Surface.CREATOR.createFromParcel(data) : null;
                        WaylandCompositor.nativeSetPhoneSurface(ps != null && ps.isValid() ? ps : null);
                        return true;
                    }
                    case T_PHONE_DOWN: if (started) WaylandCompositor.nativeSendPhoneTouch(0, data.readInt(), data.readInt()); return true;
                    case T_PHONE_UP: if (started) WaylandCompositor.nativeSendPhoneTouch(1, data.readInt(), data.readInt()); return true;
                    case T_PHONE_MOVE: if (started) WaylandCompositor.nativeSendPhoneTouch(2, data.readInt(), data.readInt()); return true;
                    case T_CLEAR: detach(); return true;
                    case T_MOVE: if (started) WaylandCompositor.nativeSendSceneInput(SCENE_MOVE, data.readInt(), data.readInt()); return true;
                    case T_BUTTON: if (started) WaylandCompositor.nativeSendSceneInput(SCENE_BUTTON, data.readInt(), data.readInt()); return true;
                    case T_AXIS: if (started) WaylandCompositor.nativeSendSceneInput(SCENE_AXIS, data.readInt(), data.readInt()); return true;
                    case T_KEY: if (started) WaylandCompositor.nativeSendKey(data.readInt(), data.readInt()); return true;
                    case T_QUIT: quit(); return true;
                    case T_CMD: runCmd(data.readString()); return true;
                    case T_OPEN: openBrowser(data.readString()); return true;
                    case T_CURSOR_WATCH: {
                        cursorWatcher = data.readStrongBinder();
                        cursorResend = true;
                        // 새로 붙은 메인은 앞과 데스크탑을 처음 값으로 안다. 다르면 이 뒤에 오는 원하는 상태가 바꾼다 (GuiLink)
                        setFront("");
                        setDesktopWanted(true);
                        sendPhoneState(true);   // 데스크탑이 떴다는 말보다 먼저: 메인이 그 말을 듣고 둘째 출력이 있는지 본다
                        // 메인 프로세스가 새로 붙었다 (다시 떴을 수 있다): 이미 뜬 데스크탑이면 알린다. 안 뜬 것은 뜰 때 알린다
                        if (desktop.up()) sendDesktopState(DESKTOP_UP);
                        return true;
                    }
                    case T_PACE: setPace(data.readString()); return true;
                    // 기준 화면이 모니터로 걸렸는지: 상태는 메인 프로세스의 MonitorPacesetter 만 안다 (이 서비스는 :wayland)
                    case T_PACESETTER: WaylandCompositor.nativeSetPacesetterMonitor(data.readInt() != 0); return true;
                    case T_INSTALLED: desktop.installed(); return true;
                    case T_CLIPBOARD: setClipboard(data.readString()); return true;
                    case T_KEYBOARD_LAYOUT: setKeyboardLayout(data.readString()); return true;
                    case T_AUDIO: { String t = data.readString(); audioTarget = t; AudioOut a = audio; if (a != null) a.setTarget(t); return true; }
                    case T_GUEST_VOLUME: { int v = data.readInt(); guestVolume = v; AudioOut a = audio; if (a != null) a.guestVolume(v); return true; }
                    case T_FRONT: setFront(data.readString()); return true;
                    case T_DESKTOP: setDesktopWanted(data.readInt() != 0); return true;
                    case T_COMMIT: {
                        if (!front.isEmpty()) { WaylandCompositor.textInputCommit(data.readString()); return true; }
                        // 한글은 데스크탑 안 pocketop-ime 로 (ADR-0008). 컴포지터 text-input 으로 넣던 것은 없앤 브라우저 타일 길
                        imeSend('C', data.readString());
                        return true;
                    }
                    case T_PREEDIT: {
                        String t = data.readString();
                        if (!front.isEmpty()) {   // 확장의 모니터 앱은 KWin 밖이라 pocketop-ime 가 닿지 않는다: 컴포지터의 text-input 으로
                            WaylandCompositor.textInputPreedit(t == null ? "" : t, t == null ? 0 : t.getBytes(java.nio.charset.StandardCharsets.UTF_8).length);
                            return true;
                        }
                        imeSend('P', t == null ? "" : t);
                        return true;
                    }
                    case T_AWAIT_FIELD: imeSend('F', ""); return true;
                }
            } catch (Throwable t) {
                Log.e(TAG, "transact " + code, t);
            }
            try { return super.onTransact(code, data, reply, flags); } catch (android.os.RemoteException e) { return false; }
        }
    };

    /**
     * 컴포지터와 데스크탑을 쥔 인스턴스. 프로세스에 하나다: 메인 프로세스가 죽으면 안드로이드가 이 서비스를 없애고, 다시 뜬 메인이 묶으면
     * 같은 프로세스에 새 인스턴스를 만든다. 컴포지터와 데스크탑은 그동안에도 돌고 있으므로 새 인스턴스는 처음 것을 내준다.
     * 저마다 쥐면 주인이 둘이 되어 서로의 데스크탑을 죽인다 (F-62). 메인 스레드
     */
    @android.annotation.SuppressLint("StaticFieldLeak")   // 일부러: 이 프로세스가 끝날 때까지 산다
    private static GuiService holder;

    @Override public IBinder onBind(Intent intent) {
        if (holder == null) holder = this;
        else if (holder != this) Log.i(TAG, "메인 프로세스가 다시 붙음: 돌던 컴포지터와 데스크탑을 잇는다");
        return holder.binder;
    }

    /** 묶은 쪽이 없어졌다. 메인이 죽었으면 Surface 도 죽었는데 거두라는 말이 오지 않는다: 여기서 놓고, 데스크탑은 둔다 */
    @Override public void onDestroy() {
        if (holder != null) holder.detach();
        super.onDestroy();
    }

    File runtimeDir() { return new File(getFilesDir(), ".wayland-rt"); }

    // ================= 폰 출력 (폰 화면을 데스크탑의 둘째 출력으로) =================
    private static final String PHONE_PREFS = "gui-phone-output", PHONE_KEY = "size";

    /** 지금 데스크탑을 출력 둘로 띄웠다 */
    private volatile boolean phoneDesk;
    /** 메인 프로세스에 마지막으로 알린 상태. 새로 붙은 메인은 {@link #PHONE_ABSENT} 로 안다 (this) */
    private int phoneTold = PHONE_ABSENT;

    /**
     * 메인 프로세스가 넘긴 폰 출력의 크기를 컴포지터에 넣고 이 프로세스의 설정 파일에 남긴다: 다음에 데스크탑을 띄울 때 메인의 말보다
     * 먼저 알아야 KWin 을 출력 둘로 띄우고 둘째 창을 알아본다 ({@link #phoneOutputKnown}). 메인은 폰 출력을 켤 때만 넘긴다
     *
     * @param spec "너비 높이" (게스트 픽셀). 꼴이 틀리면 버린다
     */
    private void setPhoneOutput(String spec) {
        int[] v = phoneSpec(spec);
        if (v == null) { Log.w(TAG, "폰 출력: 모르는 크기 '" + spec + "'"); return; }
        WaylandCompositor.nativeSetPhoneOutput(v[0], v[1]);
        android.content.SharedPreferences p = getSharedPreferences(PHONE_PREFS, MODE_PRIVATE);
        String now = v[0] + " " + v[1];
        // commit: 처음 켤 때는 바로 뒤에 이 프로세스를 내린다. apply 는 디스크에 쓰기 전에 돌아온다
        if (!now.equals(p.getString(PHONE_KEY, null)) && !p.edit().putString(PHONE_KEY, now).commit())
            Log.w(TAG, "폰 출력: 크기를 저장하지 못함");
    }

    /** @return 글을 너비와 높이로. 꼴이 틀리면 null */
    private static int[] phoneSpec(String spec) {
        if (spec == null || !spec.matches("[1-9][0-9]{0,4} [1-9][0-9]{0,4}")) return null;
        String[] f = spec.split(" ");
        return new int[] {Integer.parseInt(f[0]), Integer.parseInt(f[1])};
    }

    /**
     * 남겨 둔 폰 출력의 크기를 컴포지터에 넣는다 (컴포지터를 띄우기 전과 데스크탑을 띄우기 전에).
     *
     * @return 폰 출력을 한 번이라도 켠 적이 있어 크기를 알면 true: 데스크탑을 출력 둘로 띄운다
     */
    private boolean phoneOutputKnown() {
        int[] v = phoneSpec(getSharedPreferences(PHONE_PREFS, MODE_PRIVATE).getString(PHONE_KEY, null));
        if (v == null) return false;
        WaylandCompositor.nativeSetPhoneOutput(v[0], v[1]);
        return true;
    }

    /**
     * 폰 출력의 상태가 바뀌었으면 메인 프로세스에 알린다. 박자 스레드가 박자마다, 데스크탑을 띄우는 스레드가 띄울 때,
     * Binder 스레드가 메인이 붙을 때 부른다. 폰 출력을 켠 적이 없으면 정수 하나를 견주고 끝난다
     *
     * @param fresh 메인이 새로 붙었다: 앞에 알린 것은 없던 것으로 친다
     */
    private synchronized void sendPhoneState(boolean fresh) {
        if (fresh) phoneTold = PHONE_ABSENT;
        int state = phoneDesk ? WaylandCompositor.nativePhoneState() : PHONE_ABSENT;
        if (state == phoneTold) return;
        IBinder to = cursorWatcher;
        if (to == null) return;
        Parcel d = Parcel.obtain();
        try {
            d.writeInt(state);
            if (to.transact(T_PHONE_STATE, d, null, IBinder.FLAG_ONEWAY)) phoneTold = state;
        } catch (Exception e) {   // 메인 프로세스가 죽었다: 새로 붙을 때 다시 알린다
            Log.w(TAG, "폰 출력 상태 알림 실패", e);
            if (cursorWatcher == to) cursorWatcher = null;
        } finally { d.recycle(); }
    }

    private void attach(Surface s, int w, int h, OutputRefresh hz) {
        synchronized (lock) {
            if (s == null || !s.isValid()) return;
            if (!started) {
                File rt = runtimeDir();
                rt.mkdirs();
                copyAsset("wayland/keymap.xkb", new File(rt, "keymap.xkb"));
                File logs = new File(getFilesDir(), "gui");
                logs.mkdirs();
                try { Os.setenv("DD_WAYLAND_LOG", new File(logs, "wayland.log").getPath(), true); } catch (Exception ignored) { }
                WaylandCompositor.nativeSetScaleMode(1, 0);
                WaylandCompositor.nativeSetOutputSize(w, h);
                phoneOutputKnown();   // 폰 출력을 켠 적이 있으면 그 크기를 먼저: 컴포지터가 KWin 의 둘째 창을 알아본다
                // 게스트에는 모니터가 지금 도는 주사율을 알린다. DroidDeck(CompositorHost.pace)은 한 값을 이 알림과 아래의
                // 요청(nativeSetLayerFrameRate) 둘 다에 쓰지만 우리는 가른다: 삼성이 외부 모니터를 60Hz 에 묶어(F-01) 요청한 120 은
                // 이뤄지지 않고, 그 값을 알리면 중첩 KWin 이 60Hz 모니터에 120fps 로 그려 절반이 버려진다 (F-26)
                WaylandCompositor.nativeSetOutputRefreshRate(hz.guestHz);
                // 버퍼를 바로 돌려준다 (DroidDeck 은 제한이 없으면 -1 = FPS_UNPACED 를 준다).
                // 안 주면 반납을 화면 주기마다 한 장씩 미뤄서, 반납을 기다리지 않는 클라이언트(KWin)의
                // 대기열이 끝없이 길어졌다: 버퍼당 4.8초, KWin GPU 메모리 8GB → 할당 실패·창 강제 종료.
                // 커밋 즉시 그리기(render-on-commit)도 이 모드에서만 켜진다.
                WaylandCompositor.nativeSetFpsLimit(-1);
                // zero-copy: 게스트 DD-Turnip(≥0.9)이 그릴 버퍼를 컴포지터가 화면용(gralloc)으로 만들어 주고,
                // 그 버퍼를 복사 없이 화면 레이어에 바로 올린다 (DroidDeck PR #2905, 0.7.11). 기본값이 꺼짐이라 켜야 한다
                WaylandCompositor.nativeSetZeroCopy(true);
                WaylandCompositor.nativeSetDisplayBufferDriver(true);
                // 컴포지터 GPU 드라이버: Turnip(adrenotools) — Qualcomm 드라이버는 게스트 dmabuf 를 못 받는다
                // Adreno 가 아니면 폰의 Vulkan 드라이버로 (DroidDeck 과 같은 갈래, 결정 6)
                File drv = io.github.gjaku1031.pocketop.capability.Gpu.turnip() ? installTurnip() : null;
                WaylandCompositor.nativeStartWithSurface(s, rt.getPath(), drv == null ? null : drv.getPath() + "/",
                        drv == null ? null : "vulkan.ad07xx.so", getApplicationInfo().nativeLibraryDir, true);
                outW = w; outH = h;
                started = true;
                // 데스크탑 복사 → 메인 프로세스의 ClipboardHub 가 폰 클립보드에 넣는다
                WaylandCompositor.setClipboardListener(this::sendGuestClipboard);
                if (clipboard != null) WaylandCompositor.setClipboardText(clipboard);
                // 모니터 주사율을 SurfaceFlinger 에 요청 (DroidDeck CompositorHost.pace 와 같음).
                // 안 하면 120Hz 모니터도 '원하는 화면이 없다'며 60Hz 로 돌고, 박자는 폰 화면 것이라 1초에 한 번꼴로 프레임이 밀렸다
                WaylandCompositor.nativeSetLayerFrameRate(hz.wantedHz);
                outHz = hz.wantedHz;
                applyPace();
                startVsync();
                Log.i(TAG, "컴포지터 시작 " + w + "x" + h + " " + hz + ", 박자 " + pace);
            } else {
                if (w != outW || h != outH) { WaylandCompositor.nativeResizeOutput(w, h); outW = w; outH = h; }
                WaylandCompositor.nativeSetSurface(s);
                WaylandCompositor.nativeSetOutputRefreshRate(hz.guestHz);
                WaylandCompositor.nativeSetLayerFrameRate(hz.wantedHz);
                // 모니터 모드가 바뀌었으면 모니터 시계를 처음부터 다시 잰다
                if (hz.wantedHz != outHz) { outHz = hz.wantedHz; applyPace(); }
            }
            attached = true;
            if (!front.isEmpty()) soundForProgram();
            if (desktopWanted) desktop.surface(true);   // 새 Surface 는 새 기회: 그만뒀던 데스크탑도 다시 띄운다 (모니터를 다시 꽂음, 데스크탑 타일)
            if (desktopThread == null) {
                desktopThread = new Thread(desktop, "pocketop-gui-desktop");
                desktopThread.start();
            }
        }
    }

    /** 모니터의 앞을 바꾼다. 데스크탑 없이 뜨는 프로그램도 소리를 내야 하므로 소리 서버도 띄운다 */
    private void setFront(String run) {
        front = run == null ? "" : run;
        WaylandCompositor.nativePocketopFront(front);
        synchronized (lock) { if (attached && !front.isEmpty()) soundForProgram(); }
    }

    private void soundForProgram() { new Thread(this::startPulse, "pocketop-gui-sound").start(); }

    /** 데스크탑을 바라나. 바라지 않으면 떠 있는 데스크탑을 내린다. 컴포지터는 남는다 */
    private void setDesktopWanted(boolean on) {
        synchronized (lock) {
            if (on == desktopWanted) return;
            desktopWanted = on;
            if (on) {
                if (attached) desktop.surface(true);
                return;
            }
        }
        Log.i(TAG, "데스크탑만 내림");
        Process p = desktop.stop();
        if (p != null) new Thread(() -> {
            try { end(p); } catch (InterruptedException ignored) { }
        }, "pocketop-gui-desktop-stop").start();
    }

    /** 끝내 달라고 하고, 3초 뒤에도 있으면 죽인다 */
    private static void end(Process p) throws InterruptedException {
        p.destroy();
        if (!p.waitFor(3, java.util.concurrent.TimeUnit.SECONDS)) p.destroyForcibly();
    }

    /** 앞으로 낸 프로그램의 창이 떴으면 메인 프로세스에 한 번 알린다: 모니터의 '띄우는 중' 안내를 걷는다. 박자 스레드 */
    private void sendFrontShown() {
        if (front.isEmpty()) { frontTold = ""; return; }
        String shown = WaylandCompositor.nativePocketopFrontShown();
        if (shown.equals(frontTold)) return;
        IBinder to = cursorWatcher;
        if (to == null) return;
        Parcel d = Parcel.obtain();
        try {
            d.writeString(shown);
            if (shown.isEmpty() || to.transact(T_FRONT_SHOWN, d, null, IBinder.FLAG_ONEWAY)) frontTold = shown;
        } catch (Exception e) {   // 메인 프로세스가 죽었다: 새로 붙은 쪽은 앞을 처음부터 다시 정한다
            Log.w(TAG, "앞의 창 알림 실패", e);
            if (cursorWatcher == to) cursorWatcher = null;
        } finally { d.recycle(); }
    }

    /** 폰 클립보드 글을 데스크탑 클립보드로. 같은 글 거르기는 메인의 ClipRelay 와 컴포지터(wl_clipboard.c)가 한다 */
    private void setClipboard(String text) {
        synchronized (lock) {
            clipboard = text;
            if (started && text != null) WaylandCompositor.setClipboardText(text);
        }
    }

    /**
     * 데스크탑에서 복사한 글을 메인 프로세스로. 컴포지터 스레드에서 불린다. 받는 곳은 커서 그림과 같은 Binder (연결마다 새로).
     * 글 내용은 로그에 쓰지 않는다
     */
    private void sendGuestClipboard(String text, boolean secret) {
        IBinder to = cursorWatcher;
        if (to == null || text == null) { Log.w(TAG, "데스크탑 복사: 받을 메인 프로세스가 없어 버림"); return; }
        byte[] utf8 = text.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        Parcel d = Parcel.obtain();
        try {
            d.writeByteArray(utf8);
            d.writeInt(secret ? 1 : 0);
            to.transact(T_GUEST_CLIPBOARD, d, null, IBinder.FLAG_ONEWAY);
        } catch (Exception e) {   // 큰 글이면 TransactionTooLargeException (oneway 버퍼 한도)
            Log.w(TAG, "데스크탑 복사 " + utf8.length + "바이트를 메인 프로세스에 넘기지 못함: " + e.getClass().getSimpleName());
        } finally { d.recycle(); }
    }

    /**
     * 모니터가 도는 주사율이 바뀌었다 (Surface 는 그대로): 게스트에 알린 주사율만 따라간다 (F-26). 메인의 도는 주사율 module 이
     * 박자를 잰 뒤에 알린다 (경주로 120Hz 에 붙은 모니터는 처음에 모드의 60, 잰 뒤 119.998)
     */
    private void guestRefresh(float activeHz) {
        synchronized (lock) {
            if (!started) return;
            float hz = OutputRefresh.guest(activeHz);
            WaylandCompositor.nativeSetOutputRefreshRate(hz);
            Log.i(TAG, "게스트에 알린 주사율 " + hz + "Hz (모니터가 도는 주사율이 바뀜)");
        }
    }

    /**
     * 박자 설정을 컴포지터에 넘긴다 (lock 을 쥐고). 꺼져 있어도 넘겨야 모니터 표시 시각을 재서 wayland.log 의 pace 줄을 쓴다.
     * 폰 박자(startVsync 의 Choreographer)는 그대로 돈다: 모니터 박자가 돌 때 넘기지 않는 것은 네이티브가 정한다.
     */
    private void applyPace() {
        if (pace == null) pace = PaceSetting.restore(getSharedPreferences(PACE_PREFS, MODE_PRIVATE).getString(PACE_KEY, null));
        WaylandCompositor.nativeSetMonitorPace(pace.mode, pace.offsetUs, outHz > 0 ? outHz : 60f);
    }

    /** 디버그: debug pace raw [초] [기다림초] (docs/DEBUGGING.md, F-24). 박자·fence 사건을 files/gui/pace-raw.tsv 에 쓴다 */
    private void recordPace(String text) {
        PaceSetting.Raw r = PaceSetting.Raw.parse(text);
        if (r == null) {
            Log.w(TAG, "박자: 모르는 값 '" + text + "' (raw [초 1~" + PaceSetting.Raw.MAX_SECONDS + "] [기다림초 0~" + PaceSetting.Raw.MAX_WAIT + "])");
            return;
        }
        synchronized (lock) {
            if (!started) { Log.w(TAG, "박자: " + r + " — 컴포지터가 떠 있지 않아 기록하지 않음"); return; }
            File out = new File(new File(getFilesDir(), "gui"), "pace-raw.tsv");
            boolean ok = WaylandCompositor.nativeRecordMonitorPace(r.seconds, r.waitSeconds, out.getPath());
            Log.i(TAG, "박자: " + r + (ok ? " → " + out.getPath() : " — 시작하지 못함 (이미 기록 중이면 끝난 뒤 다시)"));
        }
    }

    /** 디버그: debug pace off|on [오프셋us]|commit [오프셋us] (docs/DEBUGGING.md). 다시 떠도 남는다. raw 는 recordPace 로 */
    private void setPace(String text) {
        if (PaceSetting.Raw.is(text)) { recordPace(text); return; }
        PaceSetting p = PaceSetting.parse(text);
        if (p == null) { Log.w(TAG, "박자: 모르는 값 '" + text + "' (off | on [오프셋us] | commit [오프셋us] | raw [초] [기다림초])"); return; }
        synchronized (lock) {
            pace = p;
            // commit: 측정하다 :wayland 프로세스가 죽어도 다시 뜰 때 같은 박자여야 한다 (apply 는 디스크에 쓰기 전에 돌아온다)
            if (!getSharedPreferences(PACE_PREFS, MODE_PRIVATE).edit().putString(PACE_KEY, p.toString()).commit())
                Log.w(TAG, "박자: 설정을 저장하지 못함 — 컴포지터가 다시 뜨면 앞의 값으로 돌아간다");
            if (started) applyPace();
            Log.i(TAG, "박자: " + p + (started ? "" : " (컴포지터가 뜰 때 적용)"));
        }
    }

    /** assets/graphics_driver/turnip25.1.0 → filesDir/graphics_driver/turnip25.1.0 (크기가 다를 때만) */
    private File installTurnip() {
        File dir = new File(getFilesDir(), "graphics_driver/turnip25.1.0");
        try {
            dir.mkdirs();
            for (String n : new String[]{"meta.json", "vulkan.ad07xx.so"}) {
                File f = new File(dir, n);
                long size;
                try (android.content.res.AssetFileDescriptor fd = getAssets().openFd("graphics_driver/turnip25.1.0/" + n)) { size = fd.getLength(); }
                catch (Exception e) { size = -1; }
                if (f.isFile() && (size < 0 || f.length() == size)) continue;
                copyAsset("graphics_driver/turnip25.1.0/" + n, f);
            }
            new File(dir, "temp").mkdirs();
            return new File(dir, "vulkan.ad07xx.so").isFile() ? dir : null;
        } catch (Exception e) {
            Log.w(TAG, "Turnip 설치 실패", e);
            return null;
        }
    }

    /** 게스트의 데스크탑 프로그램들 ({@link GuestScripts#DESKTOP}): 켤 때마다 최신으로 쓴다 */
    private void writeDesktopScripts() {
        for (String dir : new String[] {"usr/local/bin", "usr/local/share/applications", "usr/local/share/mime/packages"}) new File(LinuxRuntime.root(), dir).mkdirs();
        for (GuestScripts.Script g : GuestScripts.DESKTOP) {
            File f = new File(LinuxRuntime.root(), g.at());
            copyAsset("linux/" + g.asset(), f);
            f.setExecutable(true, false);
        }
    }

    /** 디버그: 게스트 명령을 앱과 같은 조건(데스크탑과 같은 환경)에서 돌려 gui/cmd.log 에 */
    private void runCmd(String cmd) {
        new Thread(() -> {
            try {
                ProcessBuilder pb = LinuxRuntime.process("/usr/bin/bash", "-c", cmd);
                guestEnv(pb);
                pb.redirectErrorStream(true);
                pb.redirectOutput(new File(new File(getFilesDir(), "gui"), "cmd.log"));
                int code = pb.start().waitFor();
                Log.i(TAG, "명령 끝 " + code + ": " + io.github.gjaku1031.pocketop.log.Masked.of(cmd));
            } catch (Exception e) {
                Log.w(TAG, "명령 실패", e);
            }
        }, "pocketop-gui-cmd").start();
    }

    // ================= 게스트 브라우저를 앞으로. 무엇이 기본 브라우저인지는 KDE 설정을 따른다 =================
    /** 데스크탑이 뜨기를 기다리는 주소 */
    private final java.util.ArrayDeque<String> browserUrls = new java.util.ArrayDeque<>();
    private boolean browserWaiting;
    /** 받은 요청 수: 앞으로 가져오는 동안 새 요청이 왔는지 본다 (lock) */
    private int browserRequests;
    /** 데스크탑을 기다리는 상한: 넘으면 쥔 주소를 버린다 (데스크탑이 끝내 안 뜰 때 쌓이지 않게) */
    private static final long BROWSER_WAIT_MS = 10 * 60_000;
    /** pocketop-toggle front 의 상한 (창을 기다리는 10초 + D-Bus 몇 번) */
    private static final long BROWSER_FRONT_MS = 20_000;

    /**
     * 게스트의 기본 브라우저를 데스크탑 맨 앞에 최대화해 둔다. url 이 있으면 먼저 그 주소를 새 탭으로 (게스트가 연 주소, ADR-0031 결정 7).
     * 브라우저는 데스크탑(중첩 KWin 의 wayland-1) 안에서만 뜬다: 데스크탑이 아직 없으면 뜰 때까지 쥐었다가 연다.
     * 데스크탑은 모니터 앱을 데스크탑으로 바꿀 때 뜬다 (attach). 주소는 셸을 거치지 않고 인자로 넘긴다.
     * 끝나면(실패도) 메인 프로세스에 알린다 ({@link #T_BROWSER_SHOWN}): 모니터의 "띄우는 중" 안내를 걷는다
     */
    private void openBrowser(String url) {
        boolean front = url == null || url.isEmpty();
        if (!front && !io.github.gjaku1031.pocketop.web.WebUrls.allowed(url)) { Log.w(TAG, "브라우저에 열지 않는 주소"); url = null; }
        synchronized (lock) {
            if (url != null && !url.isEmpty()) browserUrls.add(url);
            browserRequests++;
            if (browserWaiting) return;
            browserWaiting = true;
        }
        new Thread(this::flushBrowser, "pocketop-gui-browser").start();
    }

    private void flushBrowser() {
        File sock = new File(runtimeDir(), "wayland-1");
        long until = android.os.SystemClock.elapsedRealtime() + BROWSER_WAIT_MS;
        boolean logged = false;
        while (true) {
            // 파일만 보면 안 된다: 앞 KWin 이 남긴 소켓 파일이 있어도 새 KWin 이 아직 받지 않으면 브라우저가
            // "Failed to connect to Wayland display: Connection refused" 로 바로 끝난다 (폰 확인 11-30).
            if (desktop.running() && sock.exists() && answers(sock)) break;
            if (!logged) { Log.i(TAG, "브라우저: 데스크탑이 뜨면 연다"); logged = true; }
            if (android.os.SystemClock.elapsedRealtime() > until) {
                synchronized (lock) { Log.w(TAG, "데스크탑이 뜨지 않아 브라우저 주소 " + browserUrls.size() + "개를 버림"); browserUrls.clear(); browserWaiting = false; }
                sendBrowserShown(false);
                return;
            }
            try { Thread.sleep(250); } catch (InterruptedException e) { return; }
        }
        while (true) {
            int seen;
            java.util.List<String> urls = new java.util.ArrayList<>();
            synchronized (lock) { seen = browserRequests; urls.addAll(browserUrls); browserUrls.clear(); }
            for (String url : urls) {
                // 브라우저가 이미 떠 있으면 새 프로세스는 주소를 그쪽에 새 탭으로 넘기고 바로 끝난다. 없으면 이 프로세스가 데스크탑 안에 창을 연다
                if (inDesktop("/usr/local/bin/pocketop-browser", url) != null) Log.i(TAG, "브라우저에 엶: " + io.github.gjaku1031.pocketop.web.WebUrls.forLog(url));
            }
            // 창이 없으면 띄우고(막 띄운 브라우저면 창을 기다린다), 있으면 맨 앞에 최대화 (guest/assets/linux/pocketop-toggle.sh front)
            boolean ok = false;
            Process p = inDesktop("/usr/local/bin/pocketop-toggle", "browser", "front");
            try {
                if (p != null) ok = p.waitFor(BROWSER_FRONT_MS, java.util.concurrent.TimeUnit.MILLISECONDS) && p.exitValue() == 0;
            } catch (InterruptedException e) { return; }
            if (p != null && p.isAlive()) p.destroy();
            Log.i(TAG, "브라우저 앞으로: " + (ok ? "됨" : "못 함 (files/gui/browser.log)"));
            sendBrowserShown(ok);
            synchronized (lock) {
                if (browserRequests == seen && browserUrls.isEmpty()) { browserWaiting = false; return; }
            }
        }
    }

    /** 데스크탑(wayland-1) 안에서 게스트 프로그램 하나를 띄운다 (출력은 files/gui/browser.log). 못 띄우면 null */
    private Process inDesktop(String... cmd) {
        try {
            ProcessBuilder pb = LinuxRuntime.process("/usr/bin/bash", cmd);
            guestEnv(pb);
            pb.environment().put("WAYLAND_DISPLAY", "wayland-1");
            pb.redirectErrorStream(true);
            pb.redirectOutput(ProcessBuilder.Redirect.appendTo(new File(new File(getFilesDir(), "gui"), "browser.log")));
            return pb.start();
        } catch (Exception e) {
            Log.w(TAG, "게스트 브라우저 명령 실패: " + cmd[0], e);
            return null;
        }
    }

    /** 메인 프로세스에 브라우저 앞으로가 끝났음을. 받는 쪽이 없으면(연결 전) 그만 */
    private void sendBrowserShown(boolean ok) {
        IBinder to = cursorWatcher;
        if (to == null) return;
        Parcel d = Parcel.obtain();
        try {
            d.writeInt(ok ? 1 : 0);
            to.transact(T_BROWSER_SHOWN, d, null, IBinder.FLAG_ONEWAY);
        } catch (Exception e) {
            Log.w(TAG, "브라우저 앞으로 알림 실패", e);
        } finally { d.recycle(); }
    }

    /** {@code wl_display.sync}: 물체 1, opcode 0 과 길이 12, 새 콜백 2 (리틀 엔디언). 컴포지터가 처리하면 콜백의 답이 온다 */
    private static final byte[] WL_SYNC = {1, 0, 0, 0, 0, 0, 12, 0, 2, 0, 0, 0};
    private static final int WL_ANSWER_MS = 2_000;

    /**
     * 데스크탑이 떠 있는지 본다 (중첩 KWin 이 wayland-1 에서 답하는지). 컴포지터 밖의 프로세스에서도 부른다. 멈춘 KWin 이면 2초 걸리니 뒷 스레드에서.
     *
     * @return 소켓이 있고 답하면 true
     */
    public static boolean desktopListening() {
        File sock = LinuxRuntime.guestRun("wayland-1");
        return sock.exists() && answers(sock);
    }

    /**
     * 그 Wayland 소켓의 컴포지터가 답하는지. 연결만 해 보면 안 된다: wayland-1 을 여는 것은 kwin_wayland_wrapper 라
     * KWin 이 뜨기 전이나 멈춘 뒤에도 연결은 된다
     */
    private static boolean answers(File sock) {
        android.net.LocalSocket s = new android.net.LocalSocket();
        try {
            s.connect(new android.net.LocalSocketAddress(sock.getPath(), android.net.LocalSocketAddress.Namespace.FILESYSTEM));
            s.setSoTimeout(WL_ANSWER_MS);
            s.getOutputStream().write(WL_SYNC);
            return s.getInputStream().read() >= 0;
        } catch (java.io.IOException e) {
            return false;
        } finally {
            try { s.close(); } catch (java.io.IOException ignored) { }
        }
    }

    /** 게스트 GUI 앱 환경 (Wayland, 소리, 한글) */
    private void guestEnv(ProcessBuilder pb) {
        java.util.Map<String, String> e = pb.environment();
        LinuxRuntime.bindPhoneFiles(e);
        // 파일 관리자 옆 목록의 폰 폴더: pocketop-desktop.sh 가 이 이름으로 넣고, 꺼져 있어 비었으면 뺀다 (pocketop-phone-place)
        e.put("POCKETOP_PHONE_PLACE", io.github.gjaku1031.pocketop.phonefiles.PhoneFiles.on(this)
                ? io.github.gjaku1031.pocketop.text.Texts.get(io.github.gjaku1031.pocketop.R.string.phone_files_place) : "");
        e.put("XDG_RUNTIME_DIR", "/run/pocketop");
        e.put("WAYLAND_DISPLAY", "wayland-0");
        e.put("XDG_SESSION_TYPE", "wayland");
        e.put("GDK_BACKEND", "wayland");
        // 기기 언어. KDE 는 pocketop-desktop.sh 가 이 값을 설정 파일에 옮겨 쓴다. 떠 있는 데스크탑은 다시 띄울 때 바뀐다
        e.put("LANG", io.github.gjaku1031.pocketop.text.GuestLanguage.lang());
        e.put("LANGUAGE", io.github.gjaku1031.pocketop.text.GuestLanguage.language());
        // 데스크톱의 터미널(Konsole)에서 돌린 Pocketop 스크립트는 영어로 찍게 (결정 128). GUI 글(트레이·kdialog)은 LANG 을 따른다
        e.remove(io.github.gjaku1031.pocketop.text.GuestLanguage.VARIABLE);
        e.put("PULSE_SERVER", "unix:/run/pocketop/pulse-native");
        // 키보드 배열: pocketop-desktop.sh 가 KWin 이 뜨기 전에 KWin 설정에 옮겨 쓴다
        String layout = keyboardLayout;
        if (layout != null) e.put("POCKETOP_KEYBOARD_LAYOUT", layout);
    }

    /**
     * 키보드 배열이 정해졌거나 바뀌었다. 데스크탑이 떠 있으면 바로 바꾼다: 게스트 도우미가 KWin 설정에 쓰고 알린다.
     * 떠 있지 않으면 쥐고만 있다가 다음에 띄울 때 넘긴다 ({@link #guestEnv}): 배열 때문에 게스트 프로세스를 띄우지 않는다.
     */
    private void setKeyboardLayout(String layout) {
        if (layout == null || layout.equals(keyboardLayout)) return;
        boolean first = keyboardLayout == null;
        keyboardLayout = layout;
        Log.i(TAG, "키보드 배열 " + layout + (desktop.up() ? " → 떠 있는 데스크탑에 적용" : first ? "" : " (다음에 데스크탑을 띄울 때)"));
        if (!desktop.up()) return;
        new Thread(() -> {
            synchronized (layoutLock) {
                if (!layout.equals(keyboardLayout)) return;   // 앞의 것을 기다리는 사이 또 바뀌었다: 마지막 값만 넣는다
                try {
                    ProcessBuilder pb = LinuxRuntime.process("/usr/bin/bash", "/usr/local/bin/pocketop-keyboard-layout", "--live", layout);
                    guestEnv(pb);
                    Process p = pb.redirectErrorStream(true).start();
                    String out = new String(GuestFiles.readAll(p.getInputStream()), StandardCharsets.UTF_8).trim();
                    int code = p.waitFor();
                    if (code == 0) Log.i(TAG, "키보드 배열을 데스크탑에 넣음: " + layout);
                    else Log.w(TAG, "키보드 배열을 데스크탑에 넣지 못함: " + layout + " (종료 값 " + code + ") " + out);
                } catch (Exception e) {
                    Log.w(TAG, "키보드 배열을 데스크탑에 넣지 못함: " + layout, e);
                }
            }
        }, "pocketop-keyboard-layout").start();
    }

    private void detach() {
        synchronized (lock) {
            attached = false;
            desktop.surface(false);
            if (!started) return;
            WaylandCompositor.nativeSetSurface(null);
            // 박자를 하나 내 컴포지터가 Surface 를 놓게 깨운다 (다음 Choreographer 박자를 기다리지 않는다).
            // 모니터 박자가 돌고 있으면 네이티브가 이 박자를 넘기지 않지만, 한 주기 안에 모니터 박자가 깨운다.
            // 이 시각은 Choreographer 격자 밖이라 pace 줄의 폰 박자 `빗나감` 에 1 이 잡힐 수 있다 (폰 시계의 주기는 그대로)
            WaylandCompositor.nativeVsync(System.nanoTime());
            WaylandCompositor.nativeWaitSurface(1000);
        }
    }

    private void startVsync() {
        vsyncThread = new HandlerThread("pocketop-gui-vsync", android.os.Process.THREAD_PRIORITY_DISPLAY);
        vsyncThread.start();
        new Handler(vsyncThread.getLooper()).post(() -> {
            Choreographer ch = Choreographer.getInstance();
            if (io.github.gjaku1031.pocketop.capability.Api.android13()) {
                // 프레임 예정 표시 시각·마감·주기까지 넘긴다 (DroidDeck 과 같음)
                ch.postVsyncCallback(new Choreographer.VsyncCallback() {
                    @Override public void onVsync(Choreographer.FrameData data) {
                        Choreographer.FrameTimeline[] lines = data.getFrameTimelines();
                        Choreographer.FrameTimeline line = data.getPreferredFrameTimeline();
                        long period = lines.length > 1 ? lines[1].getExpectedPresentationTimeNanos() - lines[0].getExpectedPresentationTimeNanos() : 0L;
                        // 모니터(follower)는 폰(pacesetter)과 다른 시계라, 폰 타임라인으로 표시 시각을 지정하면 어긋난다 → period 0 = 지정 안 함
                        WaylandCompositor.nativeFrameTimeline(line.getExpectedPresentationTimeNanos(), line.getDeadlineNanos(), 0L);
                        WaylandCompositor.nativeVsync(data.getFrameTimeNanos());
                        sendGuestCursor();
                        sendFrontShown();
                        sendPhoneState(false);
                        ch.postVsyncCallback(this);
                    }
                });
                return;
            }
            ch.postFrameCallback(new Choreographer.FrameCallback() {
                @Override public void doFrame(long t) {
                    WaylandCompositor.nativeVsync(t);
                    sendGuestCursor();
                    sendFrontShown();
                    sendPhoneState(false);
                    ch.postFrameCallback(this);
                }
            });
        });
    }

    /**
     * 게스트 커서 그림이 바뀌었으면 메인 프로세스에 넘긴다 (박자 스레드에서 박자마다).
     * 커서 레이어는 메인 프로세스(MonitorPresentation)에 있고 그림은 이 프로세스의 컴포지터에 있다. 보는 것은 컴포지터의 serial
     * (그림·숨김이 바뀔 때만 는다) 하나라 박자마다 묻는 값은 정수 하나이고, 그림은 바뀔 때만 oneway 로 한 번 보낸다 —
     * 마우스가 움직일 때마다 넘기지 않는다. 컴포지터 스레드에서 바로 알리는 길은 상류 네이티브를 고쳐야 해서 두지 않았다:
     * 늦어도 한 박자다. serial 0 (게스트가 아직 아무것도 정하지 않음)은 보내지 않는다 — 메인은 Pocketop 화살표를 그대로 쓴다
     */
    private void sendGuestCursor() {
        IBinder to = cursorWatcher;
        if (to == null) return;
        int serial = WaylandCompositor.nativeCursorSerial();
        boolean resend = cursorResend;
        if (serial == 0 || (serial == cursorSent && !resend)) return;
        cursorResend = false;
        if (cursorSnap == null) cursorSnap = new int[GuestCursor.SNAPSHOT_INTS];
        int n = WaylandCompositor.nativeCursorSnapshot(cursorSnap);
        if (n < GuestCursor.HEADER) return;
        cursorSent = cursorSnap[0];
        if (!GuestCursor.sendable(cursorSnap, n)) {
            // 머리만 보내되 크기를 0 으로: 메인은 그림을 모르는 것으로 보고 Pocketop 화살표로 돌아간다 (앞 그림이 남지 않게)
            Log.w(TAG, "게스트 커서 그림이 너무 커서 넘기지 않음 " + cursorSnap[2] + "x" + cursorSnap[3]);
            cursorSnap[2] = cursorSnap[3] = 0;
            n = GuestCursor.HEADER;
        }
        Parcel d = Parcel.obtain();
        try {
            d.writeIntArray(java.util.Arrays.copyOf(cursorSnap, n));
            to.transact(T_GUEST_CURSOR, d, null, IBinder.FLAG_ONEWAY);
        } catch (android.os.DeadObjectException e) {
            // 메인 프로세스가 죽음: 새로 연결되면 새 받는 쪽을 준다
            if (cursorWatcher == to) cursorWatcher = null;
        } catch (Exception e) {
            Log.w(TAG, "게스트 커서 그림 보내기", e);
        } finally { d.recycle(); }
    }

    /** 남은 pulseaudio pid 파일 가운데 그 번호가 pulseaudio 가 아닌 것을 지우는 bash 조각 */
    static final String STALE_PULSE_PID = "for f in /tmp/pulse-*/pid \"$HOME\"/.config/pulse/*-runtime/pid; do"
            + " [ -f \"$f\" ] || continue;"
            + " [ \"$(cat /proc/$(cat \"$f\")/comm 2>/dev/null)\" = pulseaudio ] || rm -f \"$f\";"
            + " done;";

    /**
     * 지난 pulseaudio 가 남긴 마이크 fifo 를 지우는 bash 조각 (실기 12-06). module-pipe-source 는 pipe-sink 와 달리 fifo 가 있으면
     * 실패한다 (pulseaudio 16 module-pipe-source.c: {@code mkfifo} 가 EEXIST 여도 {@code goto fail}, pipe-sink 는 EEXIST 를 넘긴다) —
     * .nofail 이라 조용히 'Pocketop 마이크' 소스만 없어진다. 살아 있는 pulseaudio 가 있으면(STALE_PULSE_PID 뒤에도 pid 파일이 남음) 그것의
     * fifo 이므로 두고, fifo 일 때만 지운다. STALE_PULSE_PID 뒤에 붙인다
     */
    static final String STALE_MIC_FIFO = "live=; for f in /tmp/pulse-*/pid \"$HOME\"/.config/pulse/*-runtime/pid; do [ -f \"$f\" ] && live=1; done;"
            + " [ -n \"$live\" ] || { [ -p /run/pocketop/mic.fifo ] && rm -f /run/pocketop/mic.fifo; };";

    @NotShown("게스트 설정 파일의 주석")
    private static final String PULSE_HEAD = "# Pocketop: 게스트 소리 → 파이프 → 앱(AudioTrack) → 고른 스피커\n";

    /** 게스트 PulseAudio: 소리를 /run/pocketop/audio.fifo 로 → AudioOut 이 재생, 폰 마이크는 메인 프로세스의 media.Mic → /run/pocketop/mic.fifo → 소스 pocketop_mic */
    private synchronized void startPulse() {
        Process old = pulse;
        if (old != null && old.isAlive()) return;
        try {
            File conf = new File(LinuxRuntime.root(), GuestScripts.PULSE);
            conf.getParentFile().mkdirs();
            java.nio.file.Files.write(conf.toPath(), (PULSE_HEAD
                    + "load-module module-native-protocol-unix auth-anonymous=1 socket=/run/pocketop/pulse-native\n"
                    // float: 앱(AudioOut)이 게스트 출력 음량만큼 깎인 소리를 되돌려도 잃는 것이 없게 (음량은 폰 미디어 음량 하나, media.VolumeSync)
                    + "load-module module-pipe-sink file=/run/pocketop/audio.fifo sink_name=" + io.github.gjaku1031.pocketop.media.GuestVolume.SINK
                    + " sink_properties=device.description=Pocketop format=float32le rate=48000 channels=2\n"
                    + "set-default-sink pocketop\n"
                    // 폰 마이크: 메인 프로세스의 media.Mic 이 /run/pocketop/mic.fifo 에 쓴다. 게스트 앱이 이 소스를 쓰는 동안만 마이크를 켠다.
                    // .nofail: 이 아래가 실패해도 pulseaudio 가 끝나지 않게 (-n 이라 load-module 하나만 실패해도 데몬째 내려가 소리 내보내기까지 잃는다)
                    + ".nofail\n"
                    + "load-module module-pipe-source file=/run/pocketop/mic.fifo source_name=" + io.github.gjaku1031.pocketop.media.MicDemand.SOURCE
                    + " source_properties='device.description=\"" + Texts.get(R.string.guest_mic_name) + "\"' format=s16le rate=" + io.github.gjaku1031.pocketop.media.MicDemand.RATE + " channels=1\n"
                    + "set-default-source " + io.github.gjaku1031.pocketop.media.MicDemand.SOURCE + "\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
            // bash 를 거쳐 실행: 훅이 RUNPATH(/usr/lib/pulseaudio 등)를 라이브러리 경로에 넣어 준다.
            // 먼저 지난 pulseaudio 의 pid 파일을 지운다: 게스트 /tmp 는 폰 저장소라 재설치 뒤에도 남고, 그 번호를
            // 안드로이드의 남의 프로세스가 쓰면 살아 있나 검사가 EPERM 이라 '이미 돎'으로 보고 새 pulseaudio 가 바로 끝난다.
            // 그 번호가 정말 pulseaudio 일 때만 둔다 (그때는 새 것이 '이미 돎'으로 끝나는 게 맞다)
            // 그다음 지난 pulseaudio 가 남긴 mic.fifo 를 지운다 (STALE_MIC_FIFO: 남아 있으면 'Pocketop 마이크' 소스가 안 생긴다)
            ProcessBuilder pb = LinuxRuntime.process("/usr/bin/bash", "-c", STALE_PULSE_PID + " " + STALE_MIC_FIFO
                    + " exec pulseaudio -n -F /etc/pocketop/pulse.pa --daemonize=no"
                    + " --exit-idle-time=-1 --disable-shm=yes --system=no --realtime=no --high-priority=no --log-target=stderr");
            pb.redirectErrorStream(true);
            pb.redirectOutput(new File(new File(getFilesDir(), "gui"), "pulse.log"));
            pulse = pb.start();
            // 새 pulseaudio 의 출력은 100% 로 뜬다: 지난 음량으로 되돌리면 소리가 커진다. 메인이 새로 읽어 다시 알린다
            guestVolume = io.github.gjaku1031.pocketop.media.VolumeSync.NORM;
            if (audio != null) audio.guestVolume(guestVolume);
            if (audio == null) {
                AudioOut a = new AudioOut(this, new File(runtimeDir(), "audio.fifo"), audioTarget);
                audio = a;
                a.setTarget(audioTarget);   // 만드는 사이에 바뀐 출력
                a.guestVolume(guestVolume);
                a.start();
            }
            Log.i(TAG, "소리 시작");
        } catch (Exception e) {
            Log.e(TAG, "PulseAudio 실행 실패", e);
        }
    }

    /** 게스트 데스크탑 (KDE Plasma, 중첩 KWin) 띄우기. 언제 띄울지는 {@link DesktopOwner} 가 정하고 그 스레드에서 부른다 */
    private final class GuestDesktop implements DesktopOwner.Port {
        @Override public boolean usable() { return io.github.gjaku1031.pocketop.guest.GuestState.read().desktopUsable(); }

        @Override public void sweep() { sweepDesktop(); }

        @Override public Process start() throws Exception {
            File sock = new File(runtimeDir(), "wayland-0");
            for (int i = 0; i < 50 && !sock.exists(); i++) Thread.sleep(100);
            startPulse();
            writeDesktopScripts();
            int w, h;
            synchronized (lock) { w = outW; h = outH; }
            ProcessBuilder pb = LinuxRuntime.process("/usr/bin/bash", "-c", "exec /usr/local/bin/pocketop-desktop " + w + " " + h);
            guestEnv(pb);
            // 폰 출력을 켠 적이 있으면 KWin 을 출력 둘로 (pocketop-desktop.sh). 둘째 출력은 pocketop-phone-output 이 켜고 끈다
            phoneDesk = phoneOutputKnown();
            sendPhoneState(false);
            if (phoneDesk) pb.environment().put("POCKETOP_PHONE_OUTPUT", "1");
            pb.redirectErrorStream(true);
            pb.redirectOutput(new File(new File(getFilesDir(), "gui"), "app.log"));
            Process p = pb.start();
            Log.i(TAG, "데스크탑 시작");
            return p;
        }

        @Override public void started(Process p) { watchDesktopUp(p); }

        @Override public void state(int state) { sendDesktopState(state); }

        @Override public void running(boolean on) { multicast(on); }

        @Override public long now() { return android.os.SystemClock.elapsedRealtime(); }
    }

    /** 데스크탑이 도는 동안 쥐는 Wi-Fi 멀티캐스트 잠금. 데스크탑 스레드만 쓴다 */
    private android.net.wifi.WifiManager.MulticastLock multicastLock;

    /**
     * Wi-Fi 의 멀티캐스트를 받는다·그만 받는다 (ADR-0071). 안드로이드는 화면이 꺼져 있거나 잠금이 없으면 Wi-Fi 칩에서 멀티캐스트를 버린다.
     * @param on 쥐려면 true, 놓으려면 false
     */
    private void multicast(boolean on) {
        try {
            if (multicastLock == null) {
                android.net.wifi.WifiManager wm = getApplicationContext().getSystemService(android.net.wifi.WifiManager.class);
                if (wm == null) return;
                multicastLock = wm.createMulticastLock("pocketop:desktop");
                multicastLock.setReferenceCounted(false);
            }
            if (on) multicastLock.acquire();
            else if (multicastLock.isHeld()) multicastLock.release();
        } catch (SecurityException e) {
            Log.w(TAG, "멀티캐스트 잠금 실패", e);
        }
    }

    /** 남은 데스크탑 프로세스를 끝낸다 ({@link DesktopLeftovers}): 먼저 끝내 달라고 하고, 1초 뒤에도 있으면 죽인다. 3초까지 */
    private static void sweepDesktop() {
        java.nio.file.Path proc = java.nio.file.Paths.get("/proc");
        java.util.List<Integer> left = DesktopLeftovers.find(proc);
        if (left.isEmpty()) return;
        Log.i(TAG, "남은 데스크탑 프로세스 " + left.size() + "개를 치움");
        for (int i = 0; i < 30 && !left.isEmpty(); i++) {
            int signal = i < 10 ? 15 : android.os.Process.SIGNAL_KILL;
            if (i == 0 || i >= 10) for (int pid : left) android.os.Process.sendSignal(pid, signal);
            try { Thread.sleep(100); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
            left = DesktopLeftovers.find(proc);
        }
        if (!left.isEmpty()) Log.w(TAG, "치우지 못한 데스크탑 프로세스 " + left.size() + "개");
    }

    /** 데스크탑을 기다리는 상한 (ms): 이보다 늦으면 메인의 모니터 안내가 이미 '뜨지 않음'이다 (MonitorNotice 90초) */
    private static final long DESKTOP_UP_WAIT_MS = 5 * 60_000;
    /** 데스크탑이 끝난 뒤 다시 띄우기까지 (ms): 게스트 프로그램이 내려가고 소켓이 닫힐 틈 */
    private static final long RELAUNCH_DELAY_MS = 2_000;

    /**
     * 데스크탑(중첩 KWin)이 wayland-1 에서 받기 시작하면 메인 프로세스에 알린다: 모니터의 '띄우는 중' 안내를 걷는다.
     * 소켓 파일만 보면 앞 KWin 이 남긴 것일 수 있어 답을 받아 본다 ({@link #answers})
     */
    private void watchDesktopUp(Process p) {
        new Thread(() -> {
            File sock = new File(runtimeDir(), "wayland-1");
            long until = android.os.SystemClock.elapsedRealtime() + DESKTOP_UP_WAIT_MS;
            while (p.isAlive() && android.os.SystemClock.elapsedRealtime() < until) {
                if (sock.exists() && answers(sock)) {
                    if (!desktop.cameUp(p)) return;
                    Log.i(TAG, "데스크탑 뜸 (wayland-1 받음)");
                    sendDesktopState(DESKTOP_UP);
                    return;
                }
                try { Thread.sleep(250); } catch (InterruptedException e) { return; }
            }
        }, "pocketop-gui-desktop-up").start();
    }

    /** 메인 프로세스에 데스크탑 상태를. 받는 쪽이 없으면(연결 전) 그만: 붙을 때 T_CURSOR_WATCH 에서 다시 알린다 */
    private void sendDesktopState(int state) {
        IBinder to = cursorWatcher;
        if (to == null) return;
        Parcel d = Parcel.obtain();
        try {
            d.writeInt(state);
            to.transact(T_DESKTOP_STATE, d, null, IBinder.FLAG_ONEWAY);
        } catch (Exception e) {
            Log.w(TAG, "데스크탑 상태 알림 실패", e);
        } finally { d.recycle(); }
    }

    /** 데스크탑을 먼저 정상 종료시키고(자식 프로세스까지 정리되게) 이 프로세스를 내린다 */
    private void quit() {
        Log.i(TAG, "종료");
        Process p = desktop.quit();   // 아래에서 데스크탑을 끝낸다: 다시 띄우지 않게
        new Thread(() -> {
            try {
                Process sound = pulse;
                if (sound != null) sound.destroy();
                if (p != null && p.isAlive()) end(p);
                sweepDesktop();   // 세션 맨 위만 끝나고 남은 것: 이 프로세스가 없어지면 치울 곳이 없다
            } catch (InterruptedException ignored) { }
            android.os.Process.killProcess(android.os.Process.myPid());
        }, "pocketop-gui-quit").start();
    }

    // ---- 데스크탑 한글: Pocketop 이 조합한 글자를 게스트 pocketop-ime (KWin 입력기 자리) 로 ----
    private android.net.LocalSocket ime;
    private OutputStream imeOut;
    private InputStream imeIn;

    /** 'C' 의 답을 기다리는 시간. 그동안 뒤따르는 키는 Binder 줄에서 기다린다 */
    private static final int IME_WAIT_MS = 150;
    /** 'C' 를 보내고 아직 읽지 못한 답의 수. 기다리다 지나친 답은 다음 'C' 의 답보다 먼저 온다 */
    private int imeOwed;

    /**
     * 'P' 조합 중 글자, 'C' 완성 글자, 'F' 앱 메뉴의 검색칸 기다리기. 'C' 는 pocketop-ime 의 답(KWin 이 그 글자를 처리했다)을 기다린다: 뒤따르는 키보다 먼저 들어가게.
     * 밀린 답부터 읽는다. 하나만 읽으면 지나친 답을 이번 답으로 알아, 그 뒤로는 기다리지 않고 지나간다
     */
    private synchronized void imeSend(char kind, String text) {
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                if (ime == null) {
                    File f = new File(getFilesDir(), ".wayland-rt/pocketop-ime.sock");
                    android.net.LocalSocket s = new android.net.LocalSocket();
                    s.connect(new android.net.LocalSocketAddress(f.getPath(), android.net.LocalSocketAddress.Namespace.FILESYSTEM));
                    ime = s; imeOut = s.getOutputStream(); imeIn = s.getInputStream();
                    imeOwed = 0;
                }
                imeOut.write((kind + (text == null ? "" : text.replace('\n', ' ')) + "\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
                imeOut.flush();
                if (kind == 'C') {
                    imeOwed++;
                    long until = android.os.SystemClock.elapsedRealtime() + IME_WAIT_MS;
                    try {
                        while (imeOwed > 0) {
                            long left = until - android.os.SystemClock.elapsedRealtime();
                            if (left <= 0) break;
                            ime.setSoTimeout((int) left);
                            int b = imeIn.read();
                            if (b < 0) throw new java.io.IOException("pocketop-ime 가 연결을 닫음");
                            if (b == '\n') imeOwed--;
                        }
                    } catch (java.net.SocketTimeoutException ignored) { }
                }
                return;
            } catch (Exception e) {
                try { if (ime != null) ime.close(); } catch (Exception ignored) { }
                ime = null;
                if (attempt == 1) Log.w(TAG, "pocketop-ime: " + e);
            }
        }
    }

    private void copyAsset(String name, File to) {
        try (InputStream in = getAssets().open(name); OutputStream out = new FileOutputStream(to)) {
            byte[] b = new byte[8192];
            int n;
            while ((n = in.read(b)) > 0) out.write(b, 0, n);
        } catch (Exception e) {
            Log.w(TAG, "asset " + name, e);
        }
    }
}
