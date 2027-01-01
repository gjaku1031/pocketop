package io.github.gjaku1031.pocketop.screen.monitor;

import android.app.Presentation;
import android.graphics.Rect;
import android.os.Bundle;
import android.view.Display;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;

import io.github.gjaku1031.pocketop.headline.PhoneHeadline;
import io.github.gjaku1031.pocketop.screen.phone.PhoneScreenTiles;
import io.github.gjaku1031.pocketop.PocketopActivity;
import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.monitorapp.MonitorApp;
import io.github.gjaku1031.pocketop.monitorapp.MonitorApps;
import io.github.gjaku1031.pocketop.monitorapp.MonitorModes;
import io.github.gjaku1031.pocketop.monitorapp.MonitorNotice;
import io.github.gjaku1031.pocketop.session.Session;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.ui.IdleView;

/**
 * 외부 모니터 전체화면 (ADR-0031 결정 1). 모니터 앱 module({@link MonitorApps})이 정한 앞에 따라:
 *  - 데스크탑: 컴포지터가 그리는 SurfaceView (게스트 브라우저도 그 안). 보일 수 없는 동안은 그 위에 모니터 안내 ({@link MonitorNotice}, IdleView)
 *  - 문라이트: 디코더가 그리는 SurfaceView, 영상이 오기 전에는 그 위에 IdleView 로 상태 글
 * 그 위에 모니터 모달과 구석 알림 ({@link io.github.gjaku1031.pocketop.screen.notice.MonitorModal}): 평소에는 없는 것과 같다.
 * 그 위에 Pocketop 커서 (커서 레이어, 안 될 때 오버레이). 커서를 어디에 어떻게 그릴지는 Pocketop 커서 module({@link PocketopCursor})이 정하고,
 * 이 화면은 상태(Surface 가 생기고 사라짐, 앞 화면과 덮임, 배치)만 알린다.
 */
public class MonitorPresentation extends Presentation {
    /** 모니터 화면의 로그 태그 (만듦은 {@code PocketopActivity.showOnExternal}) */
    public static final String TAG = "PocketopPresentation";
    final PocketopActivity act;
    private final Session session;
    public OverlayView overlay;
    IdleView idle;
    /** 우분투 GUI 앱 화면 (Wayland 컴포지터가 여기에 그린다) */
    android.view.SurfaceView guiView;
    /** 문라이트 영상 (스트림의 디코더가 여기에 그린다). Surface 만 빌려주고 연결은 세션의 {@code MoonlightStream} 이 갖는다 */
    public android.view.SurfaceView moonView;
    /** 모니터 모달과 구석 알림 (ADR-0038): 기다리는 요청의 줄은 폰 모달과 같은 것이다 */
    public io.github.gjaku1031.pocketop.screen.notice.MonitorModal modal;
    private FrameLayout root;
    /** Pocketop 커서 module (Activity 의 것): 이 화면은 상태만 알린다 */
    private final PocketopCursor<android.view.SurfaceView> cursor;

    /**
     * 모니터 화면을 만든다. 띄우는 것은 부르는 쪽({@code show})이다.
     *
     * @param act     폰 화면의 Activity
     * @param session 지금 세션 (모니터 앱·문라이트)
     * @param d       모니터 Display
     */
    public MonitorPresentation(PocketopActivity act, Session session, Display d) {
        super(act, d);
        this.act = act;
        this.session = session;
        this.cursor = act.cursor;
    }

