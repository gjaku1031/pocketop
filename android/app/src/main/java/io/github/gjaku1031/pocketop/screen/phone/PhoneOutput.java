package io.github.gjaku1031.pocketop.screen.phone;

import android.app.Activity;
import android.content.pm.ActivityInfo;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Surface;
import android.view.ViewGroup;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.guest.Guest;
import io.github.gjaku1031.pocketop.gui.GuiClient;
import io.github.gjaku1031.pocketop.gui.DesktopCodes;
import io.github.gjaku1031.pocketop.gui.GuestCursor;
import io.github.gjaku1031.pocketop.phoneoutput.PhoneOutputLayout;
import io.github.gjaku1031.pocketop.phoneoutput.PhoneOutputLife;
import io.github.gjaku1031.pocketop.phoneoutput.PhoneOutputPointer;
import io.github.gjaku1031.pocketop.phoneoutput.PhoneOutputSize;
import io.github.gjaku1031.pocketop.text.Texts;


/**
 * 폰 출력을 켜고 끈다 (타일, Ctrl+Alt+Shift+D, 명령 {@code second-screen}). 우분투 데스크탑에서만 켜진다: 게임 스트리밍에서는 쓰지 않는다.
 * <ol>
 * <li>언제 켜지고 꺼지는지, 데스크탑을 언제 다시 띄우는지는 {@link PhoneOutputLife} 가 정한다.</li>
 * <li>켜면 폰 화면에 {@link PhoneOutputView} 를 덮고, 게스트의 폰 출력을 켠다.</li>
 * <li>게스트가 적는 배치({@code phone-output.layout})를 읽어 마우스가 넘어갈 자리를 맞춘다 ({@link PhoneOutputPointer}).
 *     배치는 쓰는 사람이 KDE 의 디스플레이 설정에서 정한다.</li>
 * </ol>
 * 켠 적이 없으면 컴포지터와 게스트에 아무것도 보내지 않는다. Activity 에 하나, 메인 스레드 전용.
 */
public final class PhoneOutput {
    private static final String TAG = "PocketopPhoneOutput";
    /** 배치 파일을 다시 읽는 간격. 게스트는 바뀔 때만 고쳐 쓴다 */
    private static final long POLL_MS = 500;

    /** 이 기능이 Activity 에 묻고 시키는 것 */
    public interface Host {
        /** @return 폰 화면의 Activity */
        Activity activity();

        /** @return 데스크탑 컴포지터의 연결 */
        GuiClient gui();

        /** @return 모니터에 보이는 것이 우분투 데스크탑이면 true */
        boolean desktopFront();

        /** 마우스가 폰 출력으로 넘어가거나 돌아왔다: 모니터의 커서 보임을 다시 정한다 */
        void cursorChanged();

        /**
         * 폰 화면을 폰 출력이 덮는다·비킨다. 덮인 동안 원래 화면은 배치하지 않는다 (세로로 돌려도 가로로 짠 홈이 흐트러지지 않게).
         *
         * @param on 덮으면 true
         */
        void covered(boolean on);
    }

    private final Host host;
    private final PhoneOutputPointer pointer = new PhoneOutputPointer();
    private final Handler main = new Handler(Looper.getMainLooper());
    private PhoneOutputView view;
    /** 덮기 전의 화면 방향 */
    private int orientation;
    /** 폰 화면이 보인다 (Surface 가 있다). 화면이 꺼진 동안 마우스가 보이지 않는 곳으로 넘어가지 않게 */
    private boolean visible;
    /** 모니터 출력의 크기 (픽셀). 모니터 화면이 생길 때 받는다 */
    private int monitorW, monitorH;
    private PhoneOutputLayout layout;

    private final PhoneOutputLife life = new PhoneOutputLife(new PhoneOutputLife.Port() {
        @Override public boolean desktopFront() { return host().desktopFront(); }
        @Override public boolean desktopUp() { return host().gui().desktopUp(); }
        @Override public boolean desktopGaveUp() { return host().gui().desktopGaveUp(); }
        @Override public boolean supported() { return host().gui().phoneState() != DesktopCodes.PHONE_UNSUPPORTED; }
        @Override public boolean secondOutput() { return host().gui().phoneState() >= DesktopCodes.PHONE_WAITING; }
        @Override public void open() { cover(); }
        @Override public void close() { uncover(); }
        @Override public void guest(boolean on) { host().gui().phoneOn(on); }
        @Override public void restart() {
            Log.i(TAG, "데스크탑을 출력 둘로 다시 띄운다");
            host().gui().restartDesktop();
        }
    });

