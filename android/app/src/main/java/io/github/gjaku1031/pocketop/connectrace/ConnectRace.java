package io.github.gjaku1031.pocketop.connectrace;

import io.github.gjaku1031.pocketop.door.DoorAuth;
import io.github.gjaku1031.pocketop.door.DoorKey;
import io.github.gjaku1031.pocketop.door.DoorKeys;
import android.content.Context;
import android.content.SharedPreferences;
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Display;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.notice.AndroidNotices;
import io.github.gjaku1031.pocketop.notice.Outcome;
import io.github.gjaku1031.pocketop.notice.PocketopRequest;
import io.github.gjaku1031.pocketop.pacesetter.PhoneCommand;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * 연결 순간 경주의 Pocketop 쪽 (ADR-0030): 셸 uid 의 상주 프로세스({@link ConnectRaceMain})를 Pocketop 의 셸 권한으로
 * 띄우고 내리고 상태를 묻는다. 길은 {@link PhoneCommand} (게스트 adb → 이 폰의 무선 디버깅, ADR-0025).
 * <p>
 * <b>켜고 끄는 것과 목표 주사율은 Pocketop 설정 {@link PocketopSettings#MONITOR_HZ}</b> (기본 "120", ADR-0030 개정):
 * 60 이면 끔, 그 밖(120·144·커스텀 정수)이면 그 주사율이 목표다. {@code pocketop settings set} 으로 바꾸면 바로 상주를 띄우거나(목표가 바뀌면
 * 새 상주가 옛것을 내린다, {@link Residents}) 내린다 ({@link #settingChanged}). release 빌드에서도 같다 — 디버그 인텐트가 없어도 Pocketop 이
 * 시작할 때 띄운다. 시험용으로 목표·폴링 간격을 따로 줄 수 있다: 디버그 인텐트 {@code --es debug race on [목표Hz] [폴링us]|off|status}
 * (on 은 설정이 60 이면 120 으로, off 는 60 으로 바꾼다). 그 둘은 이 기기의 것이라 Pocketop 설정과 다른 저장소({@value #PREFS})에 두고,
 * 설정이 바뀌면 지운다 ({@link RaceTrial}). 모니터가 목표(±1Hz, {@link ModePick})의 모드를 내놓지 않으면 상주는 걸지 않고, 모니터는
 * 선호 모드로 붙는다 (상주 로그와 {@code race status} 의 한 줄).
 * <p>
 * 켜 둔 동안 상주가 떠 있게 한다 ({@link #ensure}): Pocketop 시작, 무선 디버깅이 켜질 때(재부팅 뒤·adbd 가 다시 떠 상주가 죽은 뒤), 페어링이 막 됐을 때,
 * 모니터가 붙은 뒤(죽어 있었으면 다음 연결을 위해). 상주의 문이 답하고 설정이 같으면 셸에 붙지 않는다. 셸로 띄울 때 이미 떠 있으면
 * 새로 뜬 쪽이 물러나므로 되풀이해도 하나다 ({@link Residents}).
 * 내리는 것은 상주의 문으로 한다 ({@link #takeDown}): 앱이 무선 디버깅을 스스로 꺼 둔 동안에도 된다. 문으로 안 되면 셸로 내린다.
 * 꺼 둔(60) 채 셸에 붙을 수 있게 될 때마다({@link #shellReady}) 남아 있는 상주를 내린다: 상주는 Pocketop 보다 오래 살아서, 문의 끝내라는 말을
 * 모르는 앞 판의 것이나 설정이 지워진 뒤의 것이 돌고 있을 수 있다.
 * <p>
 * 모니터가 목표를 버티지 못해 상주가 물러났으면({@link Backoff}, ADR-0075) 상주가 적은 한 줄({@link HeldBack})을 읽어 알림을 한 번 띄우고, 설정 줄과
 * 명령이 보인다. 지우는 길은 기억의 세대를 올리는 것이다 ({@link #retryRate}): 세대는 상주의 시작 인자라 새 상주가 옛것을 갈아 치우며 지난 기억을 버린다.
 * 프로세스에 하나 ({@link #of}), 셸 일은 뒷 스레드 하나에서 줄 서서.
 */
@NotShown("셸 프로세스의 로그와 디버그 인텐트의 답")
public final class ConnectRace {
    public static final String TAG = ConnectRaceMain.TAG;
    /** 목표 주사율의 범위 (Hz): 상주가 받는 값이자 Pocketop 설정 monitorHz 의 커스텀 범위 (상수라 셸 프로세스에도 값으로 들어간다) */
    public static final int MIN_HZ = PocketopSettings.MONITOR_HZ_MIN, MAX_HZ = PocketopSettings.MONITOR_HZ_MAX;
    /** 이 기기의 시험 값을 두는 곳 ({@link RaceTrial}) */
    static final String PREFS = "pocketop-connect-race";
    /** 무선 디버깅 스위치 (pacesetter.MonitorPacesetter 와 같은 숨은 이름) */
    /** Pocketop 이 뜬 뒤·무선 디버깅이 켜진 뒤(adbd 가 포트를 열기까지)·모니터가 붙은 뒤(판정이 끝나기까지) 기다렸다 본다 */
    private static final long START_MS = 4_000, WIRELESS_MS = 4_000, MONITOR_MS = 8_000;
    private static final long SHELL_MS = 20_000;
    /** 클립보드 문의 토큰 ({@link ClipDoor}). 이 기기의 것: 한 번 만들어 간직한다 */
    /** 지난 것 둘 (지운다): 앞 판의 클립보드 문 토큰, door-narrow 의 문 토큰 (상주의 제 키로 바뀜, ADR-0074) */
    private static final String CLIP_TOKEN = "clipToken", DOOR_TOKEN = "doorToken";   // 둘 다 지난 것: 지운다

    /** 물러난 모니터 기억의 세대, 알림을 띄운 물러남의 시각 ({@link HeldBack#at}) */
    private static final String BACKOFF_EPOCH = "backoffEpoch", BACKOFF_NOTICED = "backoffNoticed";
    /** 물러남 알림의 묶는 열쇠 */
    private static final String HELD_NOTICE = "rate-held";

    @android.annotation.SuppressLint("StaticFieldLeak")   // 쥐고 있는 것은 앱 Context 다
    private static ConnectRace instance;

    /**
     * 프로세스에 하나인 연결 순간 경주의 앱 쪽을 얻는다. 처음 부르면 만든다 (앱 Context 만 쥔다).
     *
     * @param c 아무 Context
     * @return 프로세스에 하나인 것
     */
    public static synchronized ConnectRace of(Context c) {
        if (instance == null) instance = new ConnectRace(c);
        return instance;
    }

    private final Context app;
    private final RaceTrial trial;
    private final PocketopSettings settings;
    private final DisplayManager dm;
    private final SharedPreferences prefs;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> new Thread(r, "pocketop-connect-race"));
    private boolean started;
    /** 마지막으로 읽은 물러난 상태와 그 바뀜을 듣는 쪽 */
    private volatile HeldBack held = HeldBack.NONE;
    private final List<Runnable> heldObservers = new CopyOnWriteArrayList<>();
    /** Pocketop 종료 ({@link #stopForQuit}): 이 뒤로는 상주를 띄우지 않는다. 아무 스레드에서 */
    private volatile boolean quitting;
    /** 종료 타일의 무선 디버깅 끄기에 쓸 권한을 셸로 주는 때: 이 셸 길과 같은 때에 본다 */
    private final io.github.gjaku1031.pocketop.pacesetter.SecureSettingsGrant secureGrant = new io.github.gjaku1031.pocketop.pacesetter.SecureSettingsGrant();

    private ConnectRace(Context c) {
        app = c.getApplicationContext();
        prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        settings = new PocketopSettings(app);
        trial = new RaceTrial(new RaceTrial.Store() {
            @Override public boolean has(String key) { return prefs.contains(key); }
            @Override public int getInt(String key, int fallback) { return prefs.getInt(key, fallback); }
            @Override public void putInt(String key, int value) { prefs.edit().putInt(key, value).apply(); }
            @Override public void remove(String key) { prefs.edit().remove(key).apply(); }
        }, settings::monitorHz);
        dm = app.getSystemService(DisplayManager.class);
    }

    /** 앱의 문 서명 키 (ADR-0074). 상주는 시작 인자로 패키지 이름을 받아 공개 키를 앱에게서 받는다 */
    private final DoorAuth.Signer signer = DoorKey.signer();

    /**
     * 클립보드 문에 붙을 때 쓸 키 짝. 상주의 공개 키는 부를 때마다 파일에서 다시 읽는다: 상주가 다시 뜨면 키가 바뀐다.
     *
     * @return 클립보드 문에 붙을 때 쓰는 것: 앱의 서명 키와 상주가 적어 둔 공개 키 (아무 스레드)
     */
    public DoorAuth.App clipSide() { return DoorKeys.appSide(signer, ClipDoor.PORT_FILE); }

    /** 지난 토큰들을 지운다 (ADR-0074, 아무 스레드). 앞 판 상주는 다음에 셸로 띄울 때 인자가 달라 갈아 치운다 */
    private void dropLegacyToken() { if (prefs.contains(CLIP_TOKEN) || prefs.contains(DOOR_TOKEN)) prefs.edit().remove(CLIP_TOKEN).remove(DOOR_TOKEN).apply(); }

    /** 꽂는 순간 모드를 걸지 (Pocketop 설정이 60 이 아니다, 기본 120 = 켬) */
    private boolean on() { return settings.monitorHz() != PocketopSettings.MONITOR_HZ_OFF; }
    private String apk() { return app.getApplicationInfo().sourceDir; }
    private String setting() {
        return (on() ? "켬" : "끔") + " (설정 " + PocketopSettings.MONITOR_HZ + "=" + settings.getString(PocketopSettings.MONITOR_HZ) + ", " + trial.text() + ")";
    }

    // ================= 듣기 =================
    /** PocketopService 가 시작할 때 (여러 번 불러도 한 번, 메인 스레드) */
    public void start() {
        if (started) return;
        started = true;
        // 앞 판의 클립보드 문 토큰: 토큰을 쓰던 판의 문에는 끝내라는 말이 없어 옛 상주는 다음에 셸로 띄울 때 갈아 끼운다 (LegacyResident). 토큰은 쓸 일이 없다
        worker.execute(this::dropLegacyToken);
        dm.registerDisplayListener(displays, main);
        io.github.gjaku1031.pocketop.pacesetter.WirelessDebugging.watch(app, wirelessWatch);
        // 페어링 전의 시작과 무선 디버깅 켜짐은 셸에 닿지 못한다: 듣지 않으면 모니터를 다시 꽂을 때까지 상주가 없다
        io.github.gjaku1031.pocketop.pacesetter.MonitorPacesetter.of(app).onPaired(() -> shellReady("페어링함"));
        worker.execute(this::lookHeld);
        main.postDelayed(() -> shellReady("Pocketop 시작"), START_MS);
    }

    private final DisplayManager.DisplayListener displays = new DisplayManager.DisplayListener() {
        @Override public void onDisplayAdded(int id) {
            if (!on()) return;
            Display d = dm.getDisplay(id);
            if (d == null || (d.getFlags() & Display.FLAG_PRESENTATION) == 0) return;
            main.postDelayed(() -> {
                // DisplayManager 가 말하는 모니터 모드. 이긴 판도 60 이다 (F-39: DisplayManager 는 연결 순간의 모드를 그대로 쥐고,
                // SurfaceFlinger 만 건 주사율로 읽는다). 이겼는지는 상주의 판정 줄(SF 의 활성 모드)과 race status 가 말한다
                Display now = dm.getDisplay(id);
                if (now != null) {
                    Display.Mode m = now.getMode();
                    Log.i(TAG, "모니터 연결 (DisplayManager 가 본 것): " + io.github.gjaku1031.pocketop.log.Masked.of(now.getName()) + " " + m.getPhysicalWidth() + "x" + m.getPhysicalHeight()
                            + " 모드 " + String.format(Locale.ROOT, "%.2f", m.getRefreshRate()) + "Hz" + alternatives(m)
                            + " — 이 값으로는 이겼는지 모른다 (F-39), 판정은 상주 줄·race status");
                }
                ensure("모니터 연결");
                // 상주의 logcat 은 셸 uid 라 앱 로그에 없다: 이긴지 진지(느린 폴링이었는지)를 상주가 적은 기록에서 옮긴다
                worker.execute(() -> {
                    Log.i(TAG, "모니터 연결: " + recordLine(RaceRecord.read(ConnectRaceMain.STATUS_FILE)));
                    lookHeld();
                });
            }, MONITOR_MS);
        }
        @Override public void onDisplayRemoved(int id) { }
        @Override public void onDisplayChanged(int id) { }
    };

    private final Runnable wirelessWatch = () -> { if (wireless()) main.postDelayed(() -> shellReady("무선 디버깅 켜짐"), WIRELESS_MS); };

    /**
     * 셸에 다시 붙을 수 있게 됐다 (Wi-Fi 가 늦게 붙음, 메인 스레드): 경주와 일꾼 상주 가운데 없는 것을 띄운다.
     *
     * @param why 로그에 적는 계기
     */
    public void shellBack(String why) { if (started && !quitting) shellReady(why); }

    /** 셸에 붙을 수 있게 됐을 때 할 일 모두 (메인 스레드) */
    private void shellReady(String why) {
        grantSecureSettings(why);
        askCapabilities();
        ensure(why);
        // 무선 디버깅이 꺼진 채 앱이 올라왔으면 앞 판 상주는 문으로도 셸로도 내리지 못했다: 켜질 때 여기서 내린다
        if (!on() && !quitting) worker.execute(() -> Log.i(TAG, why + ", 경주는 꺼져 있음: 남은 상주 내리기 → " + takeDown(SHELL_MS, false)));
        // 일꾼 상주 (ADR-0073): 경주를 꺼도(60Hz) 뜬다. 떠 있으면 셸에 붙지 않는다
        io.github.gjaku1031.pocketop.shellworker.ShellWorker.of(app).ensure(why);
    }

    /**
     * 상주가 적은 마지막 경주 기록을 앱 로그 한 줄로.
     *
     * @param record {@link RaceRecord#read} 의 답 (못 읽었으면 null)
     * @return 로그 줄
     */
    static String recordLine(String record) {
        return record == null ? "상주의 경주 기록을 읽지 못함 (상주가 없거나, 앱이 읽게 두지 않은 앞 판 상주)" : "상주의 경주 기록 → " + record;
    }

    private static String alternatives(Display.Mode m) {
        if (!io.github.gjaku1031.pocketop.capability.Api.android12()) return "";
        float[] alt = m.getAlternativeRefreshRates();
        if (alt.length == 0) return "";
        StringBuilder b = new StringBuilder(" (대체 ");
        for (int i = 0; i < alt.length; i++) b.append(i > 0 ? "·" : "").append(Math.round(alt[i]));
        return b.append(")").toString();
    }

    /** 무선 디버깅에 붙어 볼 만한지. 켜졌는지 모르면 붙어 보는 쪽이다 (ADR-0076) */
    private boolean wireless() { return io.github.gjaku1031.pocketop.pacesetter.DebugFlags.of(app).mayReach(); }

    /**
     * 종료 타일이 무선 디버깅을 끌 수 있게 WRITE_SECURE_SETTINGS 를 셸로 준다 ({@link io.github.gjaku1031.pocketop.pacesetter.SecureSettingsGrant}):
     * 무선 디버깅이 켜져 있고 권한이 없을 때, 이 프로세스에서 셸이 한 번 돌 때까지. 경주가 꺼져 있어도 본다. 결과는 로그로만.
     * 같은 uid 인 게스트도 secure·global 설정을 쓸 수 있게 된다 (ADR-0025 결과)
     */
    private void grantSecureSettings(String why) {
        if (quitting) return;
        boolean granted = app.checkSelfPermission(io.github.gjaku1031.pocketop.pacesetter.SecureSettingsGrant.PERMISSION) == android.content.pm.PackageManager.PERMISSION_GRANTED;
        // 일꾼 상주가 살아 있으면 무선 디버깅 없이도 준다 (그에게 맡긴다)
        if (!secureGrant.due(wireless() || io.github.gjaku1031.pocketop.shellworker.ShellWorker.of(app).alive(), granted)) return;
        worker.execute(() -> {
            PhoneCommand.Result r = io.github.gjaku1031.pocketop.shellworker.ShellWorker.of(app).orShell(io.github.gjaku1031.pocketop.shellworker.WorkerVerb.GRANT_SECURE,
                    io.github.gjaku1031.pocketop.pacesetter.SecureSettingsGrant.command(app.getPackageName()), SHELL_MS);
            if (!r.ran()) { Log.i(TAG, why + ": 무선 디버깅 끄기 권한을 주지 못함 — 셸에 붙지 못함 (" + r.why() + "), 다음 때 다시"); return; }
            secureGrant.ran();
            boolean now = app.checkSelfPermission(io.github.gjaku1031.pocketop.pacesetter.SecureSettingsGrant.PERMISSION) == android.content.pm.PackageManager.PERMISSION_GRANTED;
            Log.i(TAG, why + ": 무선 디버깅 끄기 권한(WRITE_SECURE_SETTINGS) pm grant → " + (now ? "받음" : "받지 못함: " + r.tail(2)));
            if (now) io.github.gjaku1031.pocketop.pacesetter.AndroidKeyExpiry.of(app).look("설정 권한을 받음");
        });
    }

    /** 능력표의 셸만 볼 수 있는 칸을 채운다: 무선 디버깅에 붙을 수 있을 때, 이 안드로이드 빌드에서 한 번. 경주가 꺼져 있어도 묻는다 */
    private void askCapabilities() {
        io.github.gjaku1031.pocketop.capability.Capabilities caps = io.github.gjaku1031.pocketop.capability.Capabilities.of(app);
        if (quitting || !caps.needsShell() || !(wireless() || io.github.gjaku1031.pocketop.shellworker.ShellWorker.of(app).alive())) return;
        worker.execute(() -> {
            PhoneCommand.Result r = io.github.gjaku1031.pocketop.shellworker.ShellWorker.of(app).orShell(io.github.gjaku1031.pocketop.shellworker.WorkerVerb.CAPABILITY,
                    io.github.gjaku1031.pocketop.capability.Capabilities.shellCommand(), SHELL_MS);
            if (r.ran()) caps.shellAnswered(r.out());
            else Log.i(TAG, "능력표: 셸에 붙지 못함 (" + r.why() + "), 다음 때 다시");
        });
    }

    /**
     * 켜 두었으면 상주가 떠 있게 한다. 먼저 상주의 문({@link ClipDoor#ask})에 묻는다: 살아 있고 목표·폴링·APK 가 지금 것과 같으면 셸
     * (무선 디버깅)에 붙지 않는다. 문이 답하지 않거나 다르면 예전처럼 셸로 띄운다 (같은 것이 떠 있으면 새것이 물러난다). 결과는 로그로만
     */
    private void ensure(String why) {
        if (!on() || quitting) return;
        int hz = trial.hz(), pollUs = trial.pollUs(), epoch = epoch();
        worker.execute(() -> {
            if (quitting) return;   // 줄 서 있는 사이 Pocketop 종료가 시작됐다: 내린 상주를 다시 띄우지 않게
            String about = ClipDoor.ask(DoorAuth.readPort(ClipDoor.PORT_FILE), clipSide());
            if (ClipDoor.same(about, hz, pollUs, epoch, apk())) {
                Log.i(TAG, why + ": 상주 확인 → 상주의 문이 답함 (목표 " + hz + "Hz, 셸에 붙지 않음)");
                return;
            }
            PhoneCommand.Result r = PhoneCommand.run(app, RaceShell.launch(apk(), hz, pollUs, app.getPackageName(), android.os.Process.myUid(), epoch), SHELL_MS);
            Log.i(TAG, why + ": 상주 확인 (문: " + (about == null ? "답 없음" : "설정이 다름") + ") → " + statusLine(r));
            String died = r.ran() ? io.github.gjaku1031.pocketop.door.EarlyExit.of(r.out()) : null;
            if (died != null) Log.w(TAG, why + ": 경주 상주를 " + died);
            // 스스로 끈 동안이면 켜서 다시 띄운다 (무선 디버깅이 켜져 있으면 할 일이 없다)
            if (!r.ran()) io.github.gjaku1031.pocketop.pacesetter.WirelessAutoOff.of(app).needShell("경주 상주 · " + why);
        });
    }

    /**
     * 켜 두었으면 지금 목표·폴링·APK 의 상주가 문에서 답하는가 (뒷 스레드, 막힌다). 무선 디버깅 스스로 끄기가 끄기 전에 본다.
     *
     * @return 답한다 (꺼 두었으면 쓸 상주가 없어 참)
     */
    public boolean residentAnswers() {
        if (!on()) return true;
        return ClipDoor.same(ClipDoor.ask(DoorAuth.readPort(ClipDoor.PORT_FILE), clipSide()), trial.hz(), trial.pollUs(), epoch(), apk());
    }

    /**
     * Pocketop 종료 (종료 타일, 메인 스레드): 상주를 내리고 더는 띄우지 않는다 (모니터 연결·무선 디버깅 켜짐을 듣지 않는다).
     * 상주는 셸 uid 라 Pocketop 프로세스를 내려도 남는다. 문으로 안 될 때 셸로 가도록 게스트 adb 가 살아 있을 때 먼저 내린다.
     * 내리기는 뒷 스레드의 줄 선 일 뒤에서 돈다 ({@link #takeDown}).
     *
     * @param timeoutMs 상주를 내리는 시간 제한 (밀리초). 문에 쓴 시간을 뺀 나머지가 셸 명령의 것
     * @return 상태 줄이 나올 Future (못 돌렸으면 "실패: …")
     */
    public java.util.concurrent.Future<String> stopForQuit(long timeoutMs) {
        quitting = true;
        if (started) {
            dm.unregisterDisplayListener(displays);
            io.github.gjaku1031.pocketop.pacesetter.WirelessDebugging.unwatch(app, wirelessWatch);
        }
        return worker.submit(() -> takeDown(timeoutMs, false));
    }

    /**
     * Pocketop 설정 {@link PocketopSettings#MONITOR_HZ} 가 바뀌었다 ({@code pocketop settings set}, 메인 스레드): 60 이 아니면 그 목표로 상주를 띄우고
     * (목표가 바뀌었으면 새 상주가 옛것을 내린다) 60 이면 내린다.
     * 디버그 인텐트로 바꾼 목표·폴링은 지워 기본값으로 돌린다 ({@link RaceTrial}). 지금 붙은 모니터는 그대로다 — 모드는 꽂는 순간에만
     * 걸린다 (F-01). 물러난 모니터의 기억도 지운다 (ADR-0075). 결과는 로그로만
     */
    public void settingChanged() {
        boolean cleared = trial.settingChanged();
        forgetHeld("설정이 바뀜");
        Log.i(TAG, "설정이 바뀜: " + setting() + (cleared ? " — 디버그로 바꾼 목표·폴링을 기본값으로 되돌림" : ""));
        if (on()) ensure("설정 " + settings.monitorHz() + "Hz");
        else worker.execute(() -> Log.i(TAG, "설정 60Hz (경주 끔): 상주 내리기 → " + takeDown(SHELL_MS, false)));
    }

    /**
     * 설정 '무선 디버깅 쓰기' 가 바뀌었다 (메인 스레드). 끄면 상주를 내린다: 상주는 셸 uid 라 두면 Pocketop 이 붙지 않아도 계속 돈다.
     * 켜면 다시 띄운다. 꺼진 동안의 {@link #ensure} 는 {@link PhoneCommand} 가 막는다
     */
    public void useChanged() {
        if (PocketopSettings.wirelessUse(app)) shellReady("무선 디버깅 쓰기");
        else worker.execute(() -> Log.i(TAG, "무선 디버깅 쓰지 않음: 상주 내리기 → " + takeDown(SHELL_MS, true)));
    }

    /**
     * 상주를 내린다 (뒷 스레드, 막힌다). 무선 디버깅은 평소에 꺼져 있어(스스로 끄기) 셸 길만으로는 닿지 못한다: 문이 먼저다.
     *
     * @param timeoutMs 시간 제한 (밀리초)
     * @param useOff    '무선 디버깅 쓰기' 를 끄며 치운다: 셸 길이 꺼진 뒤에도 한 번 붙는다 ({@link PhoneCommand#cleanUp})
     * @return 로그 한 줄. 내리지 못했으면 "실패:" 로 시작한다
     */
    private String takeDown(long timeoutMs, boolean useOff) {
        long until = android.os.SystemClock.elapsedRealtime() + timeoutMs;
        return takeDown(() -> ClipDoor.quit(DoorAuth.readPort(ClipDoor.PORT_FILE), clipSide()), () -> {
            long left = Math.max(1, until - android.os.SystemClock.elapsedRealtime());
            String stop = RaceShell.stop(apk());
            return statusLine(useOff ? PhoneCommand.cleanUp(app, stop, left) : PhoneCommand.run(app, stop, left));
        });
    }

    /**
     * 내리는 차례: 문이 끝냈다고 하면 셸에 붙지 않고, 아니면 셸로 내린다. 듣는 것이 없을 때도 셸로 본다: 문을 열지 못한 상주나 막 뜨는 상주가 있을 수 있다.
     *
     * @param door  문으로 끝내기 ({@link ClipDoor#quit}): 됐으면 null, 아니면 까닭
     * @param shell 셸로 내리기: 상태 줄, 안 됐으면 "실패:" 로 시작하는 까닭
     * @return 로그 한 줄
     */
    static String takeDown(java.util.function.Supplier<String> door, java.util.function.Supplier<String> shell) {
        String no = door.get();
        return no == null ? "상주가 문에서 끝난다고 답함" : shell.get() + " (문: " + no + ")";
    }

    // ================= 물러난 모니터 (ADR-0075) =================
    private int epoch() { return prefs.getInt(BACKOFF_EPOCH, 0); }

    /**
     * 지금(모니터가 없으면 마지막으로) 붙은 모니터가 목표 주사율에서 물러나 있는가. 파일을 바로 읽는다 (한 줄).
     *
     * @return 물러난 상태. 아니거나 경주를 껐으면 {@link HeldBack#NONE}
     */
    public HeldBack readHeldBack() {
        if (!on() || !PocketopSettings.wirelessUse(app)) return HeldBack.NONE;   // 상주가 없으니 남은 글은 지난 것이다
        return BackoffFiles.shown(ConnectRaceMain.HELD_BACK_FILE).inEpoch(epoch());
    }

    /**
     * 마지막으로 읽어 둔 물러난 상태 (설정 화면이 그릴 때마다 읽는다). 모니터가 붙은 뒤 상주를 볼 때 새로 읽는다.
     *
     * @return 물러난 상태, 아니면 {@link HeldBack#NONE}
     */
    public HeldBack heldBack() { return held; }

    /**
     * {@link #heldBack} 의 바뀜을 듣는다.
     *
     * @param r 바뀌면 부를 것 (아무 스레드에서나 불린다)
     */
    public void addHeldObserver(Runnable r) { heldObservers.add(r); }

    /**
     * 듣던 것을 뗀다.
     *
     * @param r {@link #addHeldObserver} 로 단 것
     */
    public void removeHeldObserver(Runnable r) { heldObservers.remove(r); }

    /** 새로 읽고, 새로 물러났으면 알림을 한 번 띄운다 (뒷 스레드) */
    private void lookHeld() {
        HeldBack h = readHeldBack();
        show(h);
        if (!h.now() || prefs.getLong(BACKOFF_NOTICED, 0) == h.at()) return;
        prefs.edit().putLong(BACKOFF_NOTICED, h.at()).apply();
        Log.i(TAG, "물러남 알림: " + h.goalHz() + "Hz 를 버티지 못해 " + h.usedHz() + "Hz");
        String goal = h.goalHz() + "Hz", used = h.usedHz() + "Hz";
        AndroidNotices.of(app).notices.post(PocketopRequest.offer(HELD_NOTICE, Texts.get(R.string.notice_rate_held_title, goal, used),
                Texts.get(R.string.notice_rate_held_text, goal), Texts.get(R.string.monitor_rate_retry), null),
                a -> { if (a.outcome() == Outcome.ALLOWED) retryRate(); });
    }

    private void show(HeldBack h) {
        if (h.equals(held)) return;
        held = h;
        for (Runnable r : heldObservers) r.run();
    }

    /**
     * 물러난 모니터의 기억을 모두 지우고 다음 연결부터 목표 주사율을 다시 건다 (알림·설정의 '다시 시도', {@code pocketop monitor retry}). 아무 스레드.
     *
     * @return 지웠으면 true, 물러난 모니터가 없으면 false
     */
    public boolean retryRate() {
        if (!forgetHeld("다시 시도")) return false;
        ensure("주사율 다시 시도");
        return true;
    }

    /** 기억이 있으면 세대를 올린다. 없으면 그대로 둔다: 인자가 달라지면 멀쩡한 상주를 다시 띄우게 된다 */
    private synchronized boolean forgetHeld(String why) {
        int epoch = epoch();
        if (BackoffFiles.shown(ConnectRaceMain.HELD_BACK_FILE).inEpoch(epoch).count() == 0) return false;
        prefs.edit().putInt(BACKOFF_EPOCH, epoch + 1).apply();
        Log.i(TAG, why + ": 물러난 모니터의 기억을 지움");
        AndroidNotices.of(app).notices.withdraw(HELD_NOTICE);
        show(HeldBack.NONE);
        return true;
    }

    // ================= 디버그 명령 =================
    /**
     * 진단 낱말 {@code pocketop "debug race <명령>"} (DebugCommands). 셸을 거쳐 몇 초 걸려, 답은 뒷 스레드에서 answer 로.
     *
     * @param command {@code on [목표Hz] [폴링us]}·{@code off}·{@code status} 같은 명령 ({@link RaceShell#parse} 가 푼다)
     * @param answer  답 한 줄을 받을 쪽. 명령이 틀렸으면 부른 스레드에서 바로, 아니면 뒷 스레드에서 부른다
     */
    public void debug(String command, Consumer<String> answer) {
        RaceShell.Request r = RaceShell.parse(command);
        if (r.error() != null) { answer.accept(r.error()); return; }
        switch (r.kind()) {
            case ON: {
                // 꺼 두었으면 기본(120)으로 켠다. 목표를 주지 않았으면 설정의 것
                if (!on()) settings.setString(PocketopSettings.MONITOR_HZ, ((PocketopSettings.Choice) PocketopSettings.item(PocketopSettings.MONITOR_HZ)).def);
                trial.choose(r.hz(), r.pollUs());
                int hz = trial.hz();
                Log.i(TAG, setting());
                worker.execute(() -> answer.accept(answer(shell(RaceShell.launch(apk(), hz, r.pollUs(), app.getPackageName(), android.os.Process.myUid(), epoch())))));
                break;
            }
            case OFF:
                settings.setString(PocketopSettings.MONITOR_HZ, String.valueOf(PocketopSettings.MONITOR_HZ_OFF));
                Log.i(TAG, setting());
                worker.execute(() -> answer.accept(answer(takeDown(SHELL_MS, false))));
                break;
            default:
                worker.execute(() -> answer.accept(answer(shell(RaceShell.status(apk())))));
        }
    }

    /** 답 한 줄: 설정 — 상태 줄. 셸이 실패했으면 "실패:" 가 앞에 오게 (기다리는 도구가 실패로 읽는다) */
    private String answer(String shell) {
        return shell.startsWith("실패:") ? shell + " · 설정은 " + setting() : setting() + " — " + shell;
    }

    /** 셸 명령을 돌려 상태 줄을 꺼낸다 (뒷 스레드). 못 돌렸으면 "실패: " 로 시작하는 까닭 */
    private String shell(String command) { return statusLine(PhoneCommand.run(app, command, SHELL_MS)); }

    private static String statusLine(PhoneCommand.Result r) {
        if (!r.ran()) return "실패: 셸을 돌리지 못함 (" + r.why() + ")";
        String line = RaceShell.statusLine(r.out());
        if (line != null) return line;
        String tail = r.tail(3);
        return "실패: 상태 줄이 없음 (app_process 가 뜨지 못했을 수 있다" + (tail.isEmpty() ? "" : ": " + tail) + ")";
    }
}
