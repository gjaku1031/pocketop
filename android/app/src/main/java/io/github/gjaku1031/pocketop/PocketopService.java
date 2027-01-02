package io.github.gjaku1031.pocketop;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Log;

import io.github.gjaku1031.pocketop.command.PocketopCommands;
import io.github.gjaku1031.pocketop.guest.UbuntuSetup;
import io.github.gjaku1031.pocketop.guest.GuestWork;
import io.github.gjaku1031.pocketop.session.KeepAwake;
import io.github.gjaku1031.pocketop.session.SessionNotice;
import io.github.gjaku1031.pocketop.session.TimeZoneWatch;
import io.github.gjaku1031.pocketop.setup.Guide;
import io.github.gjaku1031.pocketop.text.Texts;

/**
 * 세션 유지용 포그라운드 서비스. 프로세스를 붙잡아 두어, 화면이 닫히거나 최근 앱에서 지워도
 * 세션({@link Session}: 셸·ssh)이 이어진다. (앱 재설치·강제 종료 시엔 끊김)
 * 업데이트·재부팅 뒤에는 {@link AutoStartReceiver} 가, 그래도 꺼져 있으면 {@link WatchdogJob} 이 다시 띄운다.
 */
public class PocketopService extends Service {
    static final String CHANNEL = "pocketop";
    static final String TAG = "PocketopService";
    private static final int NOTICE = 1;

    private static PowerManager.WakeLock wake;
    private static volatile boolean running;
    /** 매체 쪽 다시 걸기 ({@link #refreshForeground}): startForeground 만 다시 부른다 */
    static final String ACTION_MEDIA = "io.github.gjaku1031.pocketop.MEDIA_FOREGROUND";
    /** 상시 알림의 단추: Windows 프로그램 준비의 '나중에'·'다시 시도' */
    static final String ACTION_WINE_LATER = "io.github.gjaku1031.pocketop.WINE_LATER", ACTION_WINE_RETRY = "io.github.gjaku1031.pocketop.WINE_RETRY";

    /** 서비스가 이 프로세스에 떠 있는지. 감시 작업({@link WatchdogJob})이 띄울지 판단할 때 본다 */
    static boolean isRunning() { return running; }

    /** 띄운다. 떠 있으면 wake lock 을 지금 상태에 맞춘다: 부르는 쪽은 정하지 않는다 ({@link KeepAwake}) */
    static void start(Context c) { launch(c, new Intent(c, PocketopService.class)); }

    /** 사용자가 앱의 화면을 열었다 */
    static void opened(Context c) {
        keepAwake(c, false).opened();
        start(c);
    }

    /** 이 서비스는 뜨면서 첫 알림 채널을 만든다: 설치 가이드가 알림의 까닭을 보일 때까지 띄우지 않는다 ({@link Guide#holdsNotices}) */
    private static void launch(Context c, Intent i) {
        if (Guide.of(c).holdsNotices()) {
            Log.i(TAG, "설치 가이드의 권한 단계 전이라 띄우지 않음");
            resumeCut(c.getApplicationContext());   // 서비스를 기다리지 않는다: 명령으로 깔던 우분투일 수 있다
        } else c.startForegroundService(i);
    }

    private static final java.util.concurrent.atomic.AtomicBoolean resumed = new java.util.concurrent.atomic.AtomicBoolean();

    /** 앞 프로세스가 하다 죽은 일을 차례로 잇는다. 우분투 일이 먼저다. 프로세스에 한 번만 한다 */
    private static void resumeCut(Context app) {
        if (!resumed.compareAndSet(false, true)) return;
        new Thread(() -> {
            UbuntuSetup.get(app);   // 끊긴 다시 설치나 가져오기가 바꾸다 만 우분투를 먼저 제자리로 돌린다
            PocketopCommands.get(app).resumeCut();
            EngineParts.resumed(app);
        }, "pocketop-resume-cut").start();
    }

    /**
     * 게스트가 폰 카메라·마이크를 연다: 포그라운드 서비스를 다시 걸어 형식(camera|microphone)을 받은 권한대로 단다.
     * 두 번째부터의 startForeground 는 안드로이드가 그때 앱이 보이는지 다시 보지만, 한 번 얻은 카메라·마이크(while-in-use)는 잃지 않는다.
     * 카메라({@code camera})·마이크({@code media.Mic})가 장치를 열기 바로 전에 부른다
     *
     * @param c 아무 Context
     */
    public static void mediaOpening(Context c) { launch(c, new Intent(c, PocketopService.class).setAction(ACTION_MEDIA)); }

    /**
     * 앱의 화면이 보일 때마다 포그라운드 서비스를 다시 건다. 서비스가 아직 없으면 띄운다
     *
     * @param c 아무 Context
     */
    public static void refreshForeground(Context c) {
        keepAwake(c, false).opened();
        mediaOpening(c);
    }