    /**
     * 꺼진 채로 만든다.
     *
     * @param host Activity 쪽
     */
    public PhoneOutput(Host host) { this.host = host; }

    private Host host() { return host; }

    /** Activity 가 만들어진 뒤 한 번: 컴포지터 연결의 알림을 받는다 */
    public void attach() {
        host.gui().phoneOutput = new GuiClient.PhoneOutputEvents() {
            @Override public void monitorSize(int w, int h) {
                monitorW = w;
                monitorH = h;
                if (life.shown()) sendSize();
            }

            @Override public void desktopUp() {
                life.desktopUp();
                say();
            }

            @Override public void desktopChanged() { life.changed(); }

            @Override public void phoneState() { say(); }
        };
    }

    /** @return 두 출력에 걸친 마우스 자리 (마우스 쪽이 쓴다) */
    public PhoneOutputPointer pointer() { return pointer; }

    /** @return 폰 화면이 둘째 화면이면 true (그러려고 데스크탑을 다시 띄우는 동안도) */
    public boolean shown() { return life.shown(); }

    /** @return 켤 수 없는 까닭의 글 (R.string). 켤 수 있으면 0 (데스크탑을 다시 띄워야 하는 것은 {@link #needsRestart}) */
    public int refusal() {
        switch (life.need()) {
            case DESKTOP: return R.string.second_screen_no_desktop;
            case SUPPORT: return R.string.second_screen_unsupported;
            default: return 0;
        }
    }

    /** @return 켜려면 데스크탑을 다시 띄워야 하면 true: 열린 프로그램이 닫힌다고 먼저 알린다 */
    public boolean needsRestart() { return life.need() == PhoneOutputLife.Need.RESTART; }

    /**
     * 켠다. 이미 켜져 있으면 그대로다.
     *
     * @param mayRestart 데스크탑을 다시 띄워도 된다 (열린 프로그램이 닫힌다고 알렸다)
     * @return 켰거나 켜져 있으면 true. {@link #refusal} 이 있거나, 다시 띄워야 하는데 허락이 없으면 false
     */
    public boolean on(boolean mayRestart) {
        PhoneOutputLife.Need missing = life.on(mayRestart);
        if (missing == PhoneOutputLife.Need.NONE) return true;
        Log.i(TAG, "켜지 않음: " + missing);
        return false;
    }

    /** 끈다: 폰 화면은 덮기 전으로 돌아가고 게스트의 폰 출력도 꺼진다 */
    public void off() { life.off(); }

    /** 모니터의 앞이 바뀌었다: 데스크탑이 아니면 끈다 */
    public void appChanged() { life.changed(); }

    /**
     * 뒤로 가기: 켜져 있으면 끈다.
     *
     * @return 껐으면 true
     */
    public boolean back() {
        if (!shown()) return false;
        off();
        return true;
    }

    /** Activity 가 끝난다: 켜져 있으면 끄고 알림을 그만 받는다 */
    public void close() {
        off();
        host.gui().phoneOutput = null;
    }

    /** 마우스가 움직였다: 폰 화면의 커서를 맞춘다. 게스트가 숨겼거나 제 그림 안에 그리는 판이면 겹쳐 그리지 않는다 */
    public void cursorMoved() {
        GuestCursor guest = host.gui().cursor();
        if (view != null) view.cursor(pointer.onPhone() && (guest == null || !guest.hidden), pointer.phoneX(), pointer.phoneY());
    }

