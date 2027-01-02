package io.github.gjaku1031.pocketop.shellinput;

import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.Toast;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.capability.Api;
import io.github.gjaku1031.pocketop.door.DoorAuth;
import io.github.gjaku1031.pocketop.input.KeyLocations;
import io.github.gjaku1031.pocketop.input.KeyStroke;
import io.github.gjaku1031.pocketop.pacesetter.AndroidWirelessReturn;
import io.github.gjaku1031.pocketop.pacesetter.Known;
import io.github.gjaku1031.pocketop.pacesetter.MonitorPacesetter;
import io.github.gjaku1031.pocketop.pacesetter.PhoneCommand;
import io.github.gjaku1031.pocketop.pacesetter.WirelessDebugging;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.settings.SettingEffects;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 입력을 셸에서 읽는 길의 앱 쪽 주인 (ADR-0037): 셸 uid 의 입력 상주({@link ShellInputMain})를 앱의 셸 권한으로 띄우고
 * ({@link PhoneCommand}, ADR-0025), 입력 문에 붙어 ({@link InputLink}) 받은 키와 마우스를 받는 쪽({@link Receiver})에 넘긴다.
 * 판단은 {@link InputClient} 와 {@link HoldRule} 이 하고 여기는 안드로이드 쪽 일만 한다: 시계, 저장, 폰의 키, 화면 켜 두기, 화면 꺼짐과 잠김.
 * <p>
 * <b>주인은 {@code PocketopService} 와 함께 산다</b>: 연결, 언제 쥘지, 어디로 가는지의 알림 글은 Activity 가 바뀌어도 여기에 이어진다.
 * Activity 가 내는 것은 모니터 화면에 딸린 둘뿐이다 ({@link Receiver}): 키와 마우스의 입구, 잡고 있는 종류. 모니터 화면(Presentation)이
 * Activity 의 창이라, Activity 가 없으면 모니터에 받을 것도 없다: 그때는 놓아 폰으로 보낸다.
 * <p>
 * <b>기본은 켬이다.</b> 설정 {@link PocketopSettings#SHELL_INPUT} 은 화면에 줄이 없고 명령 {@code settings set shellInput off} 로 끈다. 디버그 명령
 * {@code debug shellinput on|off|status|stats|stats reset} (docs/DEBUGGING.md)도 같은 값을 바꾼다. 무선 디버깅을 쓰지 않거나 페어링한 적이 없으면
 * 꺼 둔 것과 같다 ({@link #ready}): 띄우지도, 붙어 보지도, 알리지도 않는다. 꺼 두었거나 상주에 붙지 못하면 아무 일도 하지 않는다: 입력은 지금처럼 안드로이드가 주는 길로 온다.
 * <p>
 * 켜 둔 동안 상주가 떠 있게 한다: Pocketop 시작, 무선 디버깅이 켜질 때, 쥘 것이 있는데 붙지 못할 때 (셸은 {@value #LAUNCH_GAP_MS}ms 에
 * 한 번까지). 붙어 있는 동안 메인 스레드의 시계가 1초마다 살아 있다고 말한다: 메인이 멈추면 그 말도 멈춰 상주가 장치를 놓는다.
 * 폰 화면이 꺼지거나 잠기면 놓고, 켜져 풀리면 다시 쥔다 (화면 방송과, 그것을 놓쳤을 때를 위해 1초마다).
 * 끊기면 눌러 둔 것을 떼고 조금씩 간격을 늘리며 다시 붙는다. 연결마다 새 {@link InputLink} 다: 옛 연결의 늦은 일은 버린다.
 * <p>
 * <b>친 키·토큰·키의 수는 평소 로그에 남기지 않는다.</b> 수는 디버그 명령의 답으로만 낸다 ({@link InputTally}).
 * 프로세스에 하나 ({@link #of}), 메인 스레드 전용. 셸 일만 뒷 스레드 하나에서 줄 서서 돈다.
 */
@NotShown("로그와 디버그 인텐트의 답")
public final class ShellInput {
    /** 상주의 태그와 같다: 앱 쪽과 셸 쪽의 줄을 한 번에 본다 */
    public static final String TAG = InputRelay.TAG;
    /** 이 기기의 것: 상주를 띄운 적이 있는가 (내린 것을 확인하면 지운다), 앞 판의 입력 문 토큰 (앞 판 상주를 끝낼 때만, ADR-0074) */
    static final String PREFS = "pocketop-shell-input";
    private static final String LAUNCHED = "launched", LEGACY_TOKEN = "token", DOOR_TOKEN = "doorToken";   // 문 토큰은 지난 것 (상주의 제 키로 바뀜): 지운다
    /** 앱의 문 서명 키 (ADR-0074) */
    private final io.github.gjaku1031.pocketop.door.DoorAuth.Signer signer = io.github.gjaku1031.pocketop.door.DoorKey.signer();
    /** Pocketop 이 뜬 뒤·무선 디버깅이 켜진 뒤(adbd 가 포트를 열기까지) 기다렸다 띄운다. 연결 순간 경주의 셸과 겹치지 않게 조금 뒤다 */
    private static final long START_MS = 5_000, WIRELESS_MS = 5_000, SHELL_MS = 20_000;
    private static final long ALIVE_MS = 1_000;
    /** 다시 붙기까지: 못 붙을 때마다 두 배로, 붙으면 처음으로 */
    private static final long RETRY_MS = 3_000, RETRY_MAX_MS = 30_000;
    /** 저절로 띄우는 셸의 사이 (켜는 명령과 무선 디버깅 켜짐은 바로 띄운다) */
    private static final long LAUNCH_GAP_MS = 30_000;
    /** 화면 켜 두기: 이 길로 입력이 오는 동안 이만큼에 한 번, 이만큼의 시한으로 */
    private static final long WAKE_EVERY_MS = 5_000, WAKE_HOLD_MS = 6_000;
    /** 끝내라는 말이 상주에 닿을 틈 */
    private static final long QUIT_GRACE_MS = 2_000;

    /**
     * 받는 쪽 (모니터 화면의 Activity). 키와 마우스는 안드로이드가 주던 것과 같은 값이다: 받는 쪽은 지금 길과 같은 입구에 넣는다.
     * 모두 메인 스레드에서 부른다
     */
    public interface Receiver {
        /**
         * 키 하나를 받는다 (폰의 키({@link PhoneKeys})는 오지 않는다).
         *
         * @param s 안드로이드가 주던 것과 같은 꼴의 키
         * @return 받는 쪽이 다 보냈으면 참, 넘길 길이 없어 버렸으면 거짓
         */
        boolean key(KeyStroke s);
        /**
         * 이동과 그때의 버튼 상태를 받는다 ({@link ShellMouse.Out#move} 와 같은 값).
         *
         * @param eventNs  마지막 보고를 상주가 읽은 때 (단조 시계 ns)
         * @param oldestNs 모인 것 가운데 첫 보고를 읽은 때
         * @param samples  모인 보고 수 (이동이 없으면 0)
         * @param dx       가로로 움직인 양 (장치 단위)
         * @param dy       세로로 움직인 양 (장치 단위)
         * @param buttons  눌린 버튼 비트
         * @return 받았으면 참, 마우스 잡기가 꺼져 있어 버렸으면 거짓
         */
        boolean move(long eventNs, long oldestNs, int samples, float dx, float dy, int buttons);
        /**
         * 휠을 받는다.
         *
         * @param vertical   세로 칸 수 (위가 +)
         * @param horizontal 가로 칸 수 (오른쪽이 +)
         * @return 받았으면 참
         */
        boolean wheel(float vertical, float horizontal);
        /**
         * 상주가 알린 것이 바뀌었다 ({@link InputClient#seesKeyboard}·{@link InputClient#holdsKeyboard}·{@link InputClient#holdsMouse}, 사용자가 누른 단축키).
         * 붙을 때({@link #attach}) 한 번, 그 뒤로는 바뀔 때마다
         *
         * @param seesKeyboard  상주가 놓고 잡는 단축키를 볼 수 있다
         * @param holdsKeyboard 상주가 키보드를 독점해 그 키가 이 길로 온다
         * @param holdsMouse    상주가 마우스를 독점해 그 이동과 버튼이 이 길로 온다
         * @param chord         사용자가 단축키를 눌렀으면 그 결과, 아니면 NONE
         */
        void relay(boolean seesKeyboard, boolean holdsKeyboard, boolean holdsMouse, io.github.gjaku1031.pocketop.input.InputCapture.Chord chord);
    }

    @android.annotation.SuppressLint("StaticFieldLeak")   // 쥐고 있는 것은 앱 Context 다
    private static ShellInput instance;

    /**
     * 프로세스에 하나인 셸 입력 길을 얻는다. 처음 부르면 만든다 (메인 스레드, 앱 Context 만 쥔다).
     *
     * @param c 아무 Context
     * @return 프로세스에 하나인 것
     */
    public static synchronized ShellInput of(Context c) {
        if (instance == null) instance = new ShellInput(c);
        return instance;
    }

    private final Context app;
    private final SharedPreferences prefs;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> new Thread(r, "pocketop-shell-input"));
    private final InputTally tally = new InputTally();
    private final ShellKeyboard keyboard;
    private final InputClient client;
    private final HoldRule rule = new HoldRule();
    private final AudioManager audio;
    private final PowerManager power;
    private final KeyguardManager keyguard;
    private final PowerManager.WakeLock screen;
    private final Runnable repeat = this::repeatTick, alive = this::aliveTick, retry = this::connect;
    /** 지금의 연결 (붙는 중이거나 붙었다). 없으면 null */
    private InputLink link;
    private Receiver receiver;
    private boolean started;
    /** 마지막으로 알린 곳, 사용자의 단축키를 받는 쪽에 전하는 중인지 (그 사이에 바뀐 곳은 토스트로도 알린다) */
    private HoldRule.Where where = HoldRule.Where.NONE;
    private boolean chording;
    private final List<Runnable> noticeWatchers = new CopyOnWriteArrayList<>();
    /** Pocketop 종료 ({@link #stopForQuit}): 이 뒤로는 띄우지도 붙지도 않는다. 아무 스레드에서 읽는다 */
    private volatile boolean quitting;
    private long retryMs = RETRY_MS, lastLaunchMs = -LAUNCH_GAP_MS, lastWakeMs = -WAKE_EVERY_MS;
    /** 마지막 띄우기가 안 된 까닭, 사용자에게 보일 글 (됐거나 아직 모르면 null). 설정 화면이 아무 스레드에서 읽는다 */
    private volatile String failure;
    private String lastClosed = "붙은 적 없음", lastLaunch = "띄운 적 없음";

    @SuppressWarnings("deprecation")   // 화면을 켜 두는 wake lock: 다른 앱이 앞일 때는 창의 깃발(FLAG_KEEP_SCREEN_ON)로 할 수 없다
    private ShellInput(Context c) {
        app = c.getApplicationContext();
        prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        audio = app.getSystemService(AudioManager.class);
        // ACQUIRE_CAUSES_WAKEUP 은 쓰지 않는다: 전원 버튼으로 끈 화면은 다시 켜지 않는다. 세지 않는 잠금이라 다시 걸면 시한만 새로 선다
        power = app.getSystemService(PowerManager.class);
        keyguard = app.getSystemService(KeyguardManager.class);
        screen = power.newWakeLock(PowerManager.SCREEN_DIM_WAKE_LOCK | PowerManager.ON_AFTER_RELEASE, "pocketop:shell-input");
        screen.setReferenceCounted(false);
        keyboard = new ShellKeyboard(this::key, new ShellKeyboard.Timer() {
            @Override public void set(long delayMs) {
                main.removeCallbacks(repeat);
                main.postDelayed(repeat, delayMs);
            }
            @Override public void cancel() { main.removeCallbacks(repeat); }
        }, KeyLocations::keyAt, tally, ViewConfiguration.getKeyRepeatTimeout(), ViewConfiguration.getKeyRepeatDelay());
        ShellMouse mouse = new ShellMouse(new ShellMouse.Out() {
            @Override public boolean move(long eventNs, long oldestNs, int samples, float dx, float dy, int buttons) {
                Receiver r = receiver;
                return r != null && r.move(eventNs, oldestNs, samples, dx, dy, buttons);
            }
            @Override public boolean wheel(float vertical, float horizontal) {
                Receiver r = receiver;
                return r != null && r.wheel(vertical, horizontal);
            }
        }, tally, Api.android16());
        client = new InputClient(this::send, KeyLocations::deviceFor, keyboard, mouse, tally, System::nanoTime, this::relayChanged);
    }

    /**
     * 설정 '다른 앱을 열어도 모니터로' 를 켜 두었는지 (기본 켬). 아무 스레드에서.
     *
     * @return 켜 두었으면 참
     */
    public boolean on() { return PocketopSettings.shellInput(app); }

    /** 켜 두었고 상주를 띄울 길도 있다 ({@link HoldRule#ready}). 아무 스레드에서 */
    private boolean ready() { return HoldRule.ready(on(), PocketopSettings.wirelessUse(app), AndroidWirelessReturn.paired(app), launched()); }

    /** 상주를 띄운 적이 있다 (앞 판은 토큰이 그 표시였다). 아무 스레드에서 */
    private boolean launched() { return prefs.contains(LAUNCHED) || prefs.contains(LEGACY_TOKEN); }

    /** 상주를 띄우려 한다: 내린 것을 확인할 때까지 남긴다 */
    private void markLaunched() { prefs.edit().putBoolean(LAUNCHED, true).apply(); }

    /** 내렸다: 다음 시작 때 또 내리지 않는다. 앞 판 토큰도 쓸 일이 없다 */
    private void forgetLaunched() { prefs.edit().remove(LAUNCHED).remove(LEGACY_TOKEN).remove(DOOR_TOKEN).apply(); }

    /**
     * 앞 판(HMAC 토큰)의 입력 상주가 남았으면 옛 방식으로 끝내라고 한다 (뒷 스레드, ADR-0074 올라오는 폰). 무선 디버깅 없이도 된다.
     * 옛 상주가 없다고 알면 옛 토큰을 지운다
     */
    private void retireLegacy() {
        if (prefs.contains(DOOR_TOKEN)) prefs.edit().remove(DOOR_TOKEN).apply();
        String old = prefs.getString(LEGACY_TOKEN, null);
        if (old == null) return;
        io.github.gjaku1031.pocketop.door.LegacyResident.Outcome o = io.github.gjaku1031.pocketop.door.LegacyResident.retire(
                DoorAuth.readPort(InputDoor.PORT_FILE), old, InputDoor.LEGACY_HELLO, InputDoor.BIND, out -> out.write(InputWire.QUIT));
        Log.i(TAG, "앞 판 입력 상주 끝내기 → " + o);
        if (o.forget()) prefs.edit().remove(LEGACY_TOKEN).apply();
    }

    private String apk() { return app.getApplicationInfo().sourceDir; }

    /**
     * 켜 두었는데 되지 않는 까닭 (되거나 아직 모르면 null). 아무 스레드에서. 바뀌면 {@link #watchNotice} 로 알린다
     *
     * @return 까닭 한 줄 (사용자에게 보이는 글), 되거나 아직 모르면 null
     */
    public String failure() { return failure; }

    /**
     * 켜 두었으면 입력 상주에 붙어 있는가 (아무 스레드). 무선 디버깅 스스로 끄기가 끄기 전에 본다.
     *
     * @return 붙어 있다 (꺼 두었거나 띄울 길이 없으면 쓸 상주가 없어 참)
     */
    public boolean residentAnswers() { return !ready() || client.connected(); }

    private void failed(String why) {
        if (java.util.Objects.equals(why, failure)) return;
        failure = why;
        for (Runnable r : noticeWatchers) r.run();
    }

    // ================= 듣기 =================
    /** PocketopService 가 시작할 때 (여러 번 불러도 한 번, 메인 스레드). 꺼 두었으면 듣기만 하고, 전에 띄운 상주가 남았으면 내린다 */
    public void start() {
        if (started) return;
        started = true;
        WirelessDebugging.watch(app, wirelessWatch);
        // 페어링 전에 켜 두었으면 셸에 닿지 못했다
        MonitorPacesetter.of(app).onPaired(() -> { tell(); launch("페어링함", true); });
        IntentFilter phone = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        phone.addAction(Intent.ACTION_SCREEN_ON);
        phone.addAction(Intent.ACTION_USER_PRESENT);
        app.registerReceiver(phoneScreen, phone);
        checkPhone();
        // 앞 판의 상주가 남았으면 먼저 끝낸다 (띄우기는 START_MS 뒤라 그 앞이다): 새 앱은 옛 문과 말하지 못한다
        worker.execute(this::retireLegacy);
        if (on()) main.postDelayed(() -> launch("Pocketop 시작", false), START_MS);
        // 표시는 켠 적이 있고 내린 것을 아직 확인하지 못했을 때만 있다 (stopRelay)
        else if (launched() && PocketopSettings.wirelessUse(app)) main.postDelayed(() -> { if (!on()) stopRelay("꺼져 있음, 남은 상주 치우기", false); }, START_MS);
    }

    private final BroadcastReceiver phoneScreen = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { checkPhone(); }
    };

    /**
     * 폰 화면이 켜져 있고 잠기지 않았나를 보고, 바뀌었으면 놓거나 다시 쥔다 ({@link HoldRule}). 켜진 채 잠기는 것(잠금 모드)에는 방송이
     * 없어 붙어 있는 동안 1초마다도 본다
     */
    private void checkPhone() {
        boolean on = power.isInteractive(), locked = keyguard.isKeyguardLocked();
        if (!rule.phone(on, locked)) return;
        if (rule.wanted() != 0 && client.connected()) Log.i(TAG, "폰 화면 " + (!on ? "꺼짐: 놓음" : locked ? "잠김: 놓음" : "켜져 있고 풀림: 다시 쥠"));
        client.want(rule.kinds());
        relayChanged(io.github.gjaku1031.pocketop.input.InputCapture.Chord.NONE);
    }

    /**
     * 폰에 글이나 비밀번호를 받는 창이 떴다·닫혔다 ({@link HoldRule#typing}, 메인 스레드). 그런 창을 띄우는 쪽은 어느 화면에서든 뜨기 전에 부른다.
     * 화면이 내려갈 때 스스로 닫지 않는 창이면 {@link #typing(View)} 를 쓴다.
     *
     * @param up  창이 떴으면 참, 닫혔으면 거짓
     * @param who 부른 쪽. 닫을 때도 같은 것
     */
    public void typing(Object who, boolean up) {
        // 놓기 전에: 이 길로 눌러 둔 것의 뗌이 모니터 앱에 닿게
        if (up) client.lift(InputWire.KEYBOARD | InputWire.MOUSE);
        if (!rule.typing(who, up)) return;
        client.want(rule.kinds());
        relayChanged(io.github.gjaku1031.pocketop.input.InputCapture.Chord.NONE);
    }

    /**
     * 글 칸 하나가 키보드를 받는 동안 ({@link FieldHold}). 칸의 창을 띄우기 바로 전에 한 번 부른다
     *
     * @param field 키보드를 받을 글 칸 (그 칸이 창을 닫거나 화면에서 떨어지면 닫힌 것으로 친다)
     */
    public void typing(View field) { FieldHold.watch(field, up -> typing(field, up)); }

    private final Runnable wirelessWatch = this::wirelessChanged;

    private void wirelessChanged() {
        failed(null);   // 앞의 까닭은 바뀌기 전의 것이다
        if (on() && WirelessDebugging.known(app) != Known.OFF) main.postDelayed(() -> launch("무선 디버깅 켜짐", true), WIRELESS_MS);
    }

    /**
     * 셸에 다시 붙을 수 있게 됐다 (Wi-Fi 가 늦게 붙음, 메인 스레드): 켜 두었는데 상주에 붙어 있지 않으면 띄운다.
     *
     * @param why 로그에 적는 계기
     */
    public void shellBack(String why) { if (!residentAnswers()) launch(why, true); }

    /** 설정 '다른 앱을 열어도 모니터로' 가 바뀌었다 (명령·디버그, 메인 스레드). 켜면 상주를 띄워 붙고, 끄면 내린다 */
    public void switched() {
        tell();
        if (on()) {
            retryMs = RETRY_MS;
            connect();   // 이미 떠 있으면 바로 붙는다
            launch("켬", true);
            return;
        }
        failed(null);
        // 표시가 없으면 띄운 적이 없거나 이미 내렸다 (stopRelay)
        if (launched()) stopRelay("끔", false);
    }

    /**
     * 설정 '무선 디버깅 쓰기' 가 바뀌었다 (메인 스레드). 끄면 상주를 내린다: 셸 uid 라 두면 앱이 붙지 않아도 계속 돈다.
     * 켜면 다시 띄운다
     */
    public void useChanged() {
        if (!on()) return;
        tell();
        failed(null);
        if (PocketopSettings.wirelessUse(app)) launch("무선 디버깅 쓰기", true);
        else stopRelay("무선 디버깅 쓰지 않음", true);
    }

    /**
     * Pocketop 종료 (종료 타일, 메인 스레드): 상주를 끝내고 더는 띄우지 않는다. 끝내라는 말은 입력 문으로 간다: 셸이 없어도 된다.
     * 붙어 있지 않으면 내릴 상주도 없다고 본다 (떠 있더라도 앱이 없으면 장치를 쥐지 않는다)
     */
    public void stopForQuit() {
        quitting = true;
        main.removeCallbacks(retry);
        if (client.connected()) client.quit();
    }

    // ================= 받는 쪽 =================
    /**
     * 받는 쪽을 붙인다 (있던 것은 바꾼다: 새 Activity 가 옛것보다 먼저 붙는다). 지금 상태를 한 번 알린다
     *
     * @param r 받는 쪽 (모니터 화면의 Activity)
     */
    public void attach(Receiver r) {
        receiver = r;
        relayChanged(io.github.gjaku1031.pocketop.input.InputCapture.Chord.NONE);
    }

    /**
     * 받는 쪽을 뗀다. 지금 받는 쪽일 때만이다: 쥐던 것을 놓는다
     *
     * @param r 떼는 받는 쪽 (지금 붙은 것이 아니면 아무것도 하지 않는다)
     */
    public void detach(Receiver r) {
        if (receiver != r) return;
        want(r, 0);
        receiver = null;
    }

    /**
     * 그 종류를 쥐어 달라 (0 = 모두 놓아라, {@link InputClient#want}). 지금 받는 쪽의 말만 듣는다: 사라지는 Activity 가 새 것의 말을
     * 덮지 못한다. 꺼 두었으면 적어만 둔다
     *
     * @param from  말하는 받는 쪽
     * @param kinds {@link InputWire#KEYBOARD}·{@link InputWire#MOUSE}·{@link InputWire#WATCH_KEYBOARD} 비트, 0 = 모두 놓아라
     */
    public void want(Receiver from, int kinds) {
        if (from != receiver) return;
        rule.wanted(kinds);
        client.want(rule.kinds());
        tell();
        // 쥘 것이 생겼는데 연결이 없다: 바로 붙어 본다. 못 붙으면 그때 상주를 띄운다 ({@link #drop})
        if (kinds != 0 && link == null) connect();
    }

    /**
     * 이 길로 눌러 둔 그 종류의 키·버튼을 지금 뗀다 ({@link InputClient#lift}). 받는 쪽이 잡기를 끄기 전에 부른다
     *
     * @param from  말하는 받는 쪽 (지금 붙은 것이 아니면 무시한다)
     * @param kinds 뗄 종류 ({@link InputWire#KEYBOARD}·{@link InputWire#MOUSE} 비트)
     */
    public void lift(Receiver from, int kinds) { if (from == receiver) client.lift(kinds); }

    /** 키보드 배열이 바뀌었을 수 있다 (안드로이드 설정에서 배열을 고름): 다음 누름부터 다시 묻는다 */
    public void layoutChanged() { keyboard.layoutChanged(); }

    private void relayChanged(io.github.gjaku1031.pocketop.input.InputCapture.Chord chord) {
        Receiver r = receiver;
        if (r != null) {
            chording = chord != io.github.gjaku1031.pocketop.input.InputCapture.Chord.NONE;
            try {
                r.relay(client.seesKeyboard(), client.holdsKeyboard(), client.holdsMouse(), chord);
            } finally {
                chording = false;
            }
        }
        tell();
    }

    // ================= 어디로 가는지 알리기 =================
    /**
     * 알림 글({@link #notice})이나 되지 않는 까닭({@link #failure})이 바뀌면 r 을 부른다 (메인 스레드)
     *
     * @param r 바뀔 때 부를 것 ({@link #unwatchNotice} 로 뗀다)
     */
    public void watchNotice(Runnable r) { noticeWatchers.add(r); }

    /**
     * {@link #watchNotice} 로 붙인 것을 뗀다.
     *
     * @param r 붙일 때 준 것
     */
    public void unwatchNotice(Runnable r) { noticeWatchers.remove(r); }

    /**
     * 키보드와 마우스가 어디로 가는지 한 줄. 말할 것이 없으면(길을 꺼 두었다, 모니터 화면이 없다) null
     *
     * @return 사용자에게 보일 한 줄, 또는 null
     */
    public String notice() {
        switch (where) {
            case MONITOR: return Texts.get(R.string.input_to_monitor);
            case MOUSE_ONLY: return Texts.get(R.string.input_mouse_to_monitor);
            case KEYBOARD_ONLY: return Texts.get(R.string.input_keyboard_to_monitor);
            case PHONE: return Texts.get(R.string.input_to_phone);
            case LOCKED: return Texts.get(R.string.input_locked);
            case TYPING: return Texts.get(R.string.input_typing);
            case FOREGROUND: return Texts.get(R.string.input_to_foreground);
            default: return null;
        }
    }

    /**
     * 이 길을 켜 두었고 모니터 화면이 떠 있는가: 폰에서 다른 앱을 써도 모니터에서 일을 이어 간다. 바뀌면 {@link #watchNotice} 로 알린다
     *
     * @return 그러면 참 (상주에 붙지 못했어도 참이다: 까닭은 {@link #failure})
     */
    public boolean alongside() { return where != HoldRule.Where.NONE; }

    /** 가는 곳이 바뀌었으면 알림 글을 고치고, 사용자가 바로 알아야 할 바뀜이면 짧은 토스트도 ({@link HoldRule#toast}) */
    private void tell() {
        HoldRule.Where now = rule.where(ready() && !quitting, client.connected()), was = where;
        if (now == was) return;
        where = now;
        if (HoldRule.toast(was, now, chording)) Toast.makeText(app, notice(), Toast.LENGTH_SHORT).show();
        for (Runnable r : noticeWatchers) r.run();
    }

    // ================= 상주 띄우기 =================
    /** 켜 두었으면 상주가 떠 있게 하고 붙는다. force 가 아니면 {@value #LAUNCH_GAP_MS}ms 에 한 번까지. 결과는 로그와 status 로 */
    private void launch(String why, boolean force) {
        if (!ready() || quitting) return;
        long now = SystemClock.uptimeMillis();
        if (!force && now - lastLaunchMs < LAUNCH_GAP_MS) return;
        lastLaunchMs = now;
        String apk = apk();
        int uid = android.os.Process.myUid();
        worker.execute(() -> {
            if (!on() || quitting) return;   // 줄 서 있는 사이 껐다
            markLaunched();
            PhoneCommand.Result done = PhoneCommand.run(app, InputShell.launch(apk, app.getPackageName(), uid), SHELL_MS);
            // 셸로 띄웠다: 인자가 달라 새것이 앞 판 상주를 내렸다. 앞 판 토큰은 쓸 일이 없다
            if (done.ran()) prefs.edit().remove(LEGACY_TOKEN).apply();
            // 스스로 끈 동안이면 켜서 다시 띄운다. 이미 떠 있는 상주에 붙으면 그쪽이 다시 보고 켜지 않는다
            else io.github.gjaku1031.pocketop.pacesetter.WirelessAutoOff.of(app).needShell("입력 상주 · " + why);
            String died = done.ran() ? io.github.gjaku1031.pocketop.door.EarlyExit.of(done.out()) : null;
            if (died != null) Log.w(TAG, why + ": 입력 상주를 " + died);
            String line = why + " → " + statusLine(done);
            String unable = !done.ran() ? done.why() : InputShell.running(done.out()) ? null : Texts.get(R.string.shell_input_not_started);
            main.post(() -> {
                // 못 띄우는 동안 같은 줄이 쌓이지 않게: 바뀔 때만 남긴다
                if (!line.equals(lastLaunch)) Log.i(TAG, "입력 상주 확인: " + line);
                lastLaunch = line;
                if (on()) failed(client.connected() ? null : unable);
                connect();
            });
        });
    }

    /** 상주를 끝내고 연결을 버린다. 끝내라는 말은 입력 문으로, 셸의 내리기는 남은 것이 있을 때를 위해 한 번 더 */
    private void stopRelay(String why, boolean cleanUp) {
        main.removeCallbacks(retry);
        InputLink l = link;
        if (client.connected()) {
            client.quit();
            // 그 말이 나갈 틈을 준 뒤에 끊는다. 상주가 먼저 끊으면 그때 버린다
            main.postDelayed(() -> { if (link == l) drop(why, null); }, QUIT_GRACE_MS);
        } else if (l != null) drop(why, null);
        String apk = apk();
        worker.execute(() -> {
            String stop = InputShell.stop(apk);
            PhoneCommand.Result done = cleanUp ? PhoneCommand.cleanUp(app, stop, SHELL_MS) : PhoneCommand.run(app, stop, SHELL_MS);
            Log.i(TAG, why + ": 입력 상주 내리기 → " + statusLine(done));
            // 내렸다: 표시를 잊어 다음 시작 때 또 내리지 않는다. 못 내렸으면(무선 디버깅 꺼짐) 남겨 다음 시작 때 다시 해 본다
            if (!on() && done.ran() && InputShell.statusLine(done.out()) != null) forgetLaunched();
        });
    }

    private static String statusLine(PhoneCommand.Result r) {
        if (!r.ran()) return "실패: 셸을 돌리지 못함 (" + r.why() + ")";
        String line = InputShell.statusLine(r.out());
        return line != null ? line : "실패: 상태 줄이 없음 (app_process 가 뜨지 못했을 수 있다)";
    }

    // ================= 연결 =================
    private void connect() {
        main.removeCallbacks(retry);
        // 무선 디버깅을 쓰지 않기로 했거나 페어링한 적이 없으면 상주가 없다: 붙어 보지 않는다. 쓰거나 페어링하면 띄운 뒤 붙는다 (useChanged, onPaired)
        if (!ready() || quitting || link != null) return;
        link = new InputLink(() -> DoorAuth.readPort(InputDoor.PORT_FILE), io.github.gjaku1031.pocketop.door.DoorKeys.appSide(signer, InputDoor.PORT_FILE), main::post, events, ShellInput::raiseReader);
        link.start();
    }

    /** 읽기 스레드: 입력이 다른 일에 밀리지 않게 화면 그리기와 같은 우선순위로 */
    private static void raiseReader() {
        try {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DISPLAY);
        } catch (RuntimeException e) {
            Log.w(TAG, "입력 읽기 스레드의 우선순위를 올리지 못함", e);
        }
    }

    private final InputLink.Events events = new InputLink.Events() {
        @Override public void attached(InputLink l) {
            if (l != link) return;
            retryMs = RETRY_MS;
            Log.i(TAG, "입력 상주에 붙음");
            failed(null);
            client.attached();
            main.removeCallbacks(alive);
            main.postDelayed(alive, ALIVE_MS);
        }

        @Override public void bytes(InputLink l, byte[] b, int n, long rxNs) {
            if (l != link) return;
            int before = tally.rxKeyDown + tally.rxKeyUp + tally.rxRel;
            if (!client.bytes(b, n, rxNs)) {
                drop("상주가 보낸 것의 형식이 어긋남", null);
                return;
            }
            if (client.state() == InputWire.HOLDING && tally.rxKeyDown + tally.rxKeyUp + tally.rxRel != before) keepScreen();
        }

        @Override public void drained(InputLink l) { if (l == link) client.flush(); }

        @Override public void closed(InputLink l, String why, Exception cause) { if (l == link) drop(why, cause); }
    };

    private void send(byte[] bytes) {
        InputLink l = link;
        if (l != null) l.send(bytes);
    }

    /** 연결을 버린다 (끊겼거나 내가 끊는다): 눌러 둔 것을 떼고, 켜 두었으면 조금 뒤 다시 붙는다. 입력은 안드로이드가 주는 길로 돌아간다 */
    private void drop(String why, Exception cause) {
        InputLink l = link;
        link = null;
        if (l != null) l.close();
        main.removeCallbacks(alive);
        boolean was = client.connected();
        client.detached();
        // 못 붙는 동안 같은 줄이 쌓이지 않게: 붙어 있다 끊겼거나 까닭이 바뀔 때만 남긴다
        if (was || !why.equals(lastClosed)) Log.w(TAG, (was ? "입력 상주와 끊김: " : "입력 상주에 붙지 못함: ") + why, cause);
        lastClosed = why;
        if (!on() || quitting) return;
        // 상주가 죽었을 수 있다: 붙어 있다 끊겼거나 쥘 것이 있으면 띄워 본다 (띄운 뒤 붙는다)
        if (was || rule.wanted() != 0) launch(was ? "연결이 끊김" : "쥘 것이 있는데 붙지 못함", false);
        main.postDelayed(retry, retryMs);
        retryMs = Math.min(RETRY_MAX_MS, retryMs * 2);
    }

    private void aliveTick() {
        if (link == null) return;
        client.alive();
        checkPhone();
        main.postDelayed(alive, ALIVE_MS);
    }

    private void repeatTick() { keyboard.repeat(SystemClock.uptimeMillis()); }

    /**
     * 화면이 꺼져 잠기지 않게: 독점한 장치의 입력은 안드로이드가 보지 못해, 다른 앱이 앞인 채 모니터에서만 일하면
     * 폰은 아무도 쓰지 않는 줄 안다. 이 길로 입력이 오는 동안만 짧은 시한으로 켜 둔다. 놓일 때 안드로이드의 화면 시한이 새로 선다
     */
    private void keepScreen() {
        long now = SystemClock.uptimeMillis();
        if (now - lastWakeMs < WAKE_EVERY_MS) return;
        lastWakeMs = now;
        screen.acquire(WAKE_HOLD_MS);
    }

    // ================= 키 =================
    private void key(KeyStroke s) {
        if (PhoneKeys.phone(s.code())) {
            phoneKey(s);
            return;
        }
        Receiver r = receiver;
        if ((r == null || !r.key(s)) && s.down() && s.repeat() == 0) tally.noRoute++;
    }

    /** 누르고 있는 미디어 키의 누른 때 (F-151) */
    private final DownTimes downTimes = new DownTimes();

    /** 폰의 키를 돌려준다 ({@link PhoneKeys}): 볼륨과 미디어는 여기서, 나머지는 상주가 안드로이드에 넣는다 */
    private void phoneKey(KeyStroke s) {
        boolean first = s.down() && s.repeat() == 0;
        if (PhoneKeys.returned(s.code())) {
            boolean sent = client.phoneKey(s.code(), s.down(), s.repeat());
            if (first) { if (sent) tally.toPhone++; else tally.noRoute++; }
            return;
        }
        if (first) tally.toPhone++;
        if (PhoneKeys.media(s.code())) {
            audio.dispatchMediaKeyEvent(new KeyEvent(downTimes.of(s.code(), s.down(), s.repeat(), s.eventTime()), s.eventTime(), s.action(), s.code(), s.repeat()));
            return;
        }
        // 볼륨: 누르고 있으면 계속, 음소거는 첫 누름에만
        boolean mute = s.code() == KeyEvent.KEYCODE_VOLUME_MUTE;
        if (!s.down() || mute && !first) return;
        int direction = mute ? AudioManager.ADJUST_TOGGLE_MUTE
                : s.code() == KeyEvent.KEYCODE_VOLUME_UP ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER;
        try {
            audio.adjustSuggestedStreamVolume(direction, AudioManager.USE_DEFAULT_STREAM_TYPE, AudioManager.FLAG_SHOW_UI);
        } catch (SecurityException e) {
            Log.w(TAG, "볼륨을 바꾸지 못함 (방해 금지 중일 수 있다)", e);
        }
    }

    // ================= 디버그 명령 =================
    /**
     * 디버그 {@code debug shellinput on|off|status|stats|stats reset} (메인 스레드). 답 한 줄
     *
     * @param rest {@code shellinput} 뒤의 글 (on·off·status·stats·stats reset)
     * @return 답 한 줄 (모르는 말이면 쓰는 법)
     */
    public String debug(String rest) {
        String[] a = rest.trim().split("\\s+");
        switch (a[0]) {
            case "on":
                choose("on");
                return "켬: 입력 상주를 띄우는 중 (몇 초 뒤 shellinput status)";
            case "off":
                choose("off");
                return "끔: 입력 상주를 내림 (입력은 안드로이드가 주는 길로)";
            case "status":
                return status();
            case "stats":
                if (a.length > 1 && a[1].equals("reset")) {
                    if (!client.connected()) {
                        tally.reset();
                        return "지움";
                    }
                    // 상주는 수를 지우지 않는다: 지금 값을 받아 그것부터 다시 센다
                    client.askCounts(tally::reset);
                    return "상주의 수를 받은 뒤 지움";
                }
                if (!client.connected()) return tally.text();
                client.askCounts(() -> Log.i(TAG, "shellinput stats → " + tally.text()));
                return "상주에 물음: 답은 logcat " + TAG + " 의 'shellinput stats →' 줄";
            default:
                return "쓰는 법: shellinput on|off|status|stats [reset]";
        }
    }

    /** 명령 {@code settings set} 과 같은 값, 같은 길 ({@link #switched}) */
    private void choose(String value) {
        new PocketopSettings(app).setString(PocketopSettings.SHELL_INPUT, value);
        SettingEffects.of(app).changed(PocketopSettings.SHELL_INPUT);
    }

    private String status() {
        String relay;
        if (!client.connected()) relay = "연결 없음 (" + lastClosed + ")";
        else {
            int s = client.state();
            relay = "붙음, 상주는 " + (s == InputWire.HOLDING ? "쥠" : s == InputWire.WATCHING ? "지켜봄" : "쉼")
                    + (client.seesKeyboard() ? " · 키보드를 봄" : "") + (client.holdsKeyboard() ? " · 키보드를 쥠" : "");
        }
        return (on() ? "켬" : "끔") + " | " + relay + " | 바란 종류 " + kinds(rule.wanted()) + " | 지금 " + where + " | 받는 쪽 " + (receiver != null ? "있음" : "없음")
                + " | 마지막 띄우기: " + lastLaunch;
    }

    private static String kinds(int k) {
        if (k == 0) return "없음";
        return ((k & InputWire.KEYBOARD) != 0 ? "키보드 " : "") + ((k & InputWire.WATCH_KEYBOARD) != 0 ? "키보드는지켜보기만 " : "") + ((k & InputWire.MOUSE) != 0 ? "마우스" : "");
    }
}