    /**
     * 긴 일(우분투 설치)을 하는 동안 프로세스가 죽지 않게 포그라운드 서비스를 띄운다. wake lock 은 일이 도는 동안 쥔다 ({@link KeepAwake}).
     *
     * @param c 아무 Context
     */
    public static void keepAlive(Context c) { start(c); }

    @Override public void onCreate() {
        super.onCreate();
        running = true;
        Context app = getApplicationContext();
        WatchdogJob.schedule(app);
        // 업데이트 확인: 지금 한 번, 그 뒤 한 시간마다. 새 버전은 Pocketop 알림이 묻는다 (update/UpdateOffer)
        io.github.gjaku1031.pocketop.update.Updater.get(app).startPeriodic();
        // 기준 화면을 모니터로: 지금 모니터가 있으면 걸고, 그 뒤 꽂을 때마다. Activity 가 없어도 듣는다
        io.github.gjaku1031.pocketop.pacesetter.MonitorPacesetter.of(app).start();
        // 무선 디버깅 연결 하나를 모니터가 꽂힌 동안 쥔다: 일마다 새로 붙으면 안드로이드가 그때마다 알림을 띄운다
        io.github.gjaku1031.pocketop.pacesetter.PhoneLinkFeed.of(app).follow(io.github.gjaku1031.pocketop.pacesetter.MonitorFeed.of(app).monitor());
        // 페어링한 키가 7일 뒤에 풀리지 않게
        io.github.gjaku1031.pocketop.pacesetter.AndroidKeyExpiry.of(app).start();
        io.github.gjaku1031.pocketop.pacesetter.ActualRefreshFeed.of(app);   // 도는 주사율을 듣기 시작한다: 문라이트·데스크탑보다 먼저 재 둔다
        // 목표보다 낮게(60Hz) 붙은 꽂음을 머리줄·모니터 구석에 한 번 알린다: 경주가 진 것을 아무 말 없이 두지 않는다
        io.github.gjaku1031.pocketop.pacesetter.SlowPlug.of(app).start(app);
        // 메인 프로세스만 죽었다 다시 떴으면 돌고 있는 데스크탑을 묶는다. 아래의 메모리 정리보다 먼저: 안 묶으면 그것이 데스크탑을 죽인다 (F-150)
        compositor = new io.github.gjaku1031.pocketop.gui.CompositorHold(app);
        compositor.holdIfRunning();
        // 메모리 정리: 모니터가 켜져 있는 동안 폰의 메모리가 모자랄 때만. Activity 가 없어도
        io.github.gjaku1031.pocketop.memory.MemoryKeeper.of(app).follow(io.github.gjaku1031.pocketop.pacesetter.MonitorFeed.of(app).monitor());
        // 일꾼 상주 (ADR-0073): 살아 있는지 지금과 모니터를 꽂을 때 묻는다. 띄우기는 아래 경주의 셸 길이 열릴 때 같이 한다
        io.github.gjaku1031.pocketop.shellworker.ShellWorker.of(app).follow(io.github.gjaku1031.pocketop.pacesetter.MonitorFeed.of(app).monitor());
        // 자식 프로세스 한도 풀기: 모니터가 꽂힐 때와 셸 길이 막 됐을 때. 안 풀면 안드로이드가 데스크탑의 프로그램을 죽인다
        io.github.gjaku1031.pocketop.childlimit.ChildProcessLimitKeeper.of(app).follow(
                io.github.gjaku1031.pocketop.pacesetter.MonitorFeed.of(app).monitor(), io.github.gjaku1031.pocketop.pacesetter.MonitorPacesetter.of(app));
        // 연결 순간 경주 (설정 monitorHz 기본 120): 켜 두었으면 셸 uid 의 상주가 모니터를 꽂기 전부터 떠 있게 한다 (release 빌드도)
        io.github.gjaku1031.pocketop.connectrace.ConnectRace.of(app).start();
        // 입력을 셸에서 읽는 길 (ADR-0037, 기본 끔): 켜 두었으면 입력 상주가 떠 있게 하고, 키보드·마우스가 가는 곳을 알림 글에 둔다
        io.github.gjaku1031.pocketop.shellinput.ShellInput.of(app).start();
        io.github.gjaku1031.pocketop.shellinput.ShellInput.of(app).watchNotice(noticeChanged);
        // 재부팅이 끈 무선 디버깅을 다시 켠다. 켜지면 위의 기준 화면과 경주가 듣고 붙는다
        // 사람이 켠 무선 디버깅을 가리려면 다시 켜기보다 먼저 듣는다
        io.github.gjaku1031.pocketop.pacesetter.WirelessAutoOff.of(app).start();
        io.github.gjaku1031.pocketop.pacesetter.AndroidWirelessReturn.of(app).start();
        // 명령 소켓 (ADR-0070): 우분투의 pocketop 이 /run/pocketop/pocketop.sock 으로 붙는다. 화면이 없어도 세션이 사는 동안 듣는다
        PocketopCommands.get(app).start();
        // 앱 로그는 늘 파일로 돌려 가며 쓴다: 문제 보고가 지난 일을 담는다
        io.github.gjaku1031.pocketop.report.AndroidReport.keepLog(app);
        resumeCut(app);
        // 게스트 웹캠: 게스트 /dev/video0 이 붙는 /run/pocketop/camera.sock. 카메라는 게스트가 스트림을 켤 때만 연다
        io.github.gjaku1031.pocketop.camera.CameraFeed.get(app).start();
        io.github.gjaku1031.pocketop.capability.DexWatch.start(app);   // DeX 가 모니터를 가져가면 Pocketop 알림
        EngineParts.serviceStarted(app);
        // 우분투를 까는 동안의 진행을 상시 알림에
        UbuntuSetup.get(app).addListener(jobListener);
        GuestWork.PROCESS.addObserver(workListener);
        workListener.run();   // 이 서비스를 띄운 일은 이미 시작됐을 수 있다 (keepAlive)
        // 켜 둔 우분투 셸도 폰의 시간대를 따르게
        zoneOff = TimeZoneWatch.on(app, () -> new Thread(io.github.gjaku1031.pocketop.guest.Guest.get()::syncTimeZone, "pocketop-timezone").start());
    }