    /**
     * 이 모니터의 지금 해상도에서 120Hz 이하로 가장 높은 모드 (없으면 null). 고르는 규칙은 {@link MonitorModes#best} 한 곳이다:
     * 창이 원하는 모드(onCreate)와 우분투 GUI 화면이 바라는 주사율({@link #maxRefresh}: 지금 도는 주사율이 더 높으면 그쪽)이 같은 모드를 본다
     */
    private static Display.Mode bestMode(Display d) {
        Display.Mode cur = d.getMode();
        Display.Mode[] ms = d.getSupportedModes();
        int[] w = new int[ms.length], h = new int[ms.length];
        float[] hz = new float[ms.length];
        for (int i = 0; i < ms.length; i++) { w[i] = ms[i].getPhysicalWidth(); h[i] = ms[i].getPhysicalHeight(); hz[i] = ms[i].getRefreshRate(); }
        int i = MonitorModes.best(cur.getPhysicalWidth(), cur.getPhysicalHeight(), w, h, hz);
        return i < 0 ? null : ms[i];
    }

    /** 이 모니터의 지금 해상도에서 가장 높은 주사율 ({@link #bestMode} 의 것, 지금 도는 주사율이 더 높으면 그것) */
    float maxRefresh() {
        Display d = getDisplay();
        if (d == null) return 60f;
        Display.Mode m = bestMode(d);
        float best = d.getRefreshRate();
        if (m != null && m.getRefreshRate() > best) best = m.getRefreshRate();
        return best;
    }

