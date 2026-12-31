package io.github.gjaku1031.pocketop.pacesetter;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.nsd.NsdManager;
import android.util.Log;

import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.text.NotShown;

import java.io.File;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 무선 디버깅 연결 하나({@link PhoneLink})의 기기 쪽: adb 와 포트 찾기를 쥐고, 모니터가 꽂혔는지와 무선 디버깅이 꺼지는 것을 전한다.
 * 프로세스에 하나이고 메인 프로세스에서만 쓴다: 다른 프로세스가 제 것을 만들면 같은 소켓 파일을 두고 서로의 서버를 지운다
 */
public final class PhoneLinkFeed {
    @android.annotation.SuppressLint("StaticFieldLeak")   // 쥐고 있는 것은 앱 Context 다
    private static PhoneLinkFeed instance;

    /** 어느 adb 를 쓰는지 정하는 곳은 여기 하나다 (ADR-0086). 꽂지 않으면 우분투 안의 것 */
    private static LocalAdb.Factory engine = c -> new GuestAdb(home(c));

    /** {@link #of} 를 처음 부르기 전에 */
    static synchronized void plug(LocalAdb.Factory f) {
        if (instance != null) throw new IllegalStateException("adb 를 이미 쓰고 있다");
        engine = f;
    }

    /** adb 의 HOME: 페어링 키가 여기에만 있다 */
    static File home(Context c) { return new File(c.getFilesDir(), "pacesetter-adb"); }

    /**
     * 프로세스에 하나인 것. 처음 부를 때 만든다.
     *
     * @param c 아무 Context (앱 Context 로 바꿔 쥔다)
     * @return 늘 같은 것
     */
    public static synchronized PhoneLinkFeed of(Context c) {
        if (instance == null) instance = new PhoneLinkFeed(c.getApplicationContext());
        return instance;
    }

    private final Context app;
    final LocalAdb adb;
    final AdbPorts ports;
    final PhoneLink link;
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "pocketop-adb-link");
        t.setDaemon(true);
        return t;
    });
    /** 메인 스레드에서 */
    private Monitor monitor;

    private PhoneLinkFeed(Context app) {
        this.app = app;
        SharedPreferences prefs = app.getSharedPreferences(MonitorPacesetter.PREFS, Context.MODE_PRIVATE);
        adb = engine.create(app);
        ports = new AdbPorts(app.getSystemService(NsdManager.class), prefs);
        link = new PhoneLink(adb.cmd, adb, ports, new PhoneLink.Host() {
            @Override public void later(long ms, Runnable r) { worker.schedule(r, ms, TimeUnit.MILLISECONDS); }
            @Override public void log(@NotShown("로그") String line) { Log.i(MonitorPacesetter.TAG, line); }
            @Override public boolean mayTry() { return DebugFlags.of(app).mayTry(); }
            @Override public void tried(PhoneLink.Reached r) { DebugFlags.of(app).tried(r.sawPort()); }
        });
        // 모르면 놓는다: 꺼졌으면 이미 끊긴 연결이고, 켜졌으면 붙어 있던 것이 없다
        WirelessDebugging.watch(app, () -> { if (WirelessDebugging.known(app) != Known.ON) link.drop(); });
    }

    /**
     * 모니터 module 을 듣기 시작한다 (메인 스레드, 여러 번 불러도 한 번).
     *
     * @param m 모니터 module
     */
    public void follow(Monitor m) {
        if (monitor != null) return;
        monitor = m;
        m.listen(this::look);
        io.github.gjaku1031.pocketop.shellworker.ShellWorker.of(app).addObserver(this::look);
        look();
    }

    /** 설정 '무선 디버깅 쓰기' 가 바뀌었다 (메인 스레드): 끄면 남은 것을 치우는 일이 끝나고 곧 끊는다 */
    public void useChanged() { look(); }

    /** 우분투를 갈아 끼운다 (아무 스레드): 서버도 우분투의 프로그램이라, 쥐고 있으면 다 끝나기를 기다리는 쪽({@code GuestStop})이 헛되이 기다린다 */
    public void ubuntuOff() { link.drop(); }

    /**
     * 모니터가 꽂힌 동안 연결을 쥘지: 30분마다 도는 메모리 정리가 알림을 다시 띄우지 않게 쥔다 (ADR-0025 결정 3). 일꾼 상주가 살아 있으면 쥐지 않는다:
     * 꽂힌 동안의 셸 일(메모리 정리·기준 화면·사용량)은 상주가 한다 (ADR-0073). 그러면 "무선 디버깅 연결됨" 알림이 남지 않는다
     */
    private void look() {
        boolean worker = io.github.gjaku1031.pocketop.shellworker.ShellWorker.of(app).alive();
        link.keep(monitor != null && monitor.connected() && PocketopSettings.wirelessUse(app) && !worker);
    }
}