    /** 받는 바이트마다 불린다: 1초에 한 번만 알림을 고친다 */
    private static final long NOTICE_MS = 1000;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final java.util.concurrent.atomic.AtomicBoolean noticeDue = new java.util.concurrent.atomic.AtomicBoolean();
    private final UbuntuSetup.Listener jobListener = () -> { if (noticeDue.compareAndSet(false, true)) main.postDelayed(this::updateNotice, NOTICE_MS); };
    /** 설치나 백업이 시작되고 끝남. 시작할 때 바로 적는다: 알림을 고칠 때(1초 뒤) 보면 곧바로 실패한 일은 이미 끝나 있다 */
    private final Runnable workListener = () -> {
        if (GuestWork.PROCESS.now() != null) seen = false;
        main.post(this::applyAwake);
        jobListener.onChanged();
    };
    /** 키보드·마우스가 가는 곳이 바뀜: 글만 고친다 (startForeground 를 다시 부르면 카메라·마이크 자격을 다시 본다) */
    private final Runnable noticeChanged = this::updateNotice;
    /** 지금 알림에 뜬 것. startForeground 전에는 null */
    private SessionNotice shown;
    /** 마지막 우분투 일이 끝난 뒤 사람이 앱을 보았다 */
    private volatile boolean seen = true;

    private void updateNotice() {
        noticeDue.set(false);
        if (!running || shown == null) return;   // startForeground 전에는 고칠 알림이 없다
        SessionNotice now = now();
        if (!now.equals(shown)) getSystemService(NotificationManager.class).notify(NOTICE, build(now));
    }

    private SessionNotice now() { return SessionNotice.of(UbuntuSetup.get(this), seen, io.github.gjaku1031.pocketop.shellinput.ShellInput.of(this).notice()); }

