package io.github.gjaku1031.pocketop.pacesetter;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;

import io.github.gjaku1031.pocketop.settings.PocketopSettings;

/** {@link WirelessReturn} 의 기기 쪽. 프로세스에 하나, 메인 스레드에서 */
public final class AndroidWirelessReturn implements WirelessReturn.Phone {
    /** 이 값이 지금의 {@code BOOT_COUNT} 와 같으면 이번에 폰을 켠 뒤로 이미 했다 (이 기기의 것: {@link MonitorPacesetter#PREFS}) */
    private static final String DONE_BOOT = "wirelessReturnBoot";

    @android.annotation.SuppressLint("StaticFieldLeak")   // 쥐고 있는 것은 앱 Context 다
    private static AndroidWirelessReturn instance;

    /**
     * 프로세스에 하나인 것. 처음 부를 때 만든다.
     *
     * @param c 아무 Context (앱 Context 로 바꿔 쥔다)
     * @return 늘 같은 것
     */
    public static synchronized AndroidWirelessReturn of(Context c) {
        if (instance == null) instance = new AndroidWirelessReturn(c.getApplicationContext());
        return instance;
    }

    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ConnectivityManager net;
    private final WirelessReturn rule = new WirelessReturn(this);
    private ConnectivityManager.NetworkCallback waiting;

    private AndroidWirelessReturn(Context app) {
        this.app = app;
        net = app.getSystemService(ConnectivityManager.class);
    }

    /** PocketopService 가 시작할 때 */
    public void start() { rule.start(); }

    /** 설정 '무선 디버깅 쓰기' 가 바뀌었다 */
    public void useChanged() { rule.useChanged(); }

    /**
     * 켜져 있던 것을 종료 타일이 껐다: 사람이 끈 것이 아니므로 다음에 Pocketop 을 열면 다시 켠다. 곧 프로세스를 내리므로 바로 적는다 (commit).
     *
     * @param c 아무 Context
     */
    @android.annotation.SuppressLint("ApplySharedPref")
    public static void turnedOffByQuit(Context c) { prefs(c).edit().remove(DONE_BOOT).commit(); }

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences(MonitorPacesetter.PREFS, Context.MODE_PRIVATE); }

    private int boot() { return Settings.Global.getInt(app.getContentResolver(), Settings.Global.BOOT_COUNT, 0); }

    @Override public boolean use() { return PocketopSettings.wirelessUse(app); }
    @Override public boolean paired() { return paired(app); }
    /**
     * 이 폰의 무선 디버깅과 페어링돼 있는지 (기기에 적어 둔 기록).
     *
     * @param c 아무 Context
     * @return 페어링돼 있으면 true
     */
    public static boolean paired(Context c) { return new PairingPrefs(prefs(c)).paired(); }
    @Override public boolean on() { return WirelessDebugging.on(app); }
    @Override public boolean done() { return prefs(app).getInt(DONE_BOOT, -1) == boot(); }
    @Override public void markDone() { prefs(app).edit().putInt(DONE_BOOT, boot()).apply(); }
    @Override public void later(long ms, Runnable r) { main.postDelayed(r, ms); }

    @Override public boolean keptOff() { return WirelessAutoOff.of(app).keepsOff(); }

    @Override public boolean turnOn() {
        WirelessAutoOff.of(app).selfTurningOn();   // 앱이 켠다: 사람이 켠 것으로 보지 않아 상주를 띄운 뒤 끈다
        WirelessDebugging.Failure why = WirelessDebugging.set(app, true);
        Log.i(MonitorPacesetter.TAG, "꺼진 무선 디버깅 다시 켜기 → " + (why == null ? "켬" : why));
        return why == null;
    }

    @Override public void ask() {
        Log.i(MonitorPacesetter.TAG, "무선 디버깅을 다시 켜지 못함: 켜 달라고 알림");
        MonitorPacesetter.of(app).remindWireless();
    }

    @Override public void whenWifi(Runnable r) {
        if (waiting != null) net.unregisterNetworkCallback(waiting);
        waiting = null;
        if (r == null) return;
        ConnectivityManager.NetworkCallback cb = new ConnectivityManager.NetworkCallback() {
            @Override public void onAvailable(Network n) {
                if (waiting != this) return;   // 지운 뒤에 줄 서 있던 것
                whenWifi(null);
                r.run();
            }
        };
        waiting = cb;
        net.registerNetworkCallback(new NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), cb, main);
    }
}
