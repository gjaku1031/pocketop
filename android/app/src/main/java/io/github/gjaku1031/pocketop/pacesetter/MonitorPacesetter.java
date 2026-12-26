package io.github.gjaku1031.pocketop.pacesetter;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.drawable.Icon;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.view.Display;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.capability.Api;
import io.github.gjaku1031.pocketop.capability.Capabilities;
import io.github.gjaku1031.pocketop.capability.Capability;
import io.github.gjaku1031.pocketop.capability.CapabilityTable;
import io.github.gjaku1031.pocketop.capability.LocalNetwork;
import io.github.gjaku1031.pocketop.notice.AndroidNotices;
import io.github.gjaku1031.pocketop.notice.PocketopRequest;
import io.github.gjaku1031.pocketop.notice.Notices;
import io.github.gjaku1031.pocketop.notice.Outcome;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.text.ShownText;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 기준 화면을 모니터로 (ADR-0025): 모니터를 꽂을 때마다 Pocketop 이 이 폰의 무선 디버깅에 게스트 adb 로 붙어
 * {@code sfdo force-pacesetter <모니터>} 를 건다. SurfaceFlinger 와 앱의 Choreographer 가 모니터 vsync 로 돌아,
 * 모니터로 가는 합성이 폰 박자에 줄을 서던 것(F-28, 맥놀이)이 없어진다 (11-30 실측: 마우스 사건→표시 40.7 → 27.7ms).
 * <p>
 * 프로세스에 하나이고 {@code PocketopApp} 이 쥔다 ({@link #of}). {@code PocketopService} 가 시작할 때 {@link #start} 로 듣기 시작한다:
 * 모니터 꽂기·빼기(모니터 module {@link Monitor}, Activity 가 없어도), 무선 디버깅 켜짐({@code Settings.Global adb_wifi_enabled}).
 * 상태는 메인 스레드에서만 바꾸고, adb 일은 한 줄로 선 뒷 스레드에서 한다. 순서와 판정은 {@link PacesetterFlow} (JVM 시험).
 * 로그 태그 {@value #TAG}.
 */
public final class MonitorPacesetter {
    public static final String TAG = "PocketopPacesetter";
    /**
     * 이 기기의 것(페어링 기록 {@link PairingPrefs}, 마지막 포트 {@link AdbPorts}): 설정 내보내기에 들지 않게 Pocketop 설정과 다른 저장소.
     * 켜기·끄기는 {@link PocketopSettings#PACESETTER}
     */
    static final String PREFS = "pocketop-pacesetter";
    /** 풀렸는지 몰라 일꾼 상주를 남겼다 ({@link PacesetterFlow.Retire#left}): 다시 시작해도 '쓰기' 와 상관없이 찾아 풀고 내린다 */
    private static final String WORKER_LEFT = "workerLeft";
    /** 모니터가 붙은 뒤·Pocketop 이 뜬 뒤 이만큼 기다렸다 건다 (모드·전원이 자리 잡게) */
    static final long SETTLE_MS = 1_500;
    /** 무선 디버깅이 켜진 뒤 adbd 가 TLS 포트를 열고 알리기까지 */
    static final long WIRELESS_MS = 3_000;
    static final String CHANNEL = "pocketop-pacesetter", KEY_CODE = "code";
    static final int NOTE_PAIRING = 2421;
    /** Pocketop 알림의 열쇠 */
    private static final String ASK_PAIR = "pacesetter-pair", ASK_WIRELESS = "pacesetter-wireless";

    /**
     * 프로세스에 하나인 것. 처음 부를 때 모니터 module 과 함께 만든다 ({@link MonitorParts}). 메인 스레드에서.
     *
     * @param c 아무 Context
     * @return 기준 화면 일꾼
     */
    public static MonitorPacesetter of(Context c) { return MonitorParts.pacesetter(c); }

    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> new Thread(r, "pocketop-pacesetter"));
    private final SharedPreferences prefs;
    private final PocketopSettings settings;
    private final MonitorFeed monitor;
    /** 모니터 module 에서 마지막으로 본 '꽂힘' ({@link #monitorChanged}) */
    private boolean plugged;
    private final NotificationManager nm;
    private final Notices notices;
    private final Capabilities capabilities;
    private final GuestAdb adb;
    private final AdbPorts ports;
    private final PacesetterFlow flow;
    /** 일꾼 상주 (ADR-0073): 살아 있으면 걸기·풀기를 맡긴다 */
    private final io.github.gjaku1031.pocketop.shellworker.ShellWorker shellWorker;
    /** '페어링함'·페어링된 적·'풀렸어요' 알림을 띄울지. 페어링하는 중인지도 여기 */
    private final PairingRecord record;
    private final List<Runnable> observers = new ArrayList<>(), onPaired = new ArrayList<>();

    private PacesetterStatus status;
    /** 상태의 설명 (없으면 null). 오래 남으므로 글로 쥐지 않는다 */
    private ShownText detail;
    /** 걸었을 때 SurfaceFlinger 에서 읽은 모니터의 지금 모드 주사율 (Hz). 걸린 동안만, 모르면 0 */
    private double sfHz;
    private boolean started;
    /** Pocketop 종료 ({@link #releaseForQuit}): 이 뒤로는 걸지 않는다 */
    private boolean quitting;
    /** 뒷 스레드에서 adb 일이 도는 중. 그동안 온 걸기 요청은 끝난 뒤 한 번 더 (again) */
    private boolean busy;
    /** 마지막으로 시작한 페어링이 됐다 (메인 스레드) */
    private boolean pairedOk;
    private ShownText again;
    private ShownText scheduledWhy;
    /** {@link #scheduled} 가 걸려 있다 (메인 스레드) */
    private boolean scheduledPending;
    /** 접속 실패로 잇달아 다시 건 횟수. 다시 걸기가 아닌 걸기·모니터 꽂기·뽑기·걸림에 0 */
    private int retries;
    /**
     * 모니터가 없는데 SF 에 강제 지정이 남았는지 봐서 풀 일이 있다 (메인 스레드). 뒷 스레드가 다른 일로 바쁠 때 줄을 세워 두고,
     * 그 일이 끝나면 푼다 ({@link #afterWork}). SF 는 그 화면이 빠져도 강제 지정을 지우지 않는다 (12-05 실기)
     */
    private String releaseWhy;
    /** 지금 뽑힌 것의 기록. 풀기가 돌면 그 일이 가져간다 (메인 스레드) */
    private UnplugRecord unplug;
    /** 마지막으로 뽑힌 것의 기록: 몇 초 뒤 읽기가 그 사이의 다른 꽂음·뽑음을 가른다 (메인 스레드) */
    private UnplugRecord lastUnplug;
    /** 뽑고 풀기가 끝난 뒤 한 번 더 읽기까지 */
    private static final long LATER_MS = 3_000;

    /**
     * 만든다. 아직 걸지 않는다. {@link MonitorParts} 가 메인 스레드에서 하나 만든다.
     *
     * @param c       아무 Context (앱 Context 로 바꿔 쥔다)
     * @param monitor 모니터 module 의 운영 adapter
     */
    public MonitorPacesetter(Context c, MonitorFeed monitor) {
        app = c.getApplicationContext();
        prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        settings = new PocketopSettings(app);
        this.monitor = monitor;
        nm = app.getSystemService(NotificationManager.class);
        notices = AndroidNotices.of(app).notices;
        capabilities = Capabilities.of(app);
        capabilities.addObserver(() -> main.post(this::changed));   // 셸이 '안 됨' 을 알아내면 머리줄의 재촉을 거둔다
        PhoneLinkFeed phone = PhoneLinkFeed.of(app);
        adb = phone.adb;
        ports = phone.ports;
        shellWorker = io.github.gjaku1031.pocketop.shellworker.ShellWorker.of(app);
        flow = new PacesetterFlow(phone.link, new PacesetterFlow.Resident() {
            @Override public boolean alive() { return shellWorker.alive(); }
            // 기준 화면은 '쓰기' 를 끈 뒤에도 상주로 푼다 (다른 기능은 그때 상주를 쓰지 않는다: ShellWorker.call)
            @Override public io.github.gjaku1031.pocketop.shellworker.WorkerDoor.Reply call(io.github.gjaku1031.pocketop.shellworker.WorkerRequest r) { return shellWorker.callToRelease(r); }
        });
        record = new PairingRecord(new PairingPrefs(prefs));
        status = off() == null ? PacesetterStatus.NO_MONITOR : off();
    }

    // ================= 상태 =================
    /**
     * 지금 상태 (메인 스레드).
     *
     * @return 상태
     */
    public PacesetterStatus status() { return status; }
    /**
     * 지금 상태의 설명 (예: 왜 거는지, 페어링이 왜 실패했는지), 앱의 언어로.
     *
     * @return 설명. 없으면 빈 글
     */
    public String detail() { return detail == null ? "" : detail.get(); }
    /**
     * 기준 화면 걸기가 켜져 있는지 (설정 {@link PocketopSettings#PACESETTER}).
     *
     * @return 켜져 있으면 true
     */
    public boolean on() { return "on".equals(settings.getString(PocketopSettings.PACESETTER)); }
    /** 설정 '무선 디버깅 쓰기' */
    private boolean use() { return PocketopSettings.wirelessUse(app); }
    /** 사람이 꺼 둔 까닭 ({@link PacesetterFlow#turnedOff}), 켜져 있으면 null */
    private PacesetterStatus off() { return PacesetterFlow.turnedOff(on(), use()); }
    /**
     * 모니터가 꽂혔는데 기준 화면이 모니터가 아닌지 ({@link PacesetterStatus#missesMonitor}). 이 기기에서 안 되는 것이면 아니다.
     *
     * @return 머리줄이 재촉할 때면 true
     */
    public boolean missesMonitor() {
        CapabilityTable t = capabilities.table();
        return status.missesMonitor(monitor(), t.get(Capability.MONITOR_PACING).no(), t.get(Capability.PLUG_HZ).no());
    }
    /**
     * 상태가 바뀔 때 부를 것을 단다 (메인 스레드에서 달고 부른다).
     *
     * @param r 바뀔 때마다 불린다
     */
    public void addObserver(Runnable r) { observers.add(r); }
    /**
     * {@link #addObserver} 로 단 것을 뗀다.
     *
     * @param r 단 것과 같은 객체
     */
    public void removeObserver(Runnable r) { observers.remove(r); }

    /**
     * 페어링이 막 됐을 때 부를 것을 단다: 이제 폰 셸을 쓸 수 있다 (메인 스레드에서 달고 부른다).
     *
     * @param r 페어링이 될 때마다 불린다
     */
    public void onPaired(Runnable r) { onPaired.add(r); }

    /**
     * 기준 화면이 아직 모니터가 아니지만 곧 걸릴 수 있다 (메인 스레드): 켜져 있고 모니터가 꽂혔고, 거는 중이거나 걸기가 예약됐다
     * (Pocketop 시작·모니터 꽂기·무선 디버깅 켜기 뒤 {@value #SETTLE_MS}ms 안팎. 실패 뒤의 다시 걸기는 넣지 않는다: 5초 넘게 뒤다).
     * 문라이트가 첫 연결을 이만큼 미뤄 모니터 박자로 요청한다 (12-02 실기: 프로세스 시작 2.6초 뒤 APPLIED)
     *
     * @return 곧 걸릴 수 있으면 true
     */
    public boolean applying() {
        if (off() != null || !monitor() || status == PacesetterStatus.APPLIED) return false;
        return busy && !record.pairing() || scheduledPending && !retry(scheduledWhy);
    }

    /**
     * 기준 화면이 모니터일 때(APPLIED), 걸면서 SurfaceFlinger 에서 읽은 모니터의 지금 모드 주사율 (Hz, 메인 스레드). 아니면 0.
     * 연결 순간 경주(ADR-0030)가 이번 연결을 120Hz 로 걸었는지 앱이 아는 길이다: DisplayManager 의 모드는 60 이다 (F-39).
     * 도는 주사율({@link ActualRefresh})은 이 값과 맞는 대체 주사율만 잰 박자의 이름으로 받는다 ({@link MonitorRate})
     *
     * @return Hz. 걸려 있지 않거나 모르면 0
     */
    public double sfHz() { return status == PacesetterStatus.APPLIED ? sfHz : 0; }

    /** 접속 실패 뒤의 다시 걸기인지 */
    private static boolean retry(ShownText why) { return why.id() == R.string.pacer_why_retry; }

    private void set(PacesetterStatus s, ShownText d) {
        if (s != status || !java.util.Objects.equals(d, detail)) Log.i(TAG, "상태 " + s + (d == null ? "" : " — " + d));
        if (s != PacesetterStatus.APPLIED) sfHz = 0;
        status = s;
        detail = d;
        changed();
    }

    private void changed() { for (Runnable r : new ArrayList<>(observers)) r.run(); }

    /**
     * 페어링이 풀렸는지: 지금 페어링이 없는데 이 폰에서 페어링된 적은 있다. 머리줄이 '풀렸어요' 로 말한다.
     *
     * @return 풀렸으면 true
     */
    public boolean pairingLost() { return status == PacesetterStatus.NOT_PAIRED && record.lost(); }

    private boolean monitor() { return monitor.monitor().connected(); }

    /** 이 폰의 무선 디버깅과의 페어링: 한 적 없음, 돼 있음, 풀림 (설정 화면) */
    public enum Pairing { NONE, PAIRED, LOST }

    /**
     * 페어링 (설정 화면).
     *
     * @return 기기에 적어 둔 기록으로 본 페어링
     */
    public Pairing pairing() { return record.paired() ? Pairing.PAIRED : record.lost() ? Pairing.LOST : Pairing.NONE; }

    /**
     * 마지막으로 시작한 페어링이 됐는지 (메인 스레드). 됐으면 바로 이어 걸어 상태는 걸기의 것으로 바뀐다: 상태로는 가를 수 없다.
     *
     * @return 됐으면 true. 새로 시작하면 false 로 돌아간다
     */
    public boolean pairedOk() { return pairedOk; }

    private Known wireless() { return WirelessDebugging.known(app); }

    /** 무선 디버깅이 켜졌는지 모르면 쉬는 동안이 아닐 때 붙어 본다 (ADR-0076) */
    private PacesetterFlow.Conditions conditions() { return conditions(DebugFlags.of(app).mayReach()); }

    private PacesetterFlow.Conditions conditions(boolean wireless) {
        boolean guest = GuestAdb.guest();
        return new PacesetterFlow.Conditions(guest, guest && adb.installed(), record.paired(), monitor(), wireless, shellWorker.alive());
    }

    // ================= 듣기 =================
    /** PocketopService 가 시작할 때 (여러 번 불러도 한 번) */
    public void start() {
        if (started) return;
        started = true;
        plugged = monitor();
        monitor.monitor().listen(this::monitorChanged);
        WirelessDebugging.watch(app, wirelessWatch);
        // 일꾼 상주가 막 닿았으면 셸 길이 없어 걸지 못한 것을 다시 건다 (무선 디버깅을 끈 채 꽂았는데 상주는 살아 있었다)
        shellWorker.addObserver(() -> {
            if (shellWorker.alive() && monitor() && status.waitsForShell()) apply(ShownText.of(R.string.pacer_why_worker));
        });
        // 우분투가 깔리면: 듣지 않으면 모니터를 다시 꽂을 때까지 '우분투가 있어야 해요' 가 남는다
        io.github.gjaku1031.pocketop.guest.GuestInstall install = io.github.gjaku1031.pocketop.guest.GuestInstall.get(app);
        install.addListener(install.onGuestChanged(() -> main.post(() -> {
            if (PacesetterFlow.guestArrived(status, GuestAdb.guest())) apply(ShownText.of(R.string.pacer_why_guest));
        })));
        schedule(ShownText.of(R.string.pacer_why_start), SETTLE_MS);
        // 앞 프로세스가 건 강제 지정이 모니터를 뺀 뒤에도 남았을 수 있다: 모니터가 없으면 SF 를 보고 푼다
        if (on() && !monitor()) release("Pocketop 시작 (모니터 없음)");
    }

    /** 모니터 module 의 바뀜: 꽂힘·빠짐만 본다 (기준 화면 상태는 이 일꾼이 내는 것이다) */
    private void monitorChanged() {
        boolean now = monitor();
        if (now == plugged) return;
        plugged = now;
        if (now) {
            Display d = monitor.display();
            Log.i(TAG, "모니터 연결: " + (d == null ? "?" : io.github.gjaku1031.pocketop.log.Masked.of(d.getName())));
            retries = 0;
            DebugFlags.of(app).nudge();
            unseen("다시 꽂힘");
            schedule(ShownText.of(R.string.pacer_why_monitor), SETTLE_MS);
        } else {
            unplug = lastUnplug = new UnplugRecord(unplugStore, System.currentTimeMillis(), status, busy);
            unschedule();
            retries = 0;
            record.monitorRemoved();
            notices.withdraw(ASK_WIRELESS);
            if (off() == null && !record.pairing()) set(PacesetterStatus.NO_MONITOR, ShownText.of(R.string.pacer_unplugged));
            else changed();   // 상태는 그대로여도 홈 경고(missesMonitor)는 모니터가 있는지에 따라 바뀐다
            // SF 는 화면이 빠져도 강제 지정(forcedPacesetterDisplayId)을 지우지 않아 pacesetterDisplayId 가 뽑은 모니터로 남는다
            // (12-05 실기. ADR-0025 가 기댄 Scheduler::unregisterDisplay 는 지우지 않았다): SF 를 보고 남았으면 푼다. 다음에 꽂으면 다시 건다
            release("모니터 뺌");
        }
    }

    private final Runnable wirelessWatch = this::wirelessChanged;

    private void wirelessChanged() {
        Known w = wireless();
        Log.i(TAG, "무선 디버깅 " + (w == Known.ON ? "켜짐" : w == Known.OFF ? "꺼짐" : "바뀜 (켜졌는지 모름)"));
        // 꺼질 때는 할 일이 없다: 강제 지정은 SF 에 남는다
        if (w == Known.OFF) return;
        if (w == Known.ON) notices.withdraw(ASK_WIRELESS);
        schedule(ShownText.of(w == Known.ON ? R.string.pacer_why_wireless : R.string.pacer_why_wireless_changed), WIRELESS_MS);
    }

    private final Runnable scheduled = () -> {
        scheduledPending = false;
        apply(scheduledWhy);
    };

    private void schedule(ShownText why, long ms) {
        unschedule();
        scheduledWhy = why;
        scheduledPending = true;
        main.postDelayed(scheduled, ms);
    }

    private void unschedule() {
        main.removeCallbacks(scheduled);
        scheduledPending = false;
    }

    // ================= 걸기 · 풀기 =================
    /**
     * 지금 건다 (메인 스레드). 걸 수 없으면 그 까닭을 상태로 두고, 이미 거는 중이면 끝난 뒤 한 번 더 건다.
     *
     * @param why 거는 동안 상태의 설명으로 보이고 로그에 남는다
     */
    public void apply(ShownText why) {
        if (quitting) { Log.i(TAG, why + ": 걸지 않음 (Pocketop 종료 중)"); return; }
        if (!retry(why)) retries = 0;
        PacesetterStatus block = PacesetterStatus.honest(PacesetterFlow.applyBlocker(off(), conditions()), wireless());
        if (block != null) {
            Log.i(TAG, why + ": 걸지 않음 (" + block + ")");
            // 무선 디버깅이 꺼졌으면 폰 알림 없이 머리줄만 (사용자 12-09: 은행 앱 때문에 타일로 꺼 둘 수 있다. PhoneHeadline.pacerLine)
            if (block == PacesetterStatus.NOT_PAIRED && record.notPairedBlocked(monitor())) noticePairingLost();
            // 같은 상태면 앞의 설명(예: 페어링이 왜 실패했는지)을 남긴다
            if (!(record.pairing() && block == PacesetterStatus.NOT_PAIRED)) set(block, block == status ? detail : null);
            return;
        }
        if (busy) { again = why; return; }
        busy = true;
        set(PacesetterStatus.WORKING, why);
        worker.execute(() -> {
            PacesetterFlow.Outcome o = flow.apply();
            main.post(() -> finish(why, o));
        });
    }

    /**
     * 켜기·끄기 (홈 타일의 창, 전체 설정). 설정에 적고, 켜면 곧 걸고 끄면 걸어 둔 것을 푼다 (sfdo reset-forced-pacesetter).
     *
     * @param on 켜면 true
     */
    public void setOn(boolean on) {
        settings.setString(PocketopSettings.PACESETTER, on ? "on" : "off");
        Log.i(TAG, on ? "켬" : "끔");
        if (on) apply(ShownText.of(R.string.pacer_why_on)); else turnOff();
    }

    /**
     * 설정 '무선 디버깅 쓰기' 가 바뀌었다 (메인 스레드). 끄면 예약한 걸기와 떠 있는 알림을 거두고, 걸어 둔 것만 풀고는 더 붙지 않는다:
     * 남겨 두면 모니터를 뺀 뒤에도 SF 에 강제 지정이 남는데 그때는 풀러 붙을 수 없다
     */
    public void useChanged() {
        Log.i(TAG, "무선 디버깅 쓰기 " + (use() ? "켬" : "끔"));
        if (use()) { apply(ShownText.of(R.string.setting_wireless_use)); return; }
        notices.withdraw(ASK_WIRELESS);
        notices.withdraw(ASK_PAIR);
        nm.cancel(NOTE_PAIRING);
        releaseWhy = null;
        if (busy || status == PacesetterStatus.APPLIED || status == PacesetterStatus.IGNORED) turnOff();
        else {
            unschedule();
            record.pairingEnded(false);
            set(PacesetterStatus.NOT_USED, null);
        }
        // 일꾼 상주(ADR-0073)는 무선 디버깅 없이 건 지정을 풀 수 있는 유일한 길이다 (리뷰 B1): 뒷 스레드의 앞 일(걸기·위의 풀기) 뒤에서 상주로 남은
        // 지정을 보고 푼 다음에 상주를 내린다. 셸 길로는 더 붙지 않는다
        worker.execute(() -> releaseAndRetire("무선 디버깅 쓰지 않음"));
    }

    /** 걸어 둔 것을 푼다. 뒷 스레드가 바쁘면 그 일이 끝난 뒤에 ({@link #offWhileBusy}) */
    private void turnOff() {
        unschedule();
        record.pairingEnded(false);   // 페어링하던 중이면 그만둔다
        if (busy || !PacesetterFlow.canReset(conditions())) {
            again = null;
            set(off(), null);
            return;
        }
        busy = true;
        set(PacesetterStatus.WORKING, ShownText.of(R.string.pacer_releasing));
        worker.execute(() -> {
            PacesetterFlow.Outcome o = flow.reset();
            main.post(() -> finish("끔", o));
        });
    }

    /**
     * 모니터가 없을 때 SF 에 남은 강제 지정을 푼다 (메인 스레드). Pocketop 이 건 것을 기억해 정하지 않고 {@code --scheduler} 의
     * {@code forcedPacesetterDisplayId} 를 읽어 있으면 푼다 ({@link PacesetterFlow#release}): Pocketop 프로세스가 다시 떠도 푼다.
     * 뒷 스레드가 바쁘면 줄을 세워 두고 그 일이 끝난 뒤에 한다. 상태는 그대로(NO_MONITOR 등) 두고 결과는 로그로만.
     * 붙을 수 없으면(무선 디버깅 꺼짐 등) 그대로 둔다: 같은 모니터를 다시 꽂으면 물리 id 가 같아 그 지정이 바로 살아나고, 어차피 다시 건다
     */
    private void release(@NotShown("로그") String why) { release(why, false); }

    /**
     * 뒷 스레드: '쓰기' 를 끈 뒤 상주로 남은 지정을 보고 풀고 상주를 내린다. 상주가 없다고 보면 한 번 다시 묻는다 (종료 길과 같은 {@link PacesetterFlow#releaseThenQuit}).
     * 풀렸는지 모르면 상주를 남긴다 ({@link PacesetterFlow#releaseThenQuit}): 모니터를 뺄 때 다시 한다.
     */
    private void releaseAndRetire(@NotShown("로그") String why) {
        PacesetterFlow.Retire r = flow.releaseThenQuit(false, false, () -> shellWorker.quit(why));
        left(r.left());
        Log.i(TAG, why + " → " + r.line());
    }

    /** 상주를 남겼다는 표시를 바로 디스크에 (종료 길은 곧 프로세스가 내려간다) */
    @android.annotation.SuppressLint("ApplySharedPref")
    private void left(boolean left) {
        if (prefs.getBoolean(WORKER_LEFT, false) != left) prefs.edit().putBoolean(WORKER_LEFT, left).commit();
    }

    /** @param asked 일꾼 상주가 살아 있는지 방금 다시 물었다 */
    private void release(@NotShown("로그") String why, boolean asked) {
        if (!use()) {
            // 걸어 둔 것은 쓰기를 끌 때 풀었다 (useChanged). 그때 풀렸는지 몰라 상주를 남겼으면 지금 다시 하고 내린다
            unseen("무선 디버깅 쓰지 않음");
            if (PacesetterFlow.retireLeftover(false, prefs.getBoolean(WORKER_LEFT, false), shellWorker.alive()))
                worker.execute(() -> releaseAndRetire(why + " (무선 디버깅 쓰지 않음)"));
            return;
        }
        if (!PacesetterFlow.canRelease(conditions())) {
            if (!asked) {
                // "상주가 없다" 는 마지막으로 물었을 때의 것이다 (리뷰 R1): 뒷 스레드에서 한 번 다시 묻고 정한다
                worker.execute(() -> {
                    shellWorker.call(io.github.gjaku1031.pocketop.shellworker.WorkerRequest.of(io.github.gjaku1031.pocketop.shellworker.WorkerVerb.WHO));
                    main.post(() -> { if (!monitor()) release(why, true); });
                });
                return;
            }
            unseen("일꾼 상주도 무선 디버깅도 없음");
            Log.i(TAG, why + ": 남은 강제 지정을 보지 못함 (일꾼 상주도, adb·페어링·무선 디버깅도 없다) — 다음에 꽂을 때 다시 건다");
            return;
        }
        if (busy) {
            releaseWhy = why;
            Log.i(TAG, why + ": 앞 일이 끝나면 남은 강제 지정을 본다");
            return;
        }
        releaseWhy = null;
        busy = true;
        Log.i(TAG, why + ": 남은 강제 지정을 보고 푼다");
        UnplugRecord record = unplug;
        unplug = null;
        worker.execute(() -> {
            PacesetterFlow.Outcome o = record == null ? flow.release() : flow.release(record);
            main.post(() -> {
                if (record != null) released(record);
                connected(why, "강제 지정 풀기", o, null);
            });
        });
    }

    // ================= 뽑을 때의 기록 =================
    /** 풀기가 끝났다: 적고, 몇 초 뒤 한 번만 더 읽어 적는다. 그 사이 다시 꽂거나 끝내면 읽지 않는다 */
    private void released(UnplugRecord record) {
        record.save();
        main.postDelayed(() -> {
            if (quitting || monitor() || record != lastUnplug || !use()) return;
            worker.execute(() -> {
                if (!flow.peek(record.later())) record.unseen("몇 초 뒤의 값은 일꾼 상주가 없어 읽지 않음");
                record.save();
            });
        }, LATER_MS);
    }

    /** 뽑힌 뒤 강제 지정을 읽지 못하고 지나갔다 */
    private void unseen(@NotShown("기록") String why) {
        if (unplug == null) return;
        unplug.unseen(why);
        unplug.save();
        unplug = null;
    }

    /** 이 기기의 기록이라 {@link #PREFS} 에 둔다 */
    private static final String UNPLUGS = "unplugs";
    private final UnplugRecord.Store unplugStore = new UnplugRecord.Store() {
        @Override public String get() { return prefs.getString(UNPLUGS, ""); }
        @Override public void put(String text) { prefs.edit().putString(UNPLUGS, text).apply(); }
    };

    /**
     * 최근에 모니터를 뽑았을 때 SurfaceFlinger 에 강제 지정이 남았는지의 기록 (문제 보고, 아무 스레드).
     *
     * @param c 아무 Context
     * @return 줄들, 오래된 것부터. 뽑은 적이 없으면 빈 목록
     */
    public static List<String> unplugs(Context c) {
        return UnplugRecord.lines(c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(UNPLUGS, ""));
    }

    /**
     * Pocketop 종료 (종료 타일, 메인 스레드): 더는 걸지 않고(예약한 걸기를 지우고 무선 디버깅 켜짐을 듣지 않는다) SF 에 남은 강제 지정을 푼다.
     * 모니터가 꽂혀 있어도 푼다: 꺼진 Pocketop 이 모니터 박자를 쥐고 있을 까닭이 없다 (종료 뒤 미러링이 보여도 둔다, 사용자 12-09).
     * 풀기는 게스트 adb 로 하므로 게스트를 내리기 전에 부른다. 뒷 스레드의 앞 일 뒤에 줄 선다.
     *
     * @return 결과 한 줄이 나올 Future (붙을 수 없으면 바로 그 까닭)
     */
    @NotShown("Pocketop 종료의 로그 줄")
    public java.util.concurrent.Future<String> releaseForQuit() {
        quitting = true;
        shellWorker.endingStarts();   // 마지막 풀기에서 상주가 사라져도 다시 띄우지 않는다 (종료 뒤에 남는다)
        unschedule();
        again = null;
        releaseWhy = null;
        if (started) WirelessDebugging.unwatch(app, wirelessWatch);
        // 셸 길은 쓰기가 켜져 있고 조건이 맞을 때만. 일꾼 상주는 뒷 스레드에서 다시 묻는다(리뷰 R1). 상주는 풀기가 끝난 뒤에 같은 뒷 스레드에서
        // 끝낸다 (리뷰 R2): 앞 일이 길어 이 Future 를 기다리는 쪽이 먼저 시한을 넘겨도, 상주가 풀기를 앞질러 끝나지 않는다
        // 켜졌는지 모르면 붙어 보지 않는다: 포트를 찾는 몇 초가 종료를 붙든다. 이 프로세스가 셸로 건 적이 있으면 켜진 것을 안다
        boolean shell = use() && PacesetterFlow.canRelease(conditions(wireless() == Known.ON));
        return worker.submit(() -> {
            PacesetterFlow.Retire r = flow.releaseThenQuit(true, shell, shellWorker::stopForQuit);
            left(r.left());
            Log.i(TAG, "Pocketop 종료 → " + r.line());
            return r.line().replace("\n", " · ");
        });
    }

    /**
     * 뒷 스레드의 일이 끝났다: 줄 세운 풀기가 있고 아직 모니터가 없으면 그것부터 (true). 그 사이 다시 꽂았으면 풀 일이 없다
     * (다시 걸 것이다)
     */
    private boolean afterWork() {
        String why = releaseWhy;
        releaseWhy = null;
        if (why == null || monitor()) return false;
        release(why);
        return busy;
    }

    /**
     * 상태를 바꾸지 않는 뒷 스레드 일(남은 강제 지정 풀기, 붙어만 보기)이 끝났다: 결과는 로그로만. 키 거절이면 페어링이 풀렸다.
     * held = 지금 걸려 있다고 보는 상태 ({@link PacesetterFlow#offWhileBusy}, 모르면 null). 그 사이 줄 세운 풀기·걸기를 한다
     */
    private void connected(@NotShown("로그") String why, @NotShown("로그") String job, PacesetterFlow.Outcome o, PacesetterStatus held) {
        busy = false;
        for (String line : o.trace()) Log.i(TAG, "  " + line);
        Log.i(TAG, why + " → " + job + " " + o.status() + ": " + o.text());
        if (o.status() == PacesetterStatus.NOT_PAIRED) lostPairing(o.text());
        if (offWhileBusy(held)) return;
        if (afterWork()) return;
        if (again != null) {
            ShownText w = again;
            again = null;
            apply(w);
        }
    }

    /** 도는 사이에 껐으면 (setOn 은 도는 동안 풀기를 건너뛴다) 이제 푼다 ({@link PacesetterFlow#offWhileBusy}). 했으면 true */
    private boolean offWhileBusy(PacesetterStatus held) {
        switch (PacesetterFlow.offWhileBusy(off() == null, held)) {
            case RESET: again = null; turnOff(); return true;
            case MARK_OFF: again = null; set(off(), null); return true;
            default: return false;
        }
    }

    private void finish(@NotShown("로그") Object why, PacesetterFlow.Outcome o) {
        busy = false;
        for (String line : o.trace()) Log.i(TAG, "  " + line);
        Log.i(TAG, why + " → " + o.status() + ": " + o.text());
        PacesetterStatus s = PacesetterStatus.honest(o.status(), wireless());
        // 상주가 건 것은 키를 본 것이 아니다 (ADR-0073)
        if ((s == PacesetterStatus.APPLIED || s == PacesetterStatus.IGNORED) && !o.trace().isEmpty() && !o.trace().get(0).equals(PacesetterFlow.BY_RESIDENT))
            record.keyAccepted();
        if (s == PacesetterStatus.NOT_PAIRED) lostPairing(o.text());
        if (s == PacesetterStatus.APPLIED) notices.withdraw(ASK_WIRELESS);
        // 도는 사이에 모니터를 뺐으면 기준 화면은 모니터가 아니다. 건 강제 지정은 SF 에 남는다: 뺄 때 줄 세운 풀기가 아래에서 푼다
        if (s == PacesetterStatus.APPLIED && !monitor()) s = PacesetterStatus.NO_MONITOR;
        if (offWhileBusy(s)) return;
        if (s == PacesetterStatus.OFF && off() != null) s = off();   // 풀기의 결과는 OFF 하나다: 왜 꺼 두었는지를 보인다
        if (s == PacesetterStatus.APPLIED) sfHz = o.sfHz();
        set(s, o.text());
        // 거는 사이에 모니터를 뺐다: 뺄 때 줄 세운 풀기가 있으면 지금 한다. 방금 건 강제 지정도 그것이 푼다
        if (afterWork()) return;
        if (again != null) {
            ShownText w = again;
            again = null;
            apply(w);
            return;
        }
        if (s == PacesetterStatus.APPLIED) { retries = 0; return; }
        if (capabilities.table().get(Capability.MONITOR_PACING).no()) return;   // 다시 걸어도 같다
        long wait = PacesetterFlow.retryDelay(s, monitor(), retries);
        if (wait < 0) return;
        retries++;
        Log.i(TAG, (wait / 1000) + "초 뒤 다시 걸기 (" + retries + "/" + PacesetterFlow.RETRY_MS.length + ")");
        schedule(ShownText.of(R.string.pacer_why_retry, retries, PacesetterFlow.RETRY_MS.length), wait);
    }

    // ================= 페어링 =================
    /**
     * 페어링해 둔 키를 무선 디버깅이 더는 받지 않는다 (F-47): 걸기·풀기가 붙다가 본 것. '페어링함' 을 지워 다음부터 붙어 보지 않고
     * (머리줄은 NOT_PAIRED 로 '페어링이 풀렸어요'), Pocketop 알림으로 페어링을 묻는다 (그 뒤로는 모니터를 꽂을 때마다, {@link #apply}). 7일 adb 권한 시간 제한
     * ({@code adb_allowed_connection_time}) 으로 키가 빠진 것으로 본다
     */
    private void lostPairing(ShownText detail) {
        if (!record.keyRejected()) return;
        Log.i(TAG, "페어링이 풀림: " + detail);
        noticePairingLost();
    }

    /**
     * 폰 셸({@link PhoneShell}·{@link PhoneCommand})이 붙다가 키를 거절당했다 (메인 스레드가 아니어도 된다). 그것만으로 '페어링함' 을 지우지 않고
     * ({@link PairingRecord#shellRejected}) 이 일꾼이 직접 붙어 본다 ({@link PacesetterFlow#recheck}): 기준 화면이 걸려 있으면 다시 걸지 않고
     * 붙어만 보고, 아니면 모니터가 있으면 걸기, 없으면 남은 강제 지정 풀기. 그쪽이 NOT_PAIRED 를 보면 {@link #lostPairing}
     */
    public void recheckPairing() {
        main.post(() -> {
            if (!use() || !record.shellRejected()) return;
            Log.i(TAG, "폰 셸: 키를 거절당했다고 함 — 직접 붙어 본다");
            switch (PacesetterFlow.recheck(status, monitor())) {
                case CHECK: check("폰 셸"); break;
                case APPLY: apply(ShownText.of(R.string.pacer_why_shell)); break;
                case RELEASE: release("폰 셸"); break;
            }
        });
    }

    /**
     * 붙어만 본다 (메인 스레드): 기준 화면은 걸린 채로 두고 무선 디버깅이 Pocketop 키를 받는지만. 상태는 그대로이고 결과는 로그로,
     * 키 거절이면 '페어링이 풀렸어요' 알림. 다른 일이 도는 중이면 그 일이 붙으며 같은 것을 본다
     */
    private void check(@NotShown("로그") String why) {
        if (busy) {
            Log.i(TAG, why + ": 다른 일이 붙어 보는 중 — 그 결과로 가른다");
            return;
        }
        busy = true;
        worker.execute(() -> {
            PacesetterFlow.Outcome o = flow.check();
            // 붙어 보기는 기준 화면이 걸린 채로 시작했다. 그 사이 모니터를 뺐으면 뺄 때 줄 세운 풀기가 푼다
            main.post(() -> connected(why, "붙어 보기", o, monitor() ? PacesetterStatus.APPLIED : null));
        });
    }

    /**
     * 설정 화면과 Pocketop 알림의 '페어링'. 게스트에 adb 가 없으면 먼저 깐다. 그 뒤 코드 입력 알림을 띄우고 무선 디버깅 설정을 연다.
     * 설정의 페어링 창은 다른 앱으로 가면 닫히고 코드도 무효가 된다. 그래서 이 코드만 폰 모달이 아니라 알림의 답장 칸으로 받는다
     * ({@link PairingReceiver}, ADR-0034 의 예외).
     */
    public void startPairing() {
        pairedOk = false;
        if (!use()) { set(PacesetterStatus.NOT_USED, null); return; }
        if (!GuestAdb.guest()) { set(PacesetterStatus.NO_GUEST, null); return; }
        if (busy) { set(status, ShownText.of(R.string.pacer_wait_other)); return; }
        notices.withdraw(ASK_PAIR);
        // 페어링하려고 무선 디버깅을 켠다: 그동안과 조금 뒤까지 스스로 끄지 않는다
        WirelessAutoOff.of(app).pairingStarts();
        record.pairingStarted();
        DebugFlags.of(app).expectChange();
        unschedule();   // 예약된 다시 걸기가 페어링 사이에 끼지 않게
        if (adb.installed()) { askCode(); return; }
        busy = true;
        set(PacesetterStatus.INSTALLING, null);
        worker.execute(() -> {
            String out = adb.install();
            main.post(() -> {
                busy = false;
                afterWork();   // 설치하는 사이 모니터를 뺐으면
                if (adb.installed()) { askCode(); return; }
                record.pairingEnded(false);
                set(PacesetterStatus.FAILED, ShownText.of(R.string.pacer_no_adb, out));
            });
        });
    }

    private void askCode() {
        if (!use()) return;   // adb 를 까는 사이에 껐다
        set(PacesetterStatus.PAIRING, null);
        notifyPairing(Texts.get(LocalNetwork.allowed(app) ? R.string.pacer_note_ask : R.string.pacer_local_network), true);
        openWirelessDebugging();
    }

    /** 알림 답장 칸에서 온 입력 (PairingReceiver, 메인 스레드) */
    void onPairingInput(String text) {
        if (!use()) { nm.cancel(NOTE_PAIRING); return; }   // 거둔 알림에 이미 답하고 있었다
        AdbCommands.PairingInput in = AdbCommands.pairingInput(text);
        if (in == null) { notifyPairing(Texts.get(R.string.pacer_note_six), true); return; }
        if (busy) { notifyPairing(Texts.get(R.string.pacer_note_busy), true); return; }
        record.pairingStarted();
        busy = true;
        set(PacesetterStatus.PAIRING, ShownText.of(R.string.pacer_pairing_now));
        notifyPairing(Texts.get(R.string.pacer_note_pairing), false);
        worker.execute(() -> {
            int port = in.port();
            if (port == 0) {
                List<Integer> found = ports.find(AdbPorts.PAIRING);
                if (!found.isEmpty()) port = found.get(0);
            }
            PacesetterFlow.Outcome o = port == 0
                    ? new PacesetterFlow.Outcome(PacesetterStatus.NOT_PAIRED,
                            ShownText.of(LocalNetwork.allowed(app) ? R.string.pacer_no_pair_port : R.string.pacer_local_network), List.of())
                    : flow.pair(port, in.code());
            main.post(() -> paired(o));
        });
    }

    private void paired(PacesetterFlow.Outcome o) {
        busy = false;
        for (String line : o.trace()) Log.i(TAG, "  " + line);
        Log.i(TAG, "페어링 → " + o.status() + ": " + o.text());
        boolean ok = o.status() == PacesetterStatus.PAIRED;
        record.pairingEnded(ok);
        pairedOk = ok;
        afterWork();   // 페어링하는 사이 모니터를 뺐으면. 아래 걸기는 풀기가 끝난 뒤로 줄을 선다(again)
        if (!ok) {
            notifyPairing(o.detail(), true);
            set(PacesetterStatus.NOT_PAIRED, o.text());
            return;
        }
        notifyPairing(Texts.get(R.string.pacer_note_paired), false);
        // 방금 페어링했으니 켜져 있다: 앞의 헛된 붙어 보기 때문에 쉬지 않는다
        DebugFlags.of(app).expectChange();
        set(PacesetterStatus.PAIRED, null);
        for (Runnable r : new ArrayList<>(onPaired)) r.run();
        // 연결 포트는 페어링 포트와 다르다: 걸기가 마지막 포트 → mDNS 순으로 찾는다
        apply(ShownText.of(R.string.pacer_why_paired));
    }

    // ================= 알림 · 설정 열기 =================
    private void channel() {
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, Texts.get(R.string.pacer_channel), NotificationManager.IMPORTANCE_HIGH));
    }

    /** 페어링 알림. input 이면 '코드 입력' 답장 칸을 단다 (같은 알림을 고쳐 쓴다) */
    private void notifyPairing(String text, boolean input) {
        try {
            channel();
            Notification.Builder b = new Notification.Builder(app, CHANNEL)
                    .setSmallIcon(android.R.drawable.ic_menu_manage)
                    .setContentTitle(Texts.get(R.string.pacer_note_title))
                    .setContentText(text)
                    .setStyle(new Notification.BigTextStyle().bigText(text))
                    .setOnlyAlertOnce(true)
                    .setAutoCancel(!input);
            if (input) {
                RemoteInput ri = new RemoteInput.Builder(KEY_CODE).setLabel(Texts.get(R.string.pacer_note_label)).build();
                // 답장 칸은 시스템이 결과를 채워 넣어야 해서 MUTABLE (받는 쪽은 Pocketop 안의 명시 컴포넌트)
                // 30 에서는 따로 말하지 않아도 MUTABLE 이다 (FLAG_MUTABLE 은 31 부터)
                int mutable = Api.android12() ? PendingIntent.FLAG_MUTABLE : 0;
                PendingIntent pi = PendingIntent.getBroadcast(app, 0, new Intent(app, PairingReceiver.class),
                        mutable | PendingIntent.FLAG_UPDATE_CURRENT);
                b.addAction(new Notification.Action.Builder(Icon.createWithResource(app, android.R.drawable.ic_menu_edit), Texts.get(R.string.pacer_note_enter), pi)
                        .addRemoteInput(ri).build());
            } else {
                b.setTimeoutAfter(60_000);
            }
            nm.notify(NOTE_PAIRING, b.build());
        } catch (RuntimeException e) {
            Log.w(TAG, "페어링 알림 실패", e);
        }
    }

    /**
     * 페어링이 풀렸다는 알림. 띄울지는 페어링 기록이 정한다 ({@link PairingRecord}: 페어링된 적이 있을 때, 모니터 연결에 한 번).
     * '페어링' 은 {@link #startPairing} 과 같다: 코드 입력 알림이 뜨고 개발자 옵션이 열린다
     */
    private void noticePairingLost() {
        notices.post(PocketopRequest.act(ASK_PAIR, Texts.get(R.string.notice_pair_lost_title), Texts.get(R.string.notice_pair_lost_text),
                Texts.get(R.string.notice_pair_lost_yes)), a -> { if (a.outcome() == Outcome.ALLOWED) main.post(this::startPairing); });
    }

    private void noticeWirelessOff() {
        boolean unknown = wireless() == Known.UNKNOWN;
        notices.post(PocketopRequest.act(ASK_WIRELESS, Texts.get(unknown ? R.string.notice_wireless_unknown_title : R.string.notice_wireless_title), Texts.get(R.string.notice_wireless_text),
                Texts.get(R.string.notice_wireless_yes)), a -> { if (a.outcome() == Outcome.ALLOWED) main.post(this::openWirelessDebugging); });
    }

    /**
     * 무선 디버깅을 켜 달라는 알림을 띄운다 (명령 pocketop pacesetter wireless remind, 재부팅 뒤 {@link WirelessReturn}). 누르면 개발자 옵션.
     *
     * @return 띄웠으면 true. '무선 디버깅 쓰기' 를 껐으면 띄우지 않고 false
     */
    public boolean remindWireless() {
        if (!use()) return false;
        noticeWirelessOff();
        return true;
    }

    /**
     * 개발자 옵션의 무선 디버깅 줄로 (삼성은 강조 키를 무시할 수 있다: 그래도 개발자 옵션은 열린다).
     * 설정 앱의 창이 남아 있으면 안드로이드는 새 화면을 열지 않고 그 창을 앞으로만 가져온다: 비우고 연다
     *
     * @return 개발자 옵션을 여는 인텐트 (새 태스크)
     */
    public static Intent wirelessDebuggingIntent() {
        return new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
                .putExtra(":settings:fragment_args_key", "toggle_adb_wireless")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
    }

    /** 개발자 옵션의 무선 디버깅 줄을 연다 ({@link #wirelessDebuggingIntent}). 열 화면이 없으면 로그만 남긴다 */
    public void openWirelessDebugging() {
        try {
            app.startActivity(wirelessDebuggingIntent());
        } catch (ActivityNotFoundException e) {
            Log.w(TAG, "개발자 옵션을 열지 못함", e);
        }
    }
}