    private Notification build(SessionNotice s) {
        shown = s;
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, PocketopActivity.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder b = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_manage)
                .setContentTitle(s.title())
                .setContentText(s.text())
                .setContentIntent(open)
                .setOnlyAlertOnce(true)
                .setOngoing(true);
        if (s.percent() != SessionNotice.NONE) b.setProgress(100, Math.max(0, s.percent()), s.percent() == SessionNotice.UNKNOWN);
        UbuntuSetup g = UbuntuSetup.get(this);
        if (g.inVm()) b.setStyle(new Notification.BigTextStyle().bigText(s.text()));   // 까는 것이 안 된 까닭과 할 일은 두 줄을 넘는다
        // Windows 프로그램 준비: 도는 동안은 '나중에'(데스크톱을 바로 연다), 안 됐으면 '다시 시도'
        if (g.wineFinishHolding()) b.addAction(wineAction(ACTION_WINE_LATER, R.string.wine_finish_later));
        else if (g.wineFinishNeeded()) b.addAction(wineAction(ACTION_WINE_RETRY, R.string.wine_finish_retry));
        return b.build();
    }

    private Notification.Action wineAction(String action, int label) {
        PendingIntent p = PendingIntent.getService(this, action.hashCode(), new Intent(this, PocketopService.class).setAction(action),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Action.Builder(null, Texts.get(label), p).build();
    }

    /** 알림 단추를 눌렀다 */
    private void wineButton(String action) {
        UbuntuSetup g = UbuntuSetup.get(this);
        if (ACTION_WINE_LATER.equals(action)) {
            if (g.wineFinishLater()) Log.i(TAG, "Windows 프로그램 준비: 알림의 '나중에'");
        } else if (ACTION_WINE_RETRY.equals(action)) {
            new Thread(() -> {
                String why = g.wineFinishRetry();
                if (why != null) main.post(() -> android.widget.Toast.makeText(this, Texts.get(R.string.wine_finish_failed) + ": " + why, android.widget.Toast.LENGTH_LONG).show());
            }, "pocketop-wine-retry").start();
        }
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && (ACTION_WINE_LATER.equals(intent.getAction()) || ACTION_WINE_RETRY.equals(intent.getAction()))) wineButton(intent.getAction());
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, Texts.get(R.string.session_channel), NotificationManager.IMPORTANCE_LOW));
        if (GuestWork.PROCESS.now() == null && intent != null && ACTION_MEDIA.equals(intent.getAction())) seen = true;   // 화면이 보일 때마다 이 길로 온다
        startForeground(NOTICE, build(now()), mediaTypes());
        applyAwake();
        return START_STICKY;
    }

    /**
     * 포그라운드 서비스 형식: 받은 권한만큼 카메라·마이크. 매니페스트의 camera|microphone 안에서 고른다.
     * targetSdk 28 에서는 형식이 아니라 'Pocketop 이 보일 때 startForeground 를 불렀는지'가 화면이 꺼진 동안의 카메라·마이크를 정한다
     * (PocketopActivity.onResume 이 다시 부른다). 권한 없이 형식을 달면 안드로이드 14+ 가 경고하므로 받은 것만 단다. 권한을 받은 뒤에는
     * 권한 창이 닫히며 onResume 이 다시 불러 형식이 늘어난다
     */
    private int mediaTypes() {
        int t = 0;
        if (checkSelfPermission(android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED)
            t |= android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA;
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED)
            t |= android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
        return t;
    }

    /** @param setting 앱이 지킬 설정 ({@link KeepAwake.Port#setting}) */
    private static KeepAwake keepAwake(Context c, boolean setting) {
        android.content.SharedPreferences opened = c.getSharedPreferences("pocketop-opened", Context.MODE_PRIVATE);
        return new KeepAwake(new KeepAwake.Port() {
            @Override public boolean setting() { return setting; }
            @Override public boolean busy() { return GuestWork.PROCESS.now() != null; }
            @Override public String life() {
                try {
                    return android.provider.Settings.Global.getInt(c.getContentResolver(), android.provider.Settings.Global.BOOT_COUNT, 0)
                            + ":" + c.getPackageManager().getPackageInfo(c.getPackageName(), 0).lastUpdateTime;
                } catch (android.content.pm.PackageManager.NameNotFoundException e) { throw new IllegalStateException(e); }   // 저 자신이다
            }
            @Override public String openedLife() { return opened.getString("life", null); }
            @Override public void openedLife(String life) { opened.edit().putString("life", life).apply(); }
        });
    }

    /** wake lock 을 지금 상태에 맞춘다. 메인 스레드 */
    private void applyAwake() {
        if (!running) return;
        boolean setting = "on".equals(new io.github.gjaku1031.pocketop.settings.PocketopSettings(this).getString(io.github.gjaku1031.pocketop.settings.PocketopSettings.KEEP_AWAKE));
        boolean on = keepAwake(this, EngineParts.keepAwake(getApplicationContext(), setting)).wanted();
        if (on && wake == null) {
            wake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "pocketop:session");
            wake.acquire();
            Log.i(TAG, "wake lock on");
        } else if (!on && wake != null) {
            wake.release();
            wake = null;
            Log.i(TAG, "wake lock off");
        }
    }

    /** 화면 없이 되살아난 동안 컴포지터를 붙잡는 것 (F-150) */
    private io.github.gjaku1031.pocketop.gui.CompositorHold compositor;

    /** 시간대 듣기를 그만두는 것 */
    private Runnable zoneOff;

    @Override public void onDestroy() {
        running = false;
        compositor.release();
        io.github.gjaku1031.pocketop.shellinput.ShellInput.of(this).unwatchNotice(noticeChanged);
        UbuntuSetup.get(this).removeListener(jobListener);
        GuestWork.PROCESS.removeObserver(workListener);
        main.removeCallbacksAndMessages(null);
        if (zoneOff != null) { zoneOff.run(); zoneOff = null; }
        io.github.gjaku1031.pocketop.update.Updater.get(this).stopPeriodic();
        if (wake != null) { wake.release(); wake = null; }
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