    /**
     * 이 모니터가 실제로 도는 주사율 (F-39): 기준 화면 옆의 도는 주사율 module 의 값. 게스트에는 maxRefresh 가 아니라
     * 이것을 알린다 (F-26). 연결 순간 경주로 120Hz 에 붙은 모니터를 DisplayManager 는 60Hz 모드로 알아 {@code Display} 로는 모른다
     *
     * @return Hz
     */
    public float actualRefresh() { return (float) io.github.gjaku1031.pocketop.pacesetter.ActualRefreshFeed.of(getContext()).hz(); }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        Display d = getDisplay();
        Display.Mode mode = d == null ? null : bestMode(d);
        if (mode != null) { lp.preferredDisplayModeId = mode.getModeId(); lp.preferredRefreshRate = mode.getRefreshRate(); }
        else if (d != null) lp.preferredDisplayModeId = d.getMode().getModeId();   // 고를 모드가 없으면 지금 모드 그대로 (옮기기 전과 같게)
        getWindow().setAttributes(lp);
        // 모니터 쪽 창은 입력 포커스를 받지 않음 (키는 항상 폰 Activity → 데스크탑·문라이트). 시스템 바가 있는 모니터에서만 바뀐다 (watchBars)
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);

        root = new FrameLayout(getContext());
        // 문라이트 영상과 데스크탑 화면은 상태 글 화면(idle)보다 아래에 둔다: SurfaceView 는 자기 자리에 구멍을 뚫어, 먼저 그린 것을 지운다
        moonView = newMoonView();
        root.addView(moonView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        guiView = newGuiView();
        root.addView(guiView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        // 안내·상태 글 화면 (모니터 안내, 문라이트의 상태 글). 걷히면 아래 화면이 그대로 보인다
        idle = new IdleView(getContext(), act.iconTypeface());
        root.addView(idle, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        // 컴포지터 프로세스가 다시 뜨면 SurfaceView 를 갈아 끼운다: 죽은 프로세스의 레이어가 옛 Surface 와 함께 사라진다.
        // 데스크탑이 떴다·끝났다 (②): 모니터 안내를 다시 정한다.
        // 주소를 연 브라우저가 앞에 왔다: '브라우저 여는 중' 안내를 걷는다. 못 했으면 폰에 한 줄 (까닭은 files/gui/browser.log).
        // 이 화면이 닫히면(onStop) 푼다: 닫힌 화면을 가리킨 채 남지 않게
        act.gui.onServiceRestarted = onServiceRestarted;
        act.gui.onDesktopState = onDesktopState;
        act.gui.onBrowserShown = onBrowserShown;
        // 모니터 모달: 모니터 앱의 화면과 안내 위, 커서 아래. 떠 있지 않으면 그리는 것이 없어 창의 투명 영역을 막지 않는다 (F-23)
        modal = new io.github.gjaku1031.pocketop.screen.notice.MonitorModal(getContext(), io.github.gjaku1031.pocketop.notice.AndroidNotices.of(act),
                new io.github.gjaku1031.pocketop.screen.notice.MonitorModal.Host() {
                    @Override public void shown(boolean up) {
                        act.capture.monitorModal(up);
                        sendScreen();   // 커서를 맡는 쪽이 바뀐다: 커서 레이어는 모니터 창 아래라 모달에 가린다
                    }
                    @Override public boolean focused() { return act.hasWindowFocus(); }
                    @Override public boolean phoneTerminal() { return act.phoneTerminal.isOpen(); }
                });
        root.addView(modal.layer, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        overlay = new OverlayView(getContext(), cursor);
        root.addView(overlay, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        // 오버레이의 크기·자리가 바뀌면 커서 module 에 (해상도가 바뀜: 커서를 새 크기 안으로)
        overlay.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> sendLayout());
        setContentView(root);
        watchBars();
        cursor.bind(overlay);
        applyApp();
    }

    /** 이 모니터의 시스템 바를 숨겼다. 숨긴 채로 두려면 창이 포커스를 받는 채여야 해서, 이 화면이 닫힐 때까지 그대로다 */
    private boolean barsHidden;

    /**
     * 모니터에 시스템 바(DeX 의 작업 표시줄)가 있으면 숨겨 화면 전체를 쓴다 (F-201). 바는 그 화면에서 포커스를 쥔 창의 말만 듣는다.
     * 안드로이드 17 은 Presentation 에 그 화면만의 포커스를 주고 키가 가는 화면은 그대로 두므로, 그 판에서만 창이 포커스를 받게 한다.
     * 그 아래 판에서는 바를 숨길 길이 없고, 포커스를 받는 창은 폰 화면의 키보드·마우스 잡기를 풀 수 있다.
     * 바가 없는 모니터(DeX 를 쓰지 않는 폰)에서는 아무것도 바꾸지 않는다. 숨기지 못하면 지금처럼 바를 뺀 자리만 쓴다
     */
    private void watchBars() {
        if (!act.needsFocus()) return;
        setCancelable(false);   // 포커스를 받는 창이 되면 뒤로 가기가 이 화면을 닫는다
        // 창을 붙이기 전에 알면 바가 있는 크기로 한 번 떴다가 커지지 않는다
        hideBars(getWindow().getWindowManager().getMaximumWindowMetrics().getWindowInsets());
        getWindow().getDecorView().setOnApplyWindowInsetsListener((v, in) -> {
            hideBars(in);
            if (barsHidden) lookCovered(!in.getInsets(android.view.WindowInsets.Type.systemBars()).equals(android.graphics.Insets.NONE));
            return v.onApplyWindowInsets(in);
        });
    }

    private void hideBars(android.view.WindowInsets in) {
        int bars = android.view.WindowInsets.Type.systemBars();
        // 커서가 꺼내 둔 바는 이 창에 안 보인다고 온다: 보이는지와 상관없이 바가 있는지를 묻는다
        if (barsHidden || in.getInsetsIgnoringVisibility(bars).equals(android.graphics.Insets.NONE)) return;
        barsHidden = true;
        // 바 자리를 비우지 않는다: 바가 늦게 숨어도(다른 창이 가림) 데스크탑은 처음부터 모니터 크기다. 데스크탑의 크기는 이을 때 정해지고 바뀌지 않는다
        getWindow().setDecorFitsSystemWindows(false);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);   // FLAG_ALT_FOCUSABLE_IM 은 남아 키보드(IME)와는 엮이지 않는다
        android.view.WindowInsetsController c = getWindow().getDecorView().getWindowInsetsController();
        if (c != null) {
            c.setSystemBarsBehavior(android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            c.hide(bars);
        }
        android.util.Log.i(TAG, "모니터의 시스템 바를 숨김: " + in.getInsetsIgnoringVisibility(bars) + ", 보이는 자리 " + in.getInsets(bars));
        root.postDelayed(dropPulled, FOCUSED_MS);
    }

    /** 숨긴 바가 이만큼 보이는 채면 다른 창이 가린 것으로 본다 (ms). 바가 숨는 움직임보다 길다 */
    private static final long COVERED_MS = 1_500;
    /** 숨긴 바가 도로 보이기 시작한 때 (uptime ms). 보이지 않으면 0 */
    private long barsSince;
    private final Runnable onCovered = this::coveredNow;

    private void coveredNow() {
        if (closed) return;
        if (act.capture.monitorCovered(barsSince)) act.toast(PhoneHeadline.Toast.WARN, Texts.get(R.string.monitor_covered));
    }

    /**
     * 숨긴 바가 도로 보이면 이 모니터에서 다른 앱의 창이 포커스를 쥔 것이다: 바는 포커스를 쥔 창의 말을 듣는다. DeX 를 처음 쓰는 폰의
     * 안내가 그렇고, 단추를 누를 때까지 우리 창 위에 남는다 (F-205). 그동안 마우스를 돌려줘 사용자가 닫을 수 있게 한다
     */
    private void lookCovered(boolean bars) {
        if (bars == (barsSince != 0)) return;
        if (bars) {
            barsSince = android.os.SystemClock.uptimeMillis();
            root.postDelayed(onCovered, COVERED_MS);
            return;
        }
        boolean lasted = android.os.SystemClock.uptimeMillis() - barsSince >= COVERED_MS;
        barsSince = 0;
        root.removeCallbacks(onCovered);
        if (!lasted) return;
        pointerCame = true;
        act.capture.monitorUncovered();
        act.monitorTouched();   // 그 창을 누르는 동안 키와 마우스가 가는 화면이 모니터로 옮겨 가 있다
    }

    /** 놓아 둔 마우스의 커서가 이 모니터에 왔다: DeX 가 바를 잠깐 꺼냈을 수 있다 */
    private boolean pointerCame;
    /** 창이 붙은 뒤 모니터의 포커스를 받을 때까지 (ms). 바는 포커스를 쥔 창의 말만 듣는다 */
    private static final long FOCUSED_MS = 500;
    /** 앞 창 때 커서가 꺼낸 바는 새 창이 떠도 남는다 */
    private final Runnable dropPulled = () -> dropPulledBars("새 창");

    @Override
    public boolean dispatchGenericMotionEvent(android.view.MotionEvent e) {
        if (e.isFromSource(android.view.InputDevice.SOURCE_MOUSE)) pointerCame = true;
        return super.dispatchGenericMotionEvent(e);
    }

    /**
     * 마우스를 다시 잡았다. 커서가 꺼낸 바는 커서가 사라지면 스스로 들어가지 않고(F-205), 잠깐 나온 바는 앱에 보인다고 오지도 않는다.
     * 보이라고 했다가 숨기라고 하면 잠깐 나온 것이 끝난다
     */
    public void pointerCaptured() {
        if (!barsHidden || !pointerCame) return;
        pointerCame = false;
        dropPulledBars("마우스를 다시 잡음");
    }

    private void dropPulledBars(@NotShown("로그") String why) {
        if (closed) return;
        android.view.WindowInsetsController c = getWindow().getDecorView().getWindowInsetsController();
        if (c == null) return;
        android.util.Log.i(TAG, "커서가 꺼낸 바를 거둠: " + why);
        c.show(android.view.WindowInsets.Type.systemBars());
        c.hide(android.view.WindowInsets.Type.systemBars());
    }

    /** 포커스를 받는 창을 누르면 키가 가는 화면도 모니터로 옮겨 간다: 폰 화면으로 되돌린다 */
    @Override
    public boolean dispatchTouchEvent(android.view.MotionEvent e) {
        if (barsHidden && e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) act.monitorTouched();
        return super.dispatchTouchEvent(e);
    }

    /** 키가 이 창으로 오기 시작했다: 키를 쓰는 곳은 폰 화면이다 */
    @Override
    public void onWindowFocusChanged(boolean has) {
        super.onWindowFocusChanged(has);
        if (has) act.monitorTookKeys();
    }

    /** @return 지금 키가 이 창으로 오면 true. 키가 가는 디스플레이의 포커스 창만 그렇다 */
    public boolean hasKeys() { return getWindow().getDecorView().hasWindowFocus(); }

    /**
     * 모니터 모달은 창이 붙은 뒤에 켠다. 창을 붙이지 못하면(모니터가 그새 빠졌다) {@code super.show} 가 던지고 onStop 도 오지 않는다:
     * onCreate 에서 켰다면 보이지 않는 모달이 키를 쥔 채 남는다
     */
    @Override
    public void show() {
        super.show();
        modal.start();
        session.headline().removeObserver(onHeadline);
        session.headline().addObserver(onHeadline);
        applyCorner();
    }

    /** 머리줄의 잠깐 알림이 오거나 사라졌다 (아무 스레드에서나 온다) */
    private final Runnable onHeadline = () -> root.post(this::applyCorner);

    /** 답이 필요 없는 알림은 모니터 구석에도 잠깐 (결정 41): 폰 머리줄의 잠깐 알림과 같은 것, 같은 수명 */
    private void applyCorner() {
        if (closed) return;
        PhoneHeadline.Brief b = session.headline().brief();
        modal.corner(b == null ? null : b.text(), b != null && b.warn());
    }

    private final Runnable onServiceRestarted = () -> root.post(this::replaceGuiView);
    private final Runnable onDesktopState = () -> root.post(this::applyIdle);
    private final java.util.function.Consumer<Boolean> onBrowserShown = this::browserShown;

    private void browserShown(boolean ok) {
        applyIdle();
        if (!ok) act.toast(PhoneHeadline.Toast.WARN, Texts.get(R.string.notice_browser_failed));
    }

    /** 컴포지터에 넘긴 출력 너비 (게스트 커서 그림의 배율을 정한다). 0 = 아직 */
    private int guestOutputW;

    /** 데스크탑 화면 픽셀 대 게스트 출력 픽셀: 게스트 커서 그림을 이만큼 키워 그린다. 지금은 화면 크기 그대로 넘겨 1 */
    private float guestScale() {
        return io.github.gjaku1031.pocketop.gui.GuestCursor.scale(guiView == null ? 0 : guiView.getWidth(), guestOutputW);
    }

    /** 우분투 GUI 를 받는 SurfaceView (Surface 를 컴포지터에 넘긴다) */
    private android.view.SurfaceView newGuiView() {
        android.view.SurfaceView v = new android.view.SurfaceView(getContext());
        v.setVisibility(View.GONE);
        v.getHolder().addCallback(new android.view.SurfaceHolder.Callback() {
            @Override public void surfaceCreated(android.view.SurfaceHolder h) { }
            @Override public void surfaceChanged(android.view.SurfaceHolder h, int fmt, int w, int hh) {
                float hz = maxRefresh();
                // 이 화면이 모니터 최고 주사율을 원한다고 SurfaceFlinger 에 알린다.
                // 안 하면 원하는 레이어가 없다며 120Hz 모니터를 60Hz 로 돌렸다 (컴포지터의 요청은 zero-copy 레이어 모드에서만 걸림)
                try {
                    android.view.SurfaceControl sc = v.getSurfaceControl();
                    if (sc != null && sc.isValid()) new android.view.SurfaceControl.Transaction()
                            .setFrameRate(sc, hz, android.view.Surface.FRAME_RATE_COMPATIBILITY_DEFAULT).apply();
                } catch (Throwable e) { android.util.Log.w("PocketopPresentation", "setFrameRate", e); }
                act.gui.setSurface(h.getSurface(), w, hh, hz, actualRefresh());
                guestOutputW = w;
                cursor.surfaceReady(v, guestScale());
            }
            @Override public void surfaceDestroyed(android.view.SurfaceHolder h) {
                cursor.surfaceGone(v);
                act.gui.clearSurface();
            }
        });
        return v;
    }

    /**
     * 문라이트 영상을 받는 SurfaceView. 디코더(MediaCodec)가 이 Surface 에 바로 그려 컴포지터도 복사도 거치지 않는다 (ADR-0016).
     * 여기서는 Surface 가 생기고 사라진 것만 스트림에 알린다: 이 화면이 닫혀도 연결은 이어지고, 새 Surface 에 디코더만 다시 붙는다.
     */
    private android.view.SurfaceView newMoonView() {
        android.view.SurfaceView v = new android.view.SurfaceView(getContext());
        v.setVisibility(View.GONE);
        v.getHolder().addCallback(new android.view.SurfaceHolder.Callback() {
            @Override public void surfaceCreated(android.view.SurfaceHolder h) { }
            @Override public void surfaceChanged(android.view.SurfaceHolder h, int fmt, int w, int hh) {
                // PC 에 요청할 크기는 뷰 크기가 아니라 모니터의 실제 해상도
                android.view.Display d = getDisplay();
                android.view.Display.Mode m = d == null ? null : d.getMode();
                // 어느 모니터인지도 함께 (모니터마다 잰 주사율을 따로 간직한다). 모니터가 실제로 도는 주사율은 스트림이 도는 주사율
                // module 에서 읽는다
                session.moonlight().surfaceReady(h.getSurface(), monitorWho(d, m), m == null ? w : m.getPhysicalWidth(), m == null ? hh : m.getPhysicalHeight());
                cursor.surfaceReady(v, 1f);   // 문라이트에는 밖에서 받은 커서 그림이 없다 (영상 속 PC 커서)
            }
            @Override public void surfaceDestroyed(android.view.SurfaceHolder h) {
                cursor.surfaceGone(v);
                session.moonlight().surfaceGone(h.getSurface());
            }
        });
        return v;
    }

    /**
     * 모니터와 해상도를 가르는 글 ({@link io.github.gjaku1031.pocketop.moonlight.MoonlightStream#monitorWho}): EDID 의 제조사·제품 번호·이름
     * (안드로이드 12 부터, 없으면 화면 이름)과 해상도. 화면을 모르면 null
     */
    private static String monitorWho(android.view.Display d, android.view.Display.Mode m) {
        if (d == null) return null;
        String who = d.getName();
        if (io.github.gjaku1031.pocketop.capability.Api.android12()) {
            android.hardware.display.DeviceProductInfo info = d.getDeviceProductInfo();
            if (info != null) who = info.getManufacturerPnpId() + "-" + info.getProductId() + (info.getName() == null ? "" : "-" + info.getName());
        }
        return io.github.gjaku1031.pocketop.moonlight.MoonlightStream.monitorWho(who, m == null ? 0 : m.getPhysicalWidth(), m == null ? 0 : m.getPhysicalHeight());
    }

    /** 같은 자리에 새 SurfaceView 를 넣고 옛 것을 뺀다 */
    void replaceGuiView() {
        if (guiView == null || guiView.getParent() != root) return;
        int i = root.indexOfChild(guiView);
        int vis = guiView.getVisibility();
        android.view.SurfaceView old = guiView;
        guiView = newGuiView();
        root.addView(guiView, i, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        guiView.setVisibility(vis);
        root.removeView(old);
        android.util.Log.i("PocketopPresentation", "컴포지터가 다시 떠서 SurfaceView 를 새로 만듦");
        sendScreen();   // 보이는 화면이 새 뷰다
    }

    /**
     * 앱 상태에 맞춰 본문 전환. 데스크탑 화면(guiView)은 Pocketop 이 일부러 데스크탑을 내린 동안(백업·다시 설치·끄기, {@link MonitorApps#hold}) 숨긴다:
     * Surface 가 없으면 컴포지터가 데스크탑을 다시 띄우지 않는다. 풀리면 다시 보여 Surface 를 넘긴다 (다시 띄움)
     */
    public void applyApp() {
        MonitorApps apps = session.apps();
        boolean gui = apps.guiSurface(), moon = apps.streamSurface();
        if (gui) act.gui.bind();
        guiView.setVisibility(gui ? View.VISIBLE : View.GONE);
        // 문라이트인 동안은 늘 보이게 둔다: 스트림은 Surface 가 있어야 연결을 시작한다
        moonView.setVisibility(moon ? View.VISIBLE : View.GONE);
        applyIdle();
    }

    /** 마지막으로 보인 모니터 안내 (바뀔 때만 로그) */
    private MonitorNotice.Kind lastNotice;
    private final Runnable recheckNotice = this::applyIdle;

    /** 상태 글 화면(idle)을 보일지와 그 글. 모니터 앱이나 문라이트 스트림의 상태가 바뀌면 부른다 */
    public void applyIdle() {
        if (closed) return;
        if (session.apps().streamSurface()) {
            io.github.gjaku1031.pocketop.moonlight.MoonlightStream stream = session.moonlight();
            // 영상이 오는 동안만 걷는다. 그 밖(PC 없음·페어링·연결 중·끊김)에는 영상 위를 덮고 한 줄로 알린다
            idle.setVisibility(stream.state() == io.github.gjaku1031.pocketop.moonlight.MoonlightStream.State.STREAMING ? View.GONE : View.VISIBLE);
            idle.icon = "\uf11b"; idle.title = Texts.get(R.string.home_moonlight); idle.message = stream.message();
            idle.progress = false;
        } else {
            // 모니터 안내 (②, ADR-0031 결정 3): 데스크탑을 보일 수 없으면 까닭과 할 일. 뜨면 바로 데스크탑
            MonitorNotice n = session.apps().notice();
            if (n.kind != lastNotice) {
                android.util.Log.i("PocketopPresentation", "모니터 안내: " + n);
                lastNotice = n.kind;
                if (n.phone != null) act.toast(PhoneHeadline.Toast.WARN, n.phone);
                session.apps().noticeChanged();
            }
            idle.setVisibility(n.kind == MonitorNotice.Kind.NONE ? View.GONE : View.VISIBLE);
            idle.icon = n.kind == MonitorNotice.Kind.BROWSER ? io.github.gjaku1031.pocketop.ui.Theme.I_GLOBE
                    : PhoneScreenTiles.I_UBUNTU;
            idle.title = n.title; idle.message = n.message; idle.progress = n.progress();
            // '띄우는 중'은 90초가 지나면 '뜨지 않음' 으로 바뀐다: 그때 다시 정한다
            root.removeCallbacks(recheckNotice);
            if (n.kind == MonitorNotice.Kind.STARTING)
                root.postDelayed(recheckNotice, Math.max(1000, MonitorNotice.STARTING_LIMIT_MS - act.gui.desktopStartingMs() + 500));
        }
        idle.apply();
        sendScreen();   // 상태 글 화면이 덮였다 걷혔다 하면 커서를 맡는 쪽이 바뀐다
    }

    /** 지금 보이는 모니터 앱의 화면 (데스크탑 화면·문라이트 영상, 없으면 null) */
    private android.view.SurfaceView shownScreen() {
        if (guiView != null && guiView.getVisibility() == View.VISIBLE) return guiView;
        if (moonView != null && moonView.getVisibility() == View.VISIBLE) return moonView;
        return null;
    }

    /**
     * 이 화면이 닫혔다 (onStop). 닫힌 뒤에 오는 알림(그 전에 post 된 applyIdle, 배치 변경)은 커서 module 에 보내지 않는다:
     * 그새 다음 화면이 붙었으면 그 화면의 상태를 닫힌 화면의 것으로 덮어쓴다.
     * <p>
     * 걸어 둔 타이머도 이것을 보고 그만둔다: 안드로이드는 창을 뗀 뒤에 onStop 을 부르고, 떼어진 뷰의 {@code removeCallbacks} 는 이미 걸린
     * 타이머를 지우지 못한다 (F-205)
     */
    private boolean closed;

    /** 커서 module 에 앞 화면과 덮임을 알린다. 모니터 앱·상태 글 화면이 바뀔 때 */
    private void sendScreen() {
        if (closed) return;
        // 모니터 모달이 떠 있으면 상태 글 화면이 덮은 것과 같다: 화살표를 모달 위(오버레이)에 그린다
        cursor.screen(shownScreen(), idle.getVisibility() == View.VISIBLE || modal.up(), session.monitorApp() != MonitorApp.MOONLIGHT);
        sendLayout();
    }

    /** 커서 module 에 오버레이의 크기와 보이는 화면의 왼쪽 위(오버레이 좌표)를 알린다 */
    private void sendLayout() {
        if (closed) return;
        android.view.SurfaceView v = shownScreen();
        int[] o = v == null ? new int[2] : offset(v);
        cursor.layout(overlay.getWidth(), overlay.getHeight(), o[0], o[1]);
    }

    private final int[] tmpA = new int[2], tmpB = new int[2];

    /** v 의 왼쪽 위가 오버레이 좌표로 어디인지 */
    private int[] offset(View v) {
        overlay.getLocationInWindow(tmpA);
        v.getLocationInWindow(tmpB);
        return new int[]{tmpB[0] - tmpA[0], tmpB[1] - tmpA[1]};
    }

    /**
     * 문라이트 영상이 그려진 사각형 (오버레이 좌표): 마우스 절대 좌표의 기준.
     * 지금은 모니터 전체다 — 스트림을 모니터 해상도로 요청해 레터박스가 없다. 영상 뷰를 줄여 그리게 되면 이 사각형이 따라간다
     *
     * @return 사각형 (px)
     */
    public Rect moonRect() {
        int[] o = offset(moonView);
        return new Rect(o[0], o[1], o[0] + moonView.getWidth(), o[1] + moonView.getHeight());
    }

    /**
     * 디버그 {@code gui monitor} (폰 관문): 앞이 무엇인지와 모니터 크기 한 줄.
     * {@code 앞: 데스크탑} · {@code 앞: 문라이트} · {@code 앞: 안내 <종류> <제목>}
     *
     * @return 한 줄
     */
    @NotShown("디버그 인텐트의 답")
    public String state() {
        String size = " · 화면 w=" + overlay.getWidth() + " h=" + overlay.getHeight();
        switch (session.apps().front()) {
            case MOONLIGHT: return "앞: 문라이트 · " + session.moonlight().status() + size;
            case DESKTOP: return "앞: 데스크탑" + size;
            default: {
                MonitorNotice n = session.apps().notice();
                return "앞: 안내 " + n.kind + " " + n.title + size;
            }
        }
    }

    @Override
    protected void onStop() {
        act.capture.monitorUncovered();
        session.headline().removeObserver(onHeadline);
        modal.stop();   // 떠 있었으면 키와 마우스를 모니터 앱으로 돌려준다
        closed = true;
        cursor.unbind();
        // 이 화면이 건 컴포지터 알림을 푼다 (그새 다음 화면이 걸었으면 그대로)
        if (act.gui.onServiceRestarted == onServiceRestarted) act.gui.onServiceRestarted = null;
        if (act.gui.onDesktopState == onDesktopState) act.gui.onDesktopState = null;
        if (act.gui.onBrowserShown == onBrowserShown) act.gui.onBrowserShown = null;
        super.onStop();
    }
}