    // ================= 폰 화면 덮기 =================
    private void cover() {
        Activity act = host.activity();
        view = new PhoneOutputView(act, new PhoneOutputView.Listener() {
            @Override public void surface(Surface s, int w, int h) {
                visible = s != null;
                if (visible) sendSize();   // 크기가 먼저: 새 Surface 에 옛 비율로 올리지 않게
                host.gui().phoneSurface(s, w, h);
                applyLayout();
            }

            @Override public void touch(int action, float x, float y) {
                pointer.touch(x, y);
                host.gui().phoneTouch(action, Math.round(x), Math.round(y));
                host.cursorChanged();
                cursorMoved();
            }
        });
        host.covered(true);
        act.addContentView(view, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        orientation = act.getRequestedOrientation();
        // 폰을 돌린 대로 가로·세로 (폰 터미널과 같다). 돌리면 Surface 의 크기가 바뀌고 새 크기가 간다
        act.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR);
        sendSize();   // 데스크탑을 다시 띄우기 전에: 새 컴포지터가 둘째 출력을 알고 뜬다
        say();
        main.removeCallbacks(poll);
        main.postDelayed(poll, POLL_MS);
        Log.i(TAG, "켬");
    }

    private void uncover() {
        main.removeCallbacks(poll);
        host.gui().phoneSurface(null, 0, 0);
        Activity act = host.activity();
        if (view != null) {
            ViewGroup parent = (ViewGroup) view.getParent();
            if (parent != null) parent.removeView(view);
            view = null;
        }
        act.setRequestedOrientation(orientation);
        host.covered(false);
        visible = false;
        layout = null;
        applyLayout();
        Log.i(TAG, "끔");
    }

    /** 그림이 아직 없거나 올릴 수 없으면 그 까닭을 폰 화면에 */
    private void say() {
        if (view != null) view.message(missing(), Texts.get(R.string.second_screen_off_how));
    }

    /** @return 켜 두었는데 폰 화면에 그림이 없는 까닭 (부른 스레드의 글 언어). 그림이 보이면 null */
    private String missing() {
        if (life.restarting()) return Texts.get(R.string.second_screen_restarting);
        switch (host.gui().phoneState()) {
            case DesktopCodes.PHONE_SHOWN: return null;
            case DesktopCodes.PHONE_FAILED: return Texts.get(R.string.second_screen_failed);
            default: return Texts.get(R.string.second_screen_waiting);
        }
    }

    /** @return 지금 상태 한 줄 (명령 {@code second-screen status}, 부른 쪽의 글 언어) */
    public String status() {
        if (!shown()) return Texts.get(R.string.setting_off);
        String missing = missing();
        return missing == null ? Texts.get(R.string.setting_on) : Texts.get(R.string.setting_on) + " (" + missing + ")";
    }

    /**
     * 폰 출력의 크기를 정해 컴포지터에 넘긴다. 켜져 있는 동안 폰을 돌리면 새 크기가 가고 KWin 이 그 출력을 다시 맞춘다.
     * 같은 크기는 {@link GuiClient} 가 거른다
     */
    private void sendSize() {
        if (view == null || monitorW <= 0 || monitorH <= 0) return;
        int w = view.getWidth(), h = view.getHeight();
        if (w <= 0 || h <= 0) {
            DisplayMetrics dm = host.activity().getResources().getDisplayMetrics();
            w = dm.widthPixels;
            h = dm.heightPixels;
        }
        int[] size = PhoneOutputSize.of(monitorW, monitorH, w, h, PhoneOutputSize.PERCENT);
        if (size == null) return;
        view.guestSize(size[0], size[1]);
        pointer.pixels(monitorW, monitorH, size[0], size[1]);
        host.gui().phoneSize(size[0], size[1]);
    }

    // ================= 배치 =================
    /** 게스트가 적은 배치를 읽는다. 바뀌었으면 마우스 쪽에 알린다 */
    private final Runnable poll = new Runnable() {
        @Override public void run() {
            if (!shown()) return;
            PhoneOutputLayout l = life.restarting() ? null : read();
            if (l != null && !l.equals(layout)) {
                layout = l;
                Log.i(TAG, "배치: " + l);
                applyLayout();
            }
            main.postDelayed(this, POLL_MS);
        }
    };

    /** 마우스가 넘어갈 자리를 다시 정한다. 폰 화면이 보이지 않으면 넘어가지 않는다 */
    private void applyLayout() {
        pointer.layout(visible ? layout : null);
        host.cursorChanged();
        cursorMoved();
    }

    private static PhoneOutputLayout read() {
        String said = Guest.get().note("phone-output.layout");
        try {
            return said == null ? null : PhoneOutputLayout.parse(said);
        } catch (Exception e) {
            return null;
        }
    }
}
