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
import io.github.gjaku1031.pocketop.shellworker.ShellWorker;
import io.github.gjaku1031.pocketop.text.NotShown;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** {@link WirelessReturn} 과 {@link WifiArrival} 의 기기 쪽. 프로세스에 하나, 메인 스레드에서 */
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

    /** PocketopService 가 시작할 때 (Wi-Fi 듣기는 여러 번 불러도 한 번) */
    public void start() {
        rule.start();
        if (listening) return;
        listening = true;
        // 붙어 있으면 지금 한 번, 그 뒤로는 붙을 때마다 불린다. 앱이 도는 동안만 듣는다
        net.registerNetworkCallback(wifi(), new ConnectivityManager.NetworkCallback() {
            @Override public void onAvailable(Network n) { arrival.arrived(); }
        }, main);
    }

    private static NetworkRequest wifi() { return new NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(); }

    /** Wi-Fi 가 붙었을 때 상주가 없으면 앱에 부탁하는 일. 앱({@code PocketopApp})이 구현한다: 기준 화면 쪽은 경주·입력 패키지를 모른다 */
    public interface Host {
        /**
         * 셸에 붙을 수 있게 됐다: 쓰는 상주 가운데 없는 것을 띄운다. 떠 있는 것에는 아무 일도 하지 않는다 (메인 스레드).
         *
         * @param why 로그에 적는 계기
         */
        void shellBack(@NotShown("로그") String why);
    }

    private boolean listening;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "pocketop-wifi");
        t.setDaemon(true);
        return t;
    });
    private final WifiArrival arrival = new WifiArrival(new WifiArrival.Phone() {
        @Override public boolean use() { return AndroidWirelessReturn.this.use() && paired(); }
        @Override public Known wireless() { return AndroidWirelessReturn.this.wireless(); }
        @Override public void later(long ms, Runnable r) { main.postDelayed(r, ms); }
        @Override public void missing(Consumer<String> then) {
            worker.execute(() -> {
                String missing = ((WirelessAutoOff.Host) app).residentMissing();
                main.post(() -> then.accept(missing));
            });
        }
        @Override public void launch(@NotShown("로그") String missing) {
            Log.i(MonitorPacesetter.TAG, "Wi-Fi 가 붙었는데 " + missing + "가 답하지 않음 → 상주를 다시 띄움");
            DebugFlags.of(app).nudge();
            ((Host) app).shellBack("Wi-Fi 붙음");
        }
    });

    /** 설정 '무선 디버깅 쓰기' 가 바뀌었다 */
    public void useChanged() { rule.useChanged(); }

    /**
     * 켜져 있던 것을 종료 타일이 껐다: 사람이 끈 것이 아니므로 다음에 Pocketop 을 열면 다시 켠다. 곧 프로세스를 내리므로 바로 적는다 (commit).
     *
     * @param c 아무 Context
     */
    @android.annotation.SuppressLint("ApplySharedPref")
    public static void turnedOffByQuit(Context c) { prefs(c).edit().remove(DONE_BOOT).commit(); }

    /**
     * 종료가 상주를 내리기 전에 묻는다: 다음에 열 때 무선 디버깅을 다시 켜야 하는데, 상주가 내려간 뒤에는 그것을 알 수 없는 폰인지 (ADR-0076).
     * 값이 읽히는 폰은 끄는 순간의 값과 다음 시작 때의 확인({@link WirelessAutoOff#start})으로 충분하다.
     *
     * @param c 아무 Context
     * @return 켜져 있거나 스스로 끄기가 꺼 둔 것인데 앱이 값을 읽지 못한다
     */
    public static boolean comesBackAfterQuit(Context c) {
        DebugFlags flags = DebugFlags.of(c);
        return flags.known(DebugFlag.WIRELESS) == Known.ON && !flags.readable(DebugFlag.WIRELESS)
                || WirelessAutoOff.of(c).keepsOff() && !flags.readable(DebugFlag.USB);
    }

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
    @Override public Known wireless() { return WirelessDebugging.known(app); }
    @Override public boolean resident() { return ShellWorker.of(app).alive(); }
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
        net.registerNetworkCallback(wifi(), cb, main);
    }
}
