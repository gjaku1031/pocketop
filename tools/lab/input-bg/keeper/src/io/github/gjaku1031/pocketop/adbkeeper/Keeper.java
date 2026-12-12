package io.github.gjaku1031.pocketop.adbkeeper;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;

import java.io.OutputStream;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.util.ArrayDeque;

/**
 * 무선 디버깅 지킴이 (시험 도구): 무선 디버깅이 꺼진 채 정한 시간이 지나면 다시 켠다.
 * <p>
 * 무선 디버깅을 끄는 시험(셸 쪽 프로그램이 같이 죽는지, 죽으면 입력이 폰으로 돌아오는지)은 그 무선 디버깅이 폰으로 가는 유일한 통로라,
 * 되살리는 쪽이 폰 안에 먼저 떠 있어야 한다. 셸에서 띄운 것은 adbd 와 함께 죽으므로 앱 프로세스로 둔다.
 * USB 디버깅 스위치를 건드리거나 USB 기능이 바뀌어 adbd 가 다시 뜰 때도 시스템이 무선 디버깅을 내리는데, 그때도 다시 켠다.
 * <pre>
 * adb install -r out/adbkeeper.apk
 * adb shell pm grant io.github.gjaku1031.pocketop.adbkeeper android.permission.WRITE_SECURE_SETTINGS
 * adb shell am start-foreground-service -n io.github.gjaku1031.pocketop.adbkeeper/.Keeper --ei grace 20 --ei minutes 60 --es tell 192.0.2.10:47700
 * adb logcat -s AdbKeeper          # "살아 있음" 줄이 2초마다 늘어나는 것을 본 뒤에만 끈다
 * adb shell am start-foreground-service -n io.github.gjaku1031.pocketop.adbkeeper/.Keeper --es cmd stop
 * </pre>
 * {@code grace}: 꺼진 것을 본 뒤 다시 켜기까지의 초 (그 사이가 "꺼진 동안" 의 시험 시간). {@code minutes}: 이만큼 지나면 스스로 끝난다.
 * {@code tell}: 다시 켠 뒤 새 포트(켤 때마다 바뀐다)를 알릴 시험 컴퓨터의 주소. 거기서 {@code nc -lk 47700} 같은 것으로 듣는다.
 * 깨어 있게 잠금을 쥔다: 폰이 잠들면 타이머가 멈춰 다시 켜지 못한다.
 */
public class Keeper extends Service {
    static final String TAG = "AdbKeeper";
    private static final String WIFI_ADB = "adb_wifi_enabled";
    private static final long TICK_MS = 2_000;

    private final Handler main = new Handler(Looper.getMainLooper());
    private PowerManager.WakeLock awake;
    private long graceMs = 20_000, endAt, offSince;
    private String tellHost;
    private int tellPort, ticks;
    private boolean running, finding;

