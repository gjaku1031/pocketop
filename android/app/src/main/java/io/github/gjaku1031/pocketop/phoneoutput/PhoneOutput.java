package io.github.gjaku1031.pocketop.phoneoutput;

import android.app.Activity;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Surface;
import android.view.ViewGroup;

import io.github.gjaku1031.pocketop.gui.GuiClient;
import io.github.gjaku1031.pocketop.guest.LinuxRuntime;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * 폰 출력을 켜고 끈다 (타일과 Ctrl+Alt+Shift+D 가 부른다). 우분투 데스크탑에서만 켜진다: 게임 스트리밍에서는 쓰지 않는다.
 * <ol>
 * <li>데스크탑(KWin)이 출력 둘로 떠 있어야 한다. 한 번이라도 켠 적이 있으면 데스크탑은 늘 출력 둘로 뜨고(폰 출력은 꺼 둔 채),
 *     처음 켤 때만 데스크탑을 한 번 다시 띄운다 ({@link #armed}).</li>
 * <li>켜면 폰 화면에 {@link PhoneOutputView} 를 덮고, 게스트에 {@code pocketop-phone-output on} 을 시킨다.</li>
 * <li>게스트가 적는 배치({@code phone-output.layout})를 읽어 마우스가 넘어갈 자리를 맞춘다 ({@link PhoneOutputPointer}).
 *     배치와 방향은 쓰는 사람이 KDE 의 디스플레이 설정에서 정한다.</li>
 * </ol>
 * Activity 에 하나, 메인 스레드 전용.
 */
public final class PhoneOutput {
    private static final String TAG = "PocketopPhoneOutput";
    private static final String PREFS = "phone-output", ARMED = "armed", PERCENT = "percent";
    /** 배치 파일을 다시 읽는 간격. 게스트는 바뀔 때만 고쳐 쓴다 */
    private static final long POLL_MS = 500;

    /** 이 기능이 Activity 에 묻고 시키는 것 */
    public interface Host {
        /** @return 폰 화면의 Activity */
        Activity activity();

        /** @return 데스크탑 컴포지터의 연결 */
        GuiClient gui();

        /** @return 모니터 앱이 우분투 데스크탑이고 떠 있으면 true */
        boolean desktopUp();

        /** 마우스가 폰 출력으로 넘어가거나 돌아왔다: 모니터의 커서 보임을 다시 정한다 */
        void cursorChanged();
    }

    private final Host host;
    private final PhoneOutputPointer pointer = new PhoneOutputPointer();
    private final Handler main = new Handler(Looper.getMainLooper());
    private PhoneOutputView view;
    private boolean on;
    /** 모니터 출력의 크기 (게스트 픽셀). 모니터 화면이 생길 때 받는다 */
    private int monitorW, monitorH;
    /** 컴포지터에 넘긴 폰 출력의 크기와 배치 ("w h mx my px py"): 같은 것을 다시 보내지 않는다 */
    private String sent = "";
    private PhoneOutputLayout layout;

    /** @param host Activity 쪽 */
    public PhoneOutput(Host host) { this.host = host; }

    /** Activity 가 만들어진 뒤 한 번: 컴포지터 연결의 알림을 받는다 */
    public void attach() {
        GuiClient g = host.gui();
        g.onMonitorSurface = (w, h) -> {
            monitorW = w;
            monitorH = h;
            sendSize();
        };
        g.onDesktopUp = this::desktopUp;
    }

    /** @return 두 출력에 걸친 마우스 자리 (마우스 쪽이 쓴다) */
    public PhoneOutputPointer pointer() { return pointer; }

    /** @return 폰 출력이 켜져 있으면 true */
    public boolean shown() { return on; }

    private SharedPreferences prefs() { return host.activity().getSharedPreferences(PREFS, Activity.MODE_PRIVATE); }

    /** @return 한 번이라도 켠 적이 있어 데스크탑이 출력 둘로 뜬다 */
    private boolean armed() { return prefs().getBoolean(ARMED, false); }

    /** @return 폰의 긴 변을 모니터 높이의 몇 % 로 할지 (설정) */
    public int percent() { return prefs().getInt(PERCENT, PhoneOutputSize.DEFAULT_PERCENT); }

    /**
     * 크기를 바꾼다 (설정 화면이 부른다). 켜져 있으면 바로 반영된다.
     *
     * @param percent {@link PhoneOutputSize#PERCENTS} 가운데 하나
     */
    public void percent(int percent) {
        prefs().edit().putInt(PERCENT, percent).apply();
        sendSize();
    }

    /** 타일·단축키: 켜져 있으면 끄고 꺼져 있으면 켠다 */
    public void toggle() {
        if (on) off();
        else on();
    }

    /** 켠다. 데스크탑이 아니거나 아직 안 떴으면 아무 일도 없다 */
    public void on() {
        if (on || !host.desktopUp()) {
            if (!on) Log.i(TAG, "켜지 않음: 데스크탑이 떠 있지 않다");
            return;
        }
        on = true;
        Activity act = host.activity();
        view = new PhoneOutputView(act, new PhoneOutputView.Listener() {
            @Override public void surface(Surface s, int w, int h) {
                host.gui().phoneSurface(s);
                if (s != null) sendSize();
            }

            @Override public void touch(int action, float x, float y) {
                pointer.touch(x, y);
                host.gui().phoneTouch(action, Math.round(x), Math.round(y));
                host.cursorChanged();
                cursorMoved();
            }
        });
        act.addContentView(view, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        sendSize();
        if (!armed()) {
            // 처음: 데스크탑이 출력 하나로 떠 있다. 표시를 남기고 한 번 다시 띄운다 (뜨면 desktopUp 이 이어서 켠다)
            prefs().edit().putBoolean(ARMED, true).apply();
            Log.i(TAG, "처음 켬: 데스크탑을 출력 둘로 다시 띄운다");
            host.gui().restartDesktop();
        } else {
            host.gui().cmd("/usr/local/bin/pocketop-phone-output on");
        }
        main.removeCallbacks(poll);
        main.postDelayed(poll, POLL_MS);
        Log.i(TAG, "켬");
    }

    /** 끈다: 폰 화면은 홈으로 돌아가고 게스트의 폰 출력도 꺼진다 (그 위의 창은 KWin 이 모니터로 옮긴다) */
    public void off() {
        if (!on) return;
        on = false;
        main.removeCallbacks(poll);
        host.gui().cmd("/usr/local/bin/pocketop-phone-output off");
        host.gui().phoneSurface(null);
        if (view != null) {
            ViewGroup parent = (ViewGroup) view.getParent();
            if (parent != null) parent.removeView(view);
            view = null;
        }
        layout = null;
        pointer.layout(null);
        host.cursorChanged();
        Log.i(TAG, "끔");
    }

    /** 모니터 앱이 바뀌었다: 데스크탑이 아니면 끈다 (게임 스트리밍에서는 쓰지 않는다) */
    public void appChanged() {
        if (on && !host.desktopUp()) off();
    }

    /** 뒤로 가기: 켜져 있으면 끄고 true */
    public boolean back() {
        if (!on) return false;
        off();
        return true;
    }

    /** Activity 가 끝난다 */
    public void close() {
        main.removeCallbacks(poll);
        on = false;
        view = null;
    }

    /** 마우스가 움직였다: 폰 화면의 커서를 맞춘다 */
    public void cursorMoved() {
        if (view != null) view.cursor(pointer.onPhone(), pointer.phoneX(), pointer.phoneY());
    }

    /** 데스크탑이 떴다: 켜 둔 상태면 게스트의 폰 출력을 켜고, 아니면 꺼 둔다 (KWin 은 새 출력을 켠 채로 시작한다) */
    private void desktopUp() {
        if (!armed()) return;
        host.gui().cmd("/usr/local/bin/pocketop-phone-output " + (on ? "on" : "off"));
    }

    /**
     * 폰 출력의 크기를 정해 컴포지터에 넘긴다. 한 번이라도 켠 적이 있으면 꺼져 있어도 넘긴다: 데스크탑이 뜰 때 컴포지터가
     * 둘째 창을 알아보고 크기를 줘야 한다. 켜져 있는 동안 폰을 돌리면 새 크기가 가고 KWin 이 그 출력을 다시 맞춘다
     */
    private void sendSize() {
        if (!armed() && !on) return;
        if (monitorW <= 0 || monitorH <= 0) return;
        int pw, ph;
        if (view != null && view.getWidth() > 0 && view.getHeight() > 0) {
            pw = view.getWidth();
            ph = view.getHeight();
        } else {
            DisplayMetrics dm = host.activity().getResources().getDisplayMetrics();
            pw = dm.widthPixels;
            ph = dm.heightPixels;
        }
        int[] size = PhoneOutputSize.of(monitorW, monitorH, pw, ph, percent());
        if (size == null) return;
        if (view != null) view.guestSize(size[0], size[1]);
        PhoneOutputLayout l = layout;
        String now = size[0] + " " + size[1] + " " + (l == null ? "0 0 0 0" : l.monitorX + " " + l.monitorY + " " + l.phoneX + " " + l.phoneY);
        if (now.equals(sent)) return;
        sent = now;
        host.gui().phoneOutput(now);
    }

    /** 게스트가 적은 배치를 읽는다. 바뀌었으면 마우스 쪽과 컴포지터에 알린다 */
    private final Runnable poll = new Runnable() {
        @Override public void run() {
            if (!on) return;
            PhoneOutputLayout l = read();
            if (l != null && !l.equals(layout)) {
                layout = l;
                pointer.layout(l);
                Log.i(TAG, "배치: " + l);
                sendSize();
                host.cursorChanged();
                cursorMoved();
            }
            main.postDelayed(this, POLL_MS);
        }
    };

    private static PhoneOutputLayout read() {
        File f = LinuxRuntime.guestRun("phone-output.layout");
        try {
            return f.isFile() ? PhoneOutputLayout.parse(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8)) : null;
        } catch (Exception e) {
            return null;
        }
    }
}
