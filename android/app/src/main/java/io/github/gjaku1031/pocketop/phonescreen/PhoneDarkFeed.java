package io.github.gjaku1031.pocketop.phonescreen;

import android.app.AlarmManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.display.DisplayManager;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.AudioPlaybackConfiguration;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.telephony.TelephonyManager;
import android.util.Log;
import android.view.Display;

import io.github.gjaku1031.pocketop.capability.Api;
import io.github.gjaku1031.pocketop.pacesetter.DebugFlag;
import io.github.gjaku1031.pocketop.pacesetter.DebugFlags;
import io.github.gjaku1031.pocketop.pacesetter.Known;
import io.github.gjaku1031.pocketop.pacesetter.Monitor;
import io.github.gjaku1031.pocketop.pacesetter.MonitorFeed;
import io.github.gjaku1031.pocketop.pacesetter.MonitorPacesetter;
import io.github.gjaku1031.pocketop.pacesetter.PacesetterStatus;
import io.github.gjaku1031.pocketop.panel.PanelState;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.shellworker.ShellWorker;
import io.github.gjaku1031.pocketop.shellworker.WorkerDoor;
import io.github.gjaku1031.pocketop.shellworker.WorkerRequest;
import io.github.gjaku1031.pocketop.shellworker.WorkerVerb;
import io.github.gjaku1031.pocketop.text.NotShown;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 폰 화면 끄기의 안드로이드 쪽: {@link PhoneDark} 에 지금의 폰을 알리고, 시키는 일을 화면({@link Screen})과 일꾼 상주에 넘긴다.
 * 프로세스에 하나 ({@link #of}), 메인 스레드에서 쓴다. 로그 태그 {@value #TAG}.
 */
public final class PhoneDarkFeed {
    static final String TAG = "PocketopPhoneDark";

    /** 폰 화면이 해 주는 일 */
    public interface Screen {
        /**
         * 검은 덮개를 얹거나 걷는다.
         *
         * @param on 얹는다
         */
        void cover(boolean on);

        /**
         * 이 창의 밝기를 최저로 하거나 안드로이드의 밝기로 되돌린다.
         *
         * @param on 최저로
         */
        void dim(boolean on);

        /** @return 폰의 앞에 이 화면이 있다 ({@link PhoneDarkFeed#front(boolean, boolean, boolean)}) */
        boolean front();

        /** @return 허용·본인 확인 창이 떠 있다 */
        boolean asking();

        /** @return 폰 화면이 데스크탑의 둘째 화면이다 (ADR-0088). 그동안은 끄지 않는다 */
        boolean secondScreen();
    }

    /** 앱이 해 주는 일 ({@code PocketopApp}) */
    public interface Host {
        /** 켜 달라고 해도 폰 화면이 켜졌다는 답이 없다: 사용자에게 할 일을 알린다 (모니터에도 보이게) */
        void phoneDarkStuck();
    }

    @android.annotation.SuppressLint("StaticFieldLeak")   // 쥐고 있는 것은 앱 Context 다
    private static PhoneDarkFeed instance;

    /**
     * 프로세스에 하나인 것. 처음 부를 때 만든다 (메인 스레드).
     *
     * @param c 아무 Context
     * @return 폰 화면 끄기
     */
    public static synchronized PhoneDarkFeed of(Context c) {
        if (instance == null) instance = new PhoneDarkFeed(c.getApplicationContext());
        return instance;
    }

    private final Context app;
    private final Host host;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Monitor monitor;
    private final AudioManager audio;
    private final TelephonyManager phone;
    private final AlarmManager alarms;
    private final DisplayManager displays;
    private final PocketopSettings settings;
    /** 부탁은 보낸 차례대로: 켜기가 끄기를 앞지르지 않게 */
    private final ExecutorService asks = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "pocketop-phone-dark");
        t.setDaemon(true);
        return t;
    });
    private final List<Runnable> observers = new ArrayList<>();
    private final Runnable look = this::look;
    private Screen screen;
    private final PhoneDark dark;

    private PhoneDarkFeed(Context app) {
        this.app = app;
        host = (Host) app;
        monitor = MonitorFeed.of(app).monitor();
        audio = app.getSystemService(AudioManager.class);
        phone = app.getSystemService(TelephonyManager.class);
        alarms = app.getSystemService(AlarmManager.class);
        displays = app.getSystemService(DisplayManager.class);
        settings = new PocketopSettings(app);
        dark = new PhoneDark(new Hands());
        monitor.listen(this::look);
        IntentFilter f = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        f.addAction(Intent.ACTION_SCREEN_ON);
        app.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) {
                if (Intent.ACTION_SCREEN_OFF.equals(i.getAction())) dark.light(PhoneDark.Why.POWER);
                else dark.cycled();
            }
        }, f);
        displays.registerDisplayListener(new DisplayManager.DisplayListener() {
            @Override public void onDisplayAdded(int id) { }
            @Override public void onDisplayRemoved(int id) { }
            @Override public void onDisplayChanged(int id) { if (id == Display.DEFAULT_DISPLAY) display(); }
        }, main);
        if (Api.android12()) audio.addOnModeChangedListener(main::post, m -> look());   // 안드로이드 11 은 look 때마다 읽는 것으로 안다
    }

    /** @return 규칙 (상태를 읽고, 켜고 끈다) */
    public PhoneDark dark() { return dark; }

    /**
     * 폰 화면이 생겼다.
     *
     * @param s 그 화면
     */
    public void attach(Screen s) {
        screen = s;
        look();
    }

    /**
     * 폰 화면이 사라진다. 어두웠으면 켠다. 다른 화면이 먼저 붙었으면 아무 일도 하지 않는다.
     *
     * @param s 그 화면
     */
    public void detach(Screen s) {
        if (screen != s) return;
        dark.light(PhoneDark.Why.HIDDEN);
        screen = null;
        look();
    }

    /** 무엇인가 바뀌었다: 켤지 끌지 다시 본다 */
    public void look() { dark.look(); }

    /** 폰 화면의 전원을 안드로이드가 어떻게 아는지 알린다. AOD 도 전원을 새로 정한 것이라 꺼짐과 같다 */
    private void display() {
        Display d = displays.getDisplay(Display.DEFAULT_DISPLAY);
        int state = d == null ? Display.STATE_UNKNOWN : d.getState();
        if (state == Display.STATE_ON) dark.display(true);
        else if (state == Display.STATE_OFF || state == Display.STATE_DOZE || state == Display.STATE_DOZE_SUSPEND) dark.display(false);
    }

    /**
     * 상태가 바뀔 때 부를 것을 단다 (메인 스레드에서 부른다).
     *
     * @param r 부를 것
     */
    public void addObserver(Runnable r) { observers.add(r); }

    /**
     * 단 것을 뗀다.
     *
     * @param r {@link #addObserver} 에 준 것
     */
    public void removeObserver(Runnable r) { observers.remove(r); }

    /**
     * 폰의 앞에 우리 화면이 있는지. 창 포커스만으로는 모른다: 안드로이드의 포커스는 모든 화면을 통틀어 하나라, 모니터의 DeX 가 가져가면(F-200)
     * 폰에는 우리 화면이 그대로인데도 잃는다. 폰에서 다른 화면이 앞에 오면 포커스와 상관없이 내려간다 (onPause).
     *
     * @param resumed 화면이 onResume 과 onPause 사이다
     * @param focused 그 창에 포커스가 있다
     * @param split   폰 화면을 다른 앱과 나눠 쓰는 중이다: 덮개는 우리 쪽만 덮으므로 우리 쪽을 쓰고 있을 때만 앞으로 본다
     * @return 앞에 있다
     */
    public static boolean front(boolean resumed, boolean focused, boolean split) { return resumed && (focused || !split); }

    /**
     * 상주의 답을 규칙의 답으로.
     *
     * @param on      켜 달라고 했다
     * @param r       상주의 답
     * @param guard   그 뒤에 읽은 지킴이의 상태, 없으면 null
     * @param askedAt 부탁한 때 (부팅 뒤 ms). 이보다 앞에 적은 상태는 보지 않는다
     * @return 규칙의 답
     */
    static PhoneDark.Panel judge(boolean on, WorkerDoor.Reply r, PanelState guard, long askedAt) {
        if (r.ok() && r.exit() == 0) return PhoneDark.Panel.DONE;
        PanelState now = guard != null && guard.at() >= askedAt ? guard : null;
        if (now != null) return now.dark() ? PhoneDark.Panel.UNKNOWN : PhoneDark.Panel.LIT;
        // 받지 않은 부탁(옛 상주가 모르는 동사, 바쁨)은 닿지 않은 것과 같다: 패널에 대해 아무것도 말하지 않는다
        if (!r.reached() || on && !r.ok()) return PhoneDark.Panel.UNREACHED;
        // 끄기 전에 거절했으면 상태를 적지 않는다
        return on ? PhoneDark.Panel.UNKNOWN : PhoneDark.Panel.LIT;
    }

    /**
     * 패널을 끄면 안 되는 까닭. 무선 디버깅만으로 띄운 셸 프로세스는 Wi-Fi 가 끊기면 모두 죽고 다시 띄울 길도 없다: USB 디버깅이 켜져 있어야
     * adbd 가 남는다 ({@code pacesetter.WirelessAutoOff} 와 같은 조건).
     *
     * @param usb   USB 디버깅을 아는 만큼
     * @param calls 전화의 상태를 읽을 수 있다
     * @return 까닭, 꺼도 되면 null
     */
    static PhoneDark.Panel bar(Known usb, boolean calls) {
        if (usb != Known.ON) return usb == Known.OFF ? PhoneDark.Panel.USB_OFF : PhoneDark.Panel.USB_UNKNOWN;
        return calls ? null : PhoneDark.Panel.CALLS_UNKNOWN;
    }

    /** 전화의 상태, 읽지 못하면 null. 벨소리와 상관없이 울림을 안다. targetSdk 30 이하인 앱에는 권한 없이 준다 */
    @android.annotation.SuppressLint("MissingPermission")
    private Integer call() {
        try {
            return phone == null ? TelephonyManager.CALL_STATE_IDLE : phone.getCallState();
        } catch (RuntimeException e) {
            Log.w(TAG, "전화 상태를 읽지 못함", e);
            return null;
        }
    }

    /** 다른 앱이 알람이나 벨의 소리를 내는 중 (타이머도 알람의 소리를 쓴다) */
    private boolean sound() {
        for (AudioPlaybackConfiguration c : audio.getActivePlaybackConfigurations()) {
            int usage = c.getAudioAttributes().getUsage();
            if (usage == AudioAttributes.USAGE_ALARM || usage == AudioAttributes.USAGE_NOTIFICATION_RINGTONE) return true;
        }
        return false;
    }

    /** 다음 알람까지 남은 ms */
    private long alarmIn() {
        AlarmManager.AlarmClockInfo next = alarms.getNextAlarmClock();
        return next == null ? Long.MAX_VALUE : next.getTriggerTime() - System.currentTimeMillis();
    }

    /** 규칙이 시키는 일 */
    @NotShown("로그")
    private final class Hands implements PhoneDark.Port {
        @Override public PhoneDark.Facts facts() {
            Integer state = call();
            boolean call = Ringing.now(audio.getMode(), state == null ? TelephonyManager.CALL_STATE_IDLE : state, sound(), alarmIn());
            return new PhoneDark.Facts(monitor.connected() ? monitor.displayId() : -1,
                    MonitorPacesetter.of(app).status() != PacesetterStatus.WORKING,
                    screen != null && screen.front(), screen != null && screen.asking(), call, screen != null && screen.secondScreen(),
                    bar(DebugFlags.of(app).known(DebugFlag.USB), state != null));
        }
        @Override public long now() { return SystemClock.elapsedRealtime(); }
        @Override public int autoMinutes() { return settings.phoneScreenOffMinutes(); }
        @Override public void cover(boolean on) { if (screen != null) screen.cover(on); }
        @Override public void dim(boolean on) { if (screen != null) screen.dim(on); }
        @Override public PanelState guard() { return PanelState.parse(PanelState.read()); }
        @Override public void panel(int ask, boolean on) {
            asks.execute(() -> {
                if (!on) {
                    // 끄는 결정은 들어 둔 값이 아니라 지금 값으로 한다
                    DebugFlags.of(app).refresh();
                    PhoneDark.Panel bar = bar(DebugFlags.of(app).known(DebugFlag.USB), true);
                    if (bar != null) {
                        main.post(() -> dark.answer(ask, bar));
                        return;
                    }
                }
                long at = SystemClock.elapsedRealtime();
                ShellWorker w = ShellWorker.of(app);
                // 켜기는 '무선 디버깅 쓰기' 를 껐어도 맡긴다
                WorkerDoor.Reply r = on ? w.callToRelease(WorkerRequest.of(WorkerVerb.PANEL_ON)) : w.call(WorkerRequest.of(WorkerVerb.PANEL_OFF));
                PhoneDark.Panel p = judge(on, r, PanelState.parse(PanelState.read()), at);
                Log.i(TAG, "상주에게 패널 " + (on ? "켜기" : "끄기") + " → " + p + " (" + (r.ok() ? r.out() : r.why()) + ")");
                if (on && p == PhoneDark.Panel.UNREACHED) w.ensure("폰 화면 켜기");   // 새 상주가 뜨면 꺼진 채 남은 패널을 켠다
                main.post(() -> dark.answer(ask, p));
            });
        }
        @Override public void lookIn(long ms) {
            main.removeCallbacks(look);
            if (ms >= 0) main.postDelayed(look, ms);
        }
        @Override public void changed() { for (Runnable r : new ArrayList<>(observers)) r.run(); }
        @Override public void stuck() { host.phoneDarkStuck(); }
        @Override public void log(String line) { Log.i(TAG, line); }
    }
}