    @Override public void onCreate() {
        super.onCreate();
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("keeper", "ADB Keeper", NotificationManager.IMPORTANCE_LOW));
        startForeground(1, new Notification.Builder(this, "keeper").setSmallIcon(android.R.drawable.ic_menu_manage)
                .setContentTitle("ADB Keeper").setOngoing(true).build());
        awake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "adbkeeper:tick");
        awake.acquire();
    }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        if (i != null && "stop".equals(i.getStringExtra("cmd"))) {
            Log.i(TAG, "끝내라는 명령");
            stopSelf();
            return START_NOT_STICKY;
        }
        if (i != null) {
            graceMs = i.getIntExtra("grace", 20) * 1000L;
            endAt = SystemClock.elapsedRealtime() + i.getIntExtra("minutes", 60) * 60_000L;
            String tell = i.getStringExtra("tell");
            int colon = tell == null ? -1 : tell.lastIndexOf(':');
            tellHost = colon > 0 ? tell.substring(0, colon) : null;
            tellPort = colon > 0 ? Integer.parseInt(tell.substring(colon + 1)) : 0;
        }
        Log.i(TAG, "지킴이 시작: 꺼진 지 " + graceMs / 1000 + "초면 다시 켬, 알릴 곳 " + (tellHost == null ? "없음" : "있음") + ", 쓰기 권한 "
                + (checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") == 0 ? "있음" : "없음 (pm grant 가 먼저다)"));
        if (!running) {
            running = true;
            main.post(tick);
        }
        // 죽었다 되살아나면 인텐트를 다시 받는다: 시험 도중의 값을 잃지 않게
        return START_REDELIVER_INTENT;
    }

    @Override public void onDestroy() {
        running = false;
        main.removeCallbacksAndMessages(null);
        if (awake.isHeld()) awake.release();
        Log.i(TAG, "지킴이 끝");
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent i) { return null; }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!running) return;
            long now = SystemClock.elapsedRealtime();
            if (now >= endAt) { Log.i(TAG, "정한 시간이 지나 끝냄"); stopSelf(); return; }
            int wifi = Settings.Global.getInt(getContentResolver(), WIFI_ADB, -1);
            if (wifi == 1) {
                if (offSince != 0) {
                    say("다시 켜짐 (꺼진 것을 본 뒤 " + (now - offSince) / 1000 + "초)");
                    offSince = 0;
                    // adbd 가 포트를 알리기까지 조금 걸린다
                    main.postDelayed(Keeper.this::findPort, 1_500);
                }
            } else if (offSince == 0) {
                offSince = now;
                say("꺼진 것을 봄 (값 " + wifi + "), " + graceMs / 1000 + "초 뒤 다시 켬");
            } else if (now - offSince >= graceMs) {
                try {
                    Settings.Global.putInt(getContentResolver(), WIFI_ADB, 1);
                    say("켜기 시도 → 값 " + Settings.Global.getInt(getContentResolver(), WIFI_ADB, -1));
                } catch (SecurityException e) {
                    say("켜지 못함: 쓰기 권한 없음");
                }
            }
            Log.i(TAG, "살아 있음 " + ticks++ + " wifi=" + wifi + " usb=" + Settings.Global.getInt(getContentResolver(), Settings.Global.ADB_ENABLED, -1));
            main.postDelayed(this, TICK_MS);
        }
    };

    private void say(String line) {
        Log.i(TAG, line);
        tell(line);
    }

    /** 이 폰이 알리는 무선 디버깅 포트를 찾아 알린다. 같은 망의 다른 기기 것도 보이므로 이 폰의 주소인 것만 */
    private void findPort() {
        if (finding) return;
        finding = true;
        NsdManager nsd = getSystemService(NsdManager.class);
        ArrayDeque<NsdServiceInfo> queue = new ArrayDeque<>();
        boolean[] busy = {false};
        Runnable[] next = new Runnable[1];
        // 풀기는 한 번에 하나만 된다 (겹치면 FAILURE_ALREADY_ACTIVE): 줄을 세운다
        next[0] = () -> {
            NsdServiceInfo s = busy[0] ? null : queue.poll();
            if (s == null) return;
            busy[0] = true;
            nsd.resolveService(s, new NsdManager.ResolveListener() {
                @Override public void onResolveFailed(NsdServiceInfo info, int error) { done(); }
                @Override public void onServiceResolved(NsdServiceInfo info) {
                    if (mine(info.getHost())) say("adb 포트 " + info.getPort());
                    done();
                }
                private void done() { main.post(() -> { busy[0] = false; next[0].run(); }); }
            });
        };
        NsdManager.DiscoveryListener found = new NsdManager.DiscoveryListener() {
            @Override public void onStartDiscoveryFailed(String type, int error) { say("포트 찾기를 시작하지 못함 " + error); finding = false; }
            @Override public void onStopDiscoveryFailed(String type, int error) { }
            @Override public void onDiscoveryStarted(String type) { }
            @Override public void onDiscoveryStopped(String type) { }
            @Override public void onServiceLost(NsdServiceInfo s) { }
            @Override public void onServiceFound(NsdServiceInfo s) { main.post(() -> { queue.add(s); next[0].run(); }); }
        };
        nsd.discoverServices("_adb-tls-connect._tcp", NsdManager.PROTOCOL_DNS_SD, found);
        main.postDelayed(() -> {
            try { nsd.stopServiceDiscovery(found); } catch (IllegalArgumentException e) { /* 시작하지 못했다 */ }
            finding = false;
        }, 20_000);
    }

    private static boolean mine(InetAddress a) {
        try { return NetworkInterface.getByInetAddress(a) != null; } catch (Exception e) { return false; }
    }

    /** 시험 컴퓨터에 한 줄 (뒷 스레드, 닿을 때까지 1분). 알릴 곳이 없으면 로그뿐 */
    private void tell(String line) {
        String host = tellHost;
        int port = tellPort;
        if (host == null) return;
        new Thread(() -> {
            for (int i = 0; i < 20; i++) {
                try (Socket s = new Socket(host, port)) {
                    OutputStream o = s.getOutputStream();
                    o.write((line + "\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    o.flush();
                    return;
                } catch (Exception e) {
                    try { Thread.sleep(3_000); } catch (InterruptedException x) { return; }
                }
            }
        }, "keeper-tell").start();
    }
}
