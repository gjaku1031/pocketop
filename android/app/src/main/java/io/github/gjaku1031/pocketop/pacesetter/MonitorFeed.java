package io.github.gjaku1031.pocketop.pacesetter;

import android.content.Context;
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Display;

/**
 * 모니터 module({@link Monitor})에 안드로이드의 것을 넣는 adapter. 메인 프로세스에 하나이고 {@code PocketopApp} 이 쥔다 ({@link #of}).
 * <ul>
 * <li>화면: DisplayManager 리스너 하나. Activity 가 없어도 듣는다. Presentation 화면 목록을 묻는 곳은 앱에서 여기 하나다.</li>
 * <li>기준 화면: {@link MonitorPacesetter} 의 관찰자 ({@link #follow}).</li>
 * </ul>
 * 바뀔 때마다 로그 한 줄 (태그 {@value #TAG}). {@code :wayland} 프로세스에서는 만들지 않는다 (게스트에는 메인이 바인더로 넘긴다).
 */
public final class MonitorFeed {
    public static final String TAG = "PocketopMonitor";

    /**
     * 프로세스에 하나인 것. 처음 부를 때 기준 화면 일꾼과 함께 만든다 ({@link MonitorParts}). 메인 스레드에서.
     *
     * @param c 아무 Context
     * @return 모니터 module
     */
    public static MonitorFeed of(Context c) { return MonitorParts.monitor(c); }

    private final DisplayManager dm;
    private final Monitor monitor;
    private String logged = "";

    /**
     * 만들고 DisplayManager 리스너를 단다 (메인 스레드). {@link MonitorParts} 가 하나 만든다.
     *
     * @param app 앱 Context
     */
    public MonitorFeed(Context app) {
        dm = app.getSystemService(DisplayManager.class);
        monitor = new Monitor(this::first);
        monitor.listen(this::log);
        log();
        dm.registerDisplayListener(new DisplayManager.DisplayListener() {
            @Override public void onDisplayAdded(int id) { monitor.displaysChanged(); }
            @Override public void onDisplayRemoved(int id) { monitor.displaysChanged(); }
            @Override public void onDisplayChanged(int id) { if (id != Display.DEFAULT_DISPLAY) monitor.displaysChanged(); }
        }, new Handler(Looper.getMainLooper()));
    }

    /**
     * 기준 화면 일꾼의 상태를 듣는다 ({@link MonitorParts} 가 둘을 만든 뒤 한 번). 지금 상태를 곧 한 번 넘긴다.
     *
     * @param pacesetter 기준 화면 일꾼
     */
    public void follow(MonitorPacesetter pacesetter) {
        Runnable read = () -> monitor.pacesetter(pacesetter.status(), pacesetter.sfHz());
        pacesetter.addObserver(read);
        read.run();
    }

    /**
     * 쥔 모니터 module.
     *
     * @return 늘 같은 것
     */
    public Monitor monitor() { return monitor; }

    /**
     * 모니터의 Display (모드·이름·Presentation 을 띄울 곳).
     *
     * @return Display. 모니터가 없으면 null
     */
    public Display display() {
        int id = monitor.displayId();
        return id < 0 ? null : dm.getDisplay(id);
    }

    /**
     * 그 화면이 지금 해상도에서 걸 수 있는 주사율 ({@link MonitorRate#rates}): 지원 모드의 주사율과 대체 주사율. 폰 화면의 모니터 요약과
     * 60Hz 로 붙음 알림({@link SlowPlug})이 함께 쓴다
     *
     * @param d 모니터의 Display (null 이면 빈 목록)
     * @return 정수 Hz, 오름차순
     */
    public static java.util.List<Integer> rates(Display d) {
        if (d == null) return java.util.List.of();
        Display.Mode cur = d.getMode();
        Display.Mode[] ms = d.getSupportedModes();
        int[] w = new int[ms.length], hh = new int[ms.length];
        float[] hz = new float[ms.length];
        float[][] alt = new float[ms.length][];
        for (int i = 0; i < ms.length; i++) {
            w[i] = ms[i].getPhysicalWidth(); hh[i] = ms[i].getPhysicalHeight(); hz[i] = ms[i].getRefreshRate();
            // 대체 주사율은 안드로이드 12 부터 (minSdk 30): 그 아래는 모드의 주사율만
            if (io.github.gjaku1031.pocketop.capability.Api.android12()) alt[i] = ms[i].getAlternativeRefreshRates();
        }
        return MonitorRate.rates(cur.getPhysicalWidth(), cur.getPhysicalHeight(), w, hh, hz, alt);
    }

    private Monitor.Seen first() {
        Display[] ds = dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION);
        if (ds.length == 0) return null;
        Display d = ds[0];
        Display.Mode m = d.getMode();
        return new Monitor.Seen(d.getDisplayId(), d.getName(), d.getState() == Display.STATE_ON, m == null ? 0 : m.getModeId(), d.getRefreshRate());
    }

    private void log() {
        String now = monitor.describe();
        if (now.equals(logged)) return;
        logged = now;
        Log.i(TAG, now);
    }
}
