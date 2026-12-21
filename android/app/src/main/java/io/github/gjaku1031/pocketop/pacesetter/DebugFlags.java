package io.github.gjaku1031.pocketop.pacesetter;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.ContentObserver;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.capability.Api;
import io.github.gjaku1031.pocketop.shellworker.ShellWorker;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 폰의 디버깅 설정 셋을 읽고 듣는 하나뿐인 자리 (ADR-0076). 안드로이드 17 은 이 값들을 제3자 앱에 늘 0 으로 줄 수 있어, 읽은 값을 그대로 믿지 않고
 * {@link FlagReading} 의 규칙으로 켜짐·꺼짐·모름을 가른다. 안드로이드 16 이하에서는 읽은 값 그대로이고 상주에게 묻지도 않는다.
 * 프로세스에 하나 ({@link #of}), 메인 프로세스에서만 (일꾼 상주의 문을 메인이 쥔다).
 */
public final class DebugFlags {
    /** 이번 부팅에 1 로 읽었다는 표시의 앞말: 값은 {@code BOOT_COUNT} (이 기기의 것: {@link MonitorPacesetter#PREFS}) */
    private static final String SEEN = "debugFlagSeen.";

    @android.annotation.SuppressLint("StaticFieldLeak")   // 쥐고 있는 것은 앱 Context 다
    private static DebugFlags instance;

    /**
     * 프로세스에 하나인 것. 처음 부를 때 만들고 설정의 바뀜을 듣기 시작한다.
     *
     * @param c 아무 Context (앱 Context 로 바꿔 쥔다)
     * @return 늘 같은 것
     */
    public static synchronized DebugFlags of(Context c) {
        if (instance == null) instance = new DebugFlags(c.getApplicationContext());
        return instance;
    }

    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final FlagReading reading;
    private final Map<DebugFlag, List<Runnable>> watchers = new EnumMap<>(DebugFlag.class);
    private final List<Runnable> toldWatchers = new CopyOnWriteArrayList<>();
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "pocketop-flags");
        t.setDaemon(true);
        return t;
    });

    private DebugFlags(Context app) {
        this.app = app;
        ShellWorker resident = ShellWorker.of(app);
        SharedPreferences prefs = app.getSharedPreferences(MonitorPacesetter.PREFS, Context.MODE_PRIVATE);
        int boot = Settings.Global.getInt(app.getContentResolver(), Settings.Global.BOOT_COUNT, 0);
        reading = new FlagReading(new FlagReading.Phone() {
            @Override public Integer raw(DebugFlag f) {
                try {
                    return Settings.Global.getInt(app.getContentResolver(), f.setting, 0);
                } catch (SecurityException e) {
                    return null;
                }
            }
            @Override public boolean mayHide() { return Api.android17(); }
            @Override public boolean seenOn(DebugFlag f) { return prefs.getInt(SEEN + f.setting, -1) == boot; }
            @Override public void markSeenOn(DebugFlag f) { prefs.edit().putInt(SEEN + f.setting, boot).apply(); }
            @Override public boolean residentAlive() { return resident.alive(); }
            @Override public String askResident() { return resident.debugFlags(); }
            @Override public long nowMs() { return SystemClock.elapsedRealtime(); }
        });
        for (DebugFlag f : DebugFlag.values()) {
            watchers.put(f, new CopyOnWriteArrayList<>());
            app.getContentResolver().registerContentObserver(Settings.Global.getUriFor(f.setting), false, new ContentObserver(main) {
                @Override public void onChange(boolean self) { changed(f); }
            });
        }
        resident.addObserver(() -> {
            if (!Api.android17()) return;
            if (resident.alive()) ask(null);
            else { reading.residentGone(); toldChanged(); }
        });
    }

    /**
     * 그 설정을 지금 어디까지 아는지. 막히지 않아 메인 스레드에서도 부른다. 모르는 값이면 뒷 스레드에서 상주에게 물어 두고, 답이 다르면
     * {@link #onTold} 로 알린다.
     *
     * @param f 설정
     * @return 켜짐·꺼짐·모름
     */
    public Known known(DebugFlag f) {
        if (reading.stale(f)) ask(null);
        return reading.known(f);
    }

    /**
     * {@link #known} 과 같되 모르면 살아 있는 상주에게 물어 기다린다. 뒷 스레드에서만.
     *
     * @param f 설정
     * @return 켜짐·꺼짐, 상주도 없으면 모름
     */
    Known sure(DebugFlag f) { return reading.sure(f); }

    /** 살아 있는 상주에게 셋을 다시 묻고 기다린다 (뒷 스레드에서만): 끄는 결정과 {@code pocketop status} 는 지금 값이라야 한다 */
    public void refresh() { if (reading.refresh()) toldChanged(); }

    /**
     * 무선 디버깅에 붙어 볼 만한지: 켜져 있거나, 모르는데 헛되이 붙어 본 뒤 쉬는 동안이 아니다. 막히지 않는다.
     *
     * @return 붙어 볼 만하다
     */
    public boolean mayReach() { return reading.mayReach(); }

    /**
     * 앱이 그 값을 스스로 읽을 수 있는지. 안드로이드 16 이하는 늘 그렇다.
     *
     * @param f 설정
     * @return 읽은 값이 진짜 값이라고 볼 수 있다
     */
    public boolean readable(DebugFlag f) { return reading.sight(f) == FlagReading.Sight.READABLE; }

    /** 포트를 찾아 나서도 되는지 ({@link FlagReading#mayTry}) */
    boolean mayTry() { return reading.mayTry(); }

    /** 셸에 붙어 본 결과: adbd 를 찾았는지 */
    void tried(boolean found) {
        if (found) reading.reached(); else reading.missed();
        if (Api.android17()) toldChanged();
    }

    /** 붙는 것이 값지거나 붙을 수 있게 됐을 때 (모니터 꽂힘, Wi-Fi 붙음): 쉬는 중이라도 한 번 붙어 볼 수 있게 한다 */
    void nudge() {
        if (!Api.android17()) return;
        reading.nudge();
        AdbPorts.scanAgain();
    }

    /** 앱이 무선 디버깅을 켜거나 껐거나, 페어링을 시작한다: 들은 것은 이제 옛것이다. 바뀜 소식이 오지 않는 폰이라도 바로 붙어 볼 수 있게 한다 */
    void expectChange() {
        if (!Api.android17()) return;
        reading.changed();
        AdbPorts.scanAgain();
    }

    /**
     * 설정이 바뀔 때마다 부를 것을 단다 (메인 스레드에서 부른다). 앱이 값을 읽지 못하면 상주에게 물어본 뒤에 부르므로, 불렸을 때의
     * {@link #known} 이 그때 알 수 있는 가장 맞는 값이다.
     *
     * @param f 설정
     * @param r 부를 것
     */
    public void watch(DebugFlag f, Runnable r) { watchers.get(f).add(r); }

    /**
     * {@link #watch} 로 단 것을 뗀다.
     *
     * @param f 설정
     * @param r 단 것과 같은 객체
     */
    public void unwatch(DebugFlag f, Runnable r) { watchers.get(f).remove(r); }

    /**
     * 설정은 그대로인데 앱이 아는 것이 바뀌었을 때(상주의 답, 셸에 붙어 본 결과) 부를 것을 단다: 화면의 글을 다시 그린다. 안드로이드 16 이하에서는 불리지 않는다.
     *
     * @param r 부를 것 (메인 스레드)
     */
    public void onTold(Runnable r) { toldWatchers.add(r); }

    /**
     * {@link #onTold} 로 단 것을 뗀다.
     *
     * @param r 단 것과 같은 객체
     */
    public void offTold(Runnable r) { toldWatchers.remove(r); }

    private void toldChanged() { main.post(() -> { for (Runnable r : new ArrayList<>(toldWatchers)) r.run(); }); }

    /** 뒷 스레드에서 상주에게 묻고, 그 뒤 메인 스레드에서 then (null 이면 없음) */
    private void ask(Runnable then) {
        worker.execute(() -> {
            refresh();
            if (then != null) main.post(then);
        });
    }

    private void changed(DebugFlag f) {
        Runnable tell = () -> { for (Runnable r : new ArrayList<>(watchers.get(f))) r.run(); };
        if (!Api.android17()) { tell.run(); return; }
        expectChange();
        Log.i(MonitorPacesetter.TAG, "디버깅 설정이 바뀜: " + f + ", 앱이 읽은 것 " + reading.known(f));
        if (reading.known(f) != Known.UNKNOWN || !ShellWorker.of(app).alive()) tell.run();
        else ask(tell);
    }

    /**
     * {@code pocketop status} 의 한 줄: 이 안드로이드가 디버깅 설정을 앱에 가리는지 (명령의 답이라 영어 벌, 결정 128).
     *
     * @return 안드로이드 17 이상이면 설정마다 읽힘·가려짐·아직 모름, 16 이하면 가리는 일이 없어 null
     */
    public String sightLine() {
        return Api.android17() ? sightLine(reading.sight(DebugFlag.DEVELOPER), reading.sight(DebugFlag.USB), reading.sight(DebugFlag.WIRELESS)) : null;
    }

    static String sightLine(FlagReading.Sight developer, FlagReading.Sight usb, FlagReading.Sight wireless) {
        return Texts.get(R.string.pocketop_debug_flags, text(developer), text(usb), text(wireless));
    }

    private static String text(FlagReading.Sight s) {
        switch (s) {
            case READABLE: return Texts.get(R.string.pocketop_flag_readable);
            case HIDDEN: return Texts.get(R.string.pocketop_flag_hidden);
            default: return Texts.get(R.string.pocketop_flag_untold);
        }
    }
}
