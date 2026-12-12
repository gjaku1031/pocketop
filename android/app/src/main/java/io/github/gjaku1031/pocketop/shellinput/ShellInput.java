package io.github.gjaku1031.pocketop.shellinput;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.ContentObserver;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;
import android.view.KeyEvent;
import android.view.ViewConfiguration;

import io.github.gjaku1031.pocketop.capability.Api;
import io.github.gjaku1031.pocketop.connectrace.DoorAuth;
import io.github.gjaku1031.pocketop.input.KeyLocations;
import io.github.gjaku1031.pocketop.input.KeyStroke;
import io.github.gjaku1031.pocketop.pacesetter.PhoneCommand;
import io.github.gjaku1031.pocketop.pacesetter.WirelessDebugging;
import io.github.gjaku1031.pocketop.settings.DeckSettings;
import io.github.gjaku1031.pocketop.text.NotShown;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 입력을 셸에서 읽는 길의 앱 쪽 주인 (ADR-0037): 셸 uid 의 입력 상주({@link ShellInputMain})를 앱의 셸 권한으로 띄우고
 * ({@link PhoneCommand}, ADR-0025), 입력 문에 붙어 ({@link InputLink}) 받은 키와 마우스를 받는 쪽({@link Receiver})에 넘긴다.
 * 판단은 {@link InputClient} 가 하고 여기는 안드로이드 쪽 일만 한다: 시계, 저장, 볼륨, 화면 켜 두기.
 * <p>
 * <b>기본은 끔이다.</b> 설정 화면에 내놓지 않고 디버그 명령 {@code gui "shellinput on|off|status|stats|stats reset"} 으로만 켠다
 * (docs/DEBUGGING.md). 꺼 두었거나 상주에 붙지 못하면 아무 일도 하지 않는다: 입력은 지금처럼 안드로이드가 주는 길로 온다.
 * <p>
 * 켜 둔 동안 상주가 떠 있게 한다: Pocketop 시작, 무선 디버깅이 켜질 때, 쥘 것이 있는데 붙지 못할 때 (셸은 {@value #LAUNCH_GAP_MS}ms 에
 * 한 번까지). 붙어 있는 동안 메인 스레드의 시계가 1초마다 살아 있다고 말한다: 메인이 멈추면 그 말도 멈춰 상주가 장치를 놓는다.
 * 끊기면 눌러 둔 것을 떼고 조금씩 간격을 늘리며 다시 붙는다. 연결마다 새 {@link InputLink} 다: 옛 연결의 늦은 일은 버린다.
 * <p>
 * <b>친 키·토큰·키의 수는 평소 로그에 남기지 않는다.</b> 수는 디버그 명령의 답으로만 낸다 ({@link InputTally}).
 * 프로세스에 하나 ({@link #of}), 메인 스레드 전용. 셸 일만 뒷 스레드 하나에서 줄 서서 돈다.
 */
@NotShown("로그와 디버그 인텐트의 답")
public final class ShellInput {
    /** 상주의 태그와 같다: 앱 쪽과 셸 쪽의 줄을 한 번에 본다 */
    public static final String TAG = InputRelay.TAG;
    /** 이 기기의 것: 켬 여부와 입력 문의 토큰 */
    static final String PREFS = "deck-shell-input";
    private static final String ON = "on", TOKEN = "token";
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
        /** 키 하나. 받는 쪽이 다 보냈으면 true. false 면 안드로이드의 몫이다 (볼륨은 여기서 하고 나머지는 버린다) */
        boolean key(KeyStroke s);
        /** 이동과 그때의 버튼 상태 ({@link ShellMouse.Out#move}). 받지 않았으면(마우스 잡기가 꺼져 있다) false */
        boolean move(long eventNs, long oldestNs, int samples, float dx, float dy, int buttons);
        boolean wheel(float vertical, float horizontal);
        /**
         * 상주가 알린 것이 바뀌었다 ({@link InputClient#seesKeyboard}·{@link InputClient#holdsKeyboard}, 사용자가 누른 단축키).
         * 붙을 때({@link #attach}) 한 번, 그 뒤로는 바뀔 때마다
         */
        void relay(boolean seesKeyboard, boolean holdsKeyboard, InputClient.Chord chord);
    }

    @android.annotation.SuppressLint("StaticFieldLeak")   // 쥐고 있는 것은 앱 Context 다
    private static ShellInput instance;

    public static synchronized ShellInput of(Context c) {
        if (instance == null) instance = new ShellInput(c);
        return instance;
    }

    private final Context app;
    private final SharedPreferences prefs;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> new Thread(r, "deck-shell-input"));
    private final InputTally tally = new InputTally();
    private final ShellKeyboard keyboard;
    private final InputClient client;
    private final AudioManager audio;
    private final PowerManager.WakeLock screen;
    private final Runnable repeat = this::repeatTick, alive = this::aliveTick, retry = this::connect;
    /** 지금의 연결 (붙는 중이거나 붙었다). 없으면 null */
    private InputLink link;
    private Receiver receiver;
    /** 받는 쪽이 바란 종류 ({@link InputWire#HOLD} 의 비트) */
    private int wanted;
    private boolean started;
    /** Pocketop 종료 ({@link #stopForQuit}): 이 뒤로는 띄우지도 붙지도 않는다. 아무 스레드에서 읽는다 */
    private volatile boolean quitting;
    private long retryMs = RETRY_MS, lastLaunchMs = -LAUNCH_GAP_MS, lastWakeMs = -WAKE_EVERY_MS;
    private String lastClosed = "붙은 적 없음", lastLaunch = "띄운 적 없음";

    @SuppressWarnings("deprecation")   // 화면을 켜 두는 wake lock: 다른 앱이 앞일 때는 창의 깃발(FLAG_KEEP_SCREEN_ON)로 할 수 없다
    private ShellInput(Context c) {
        app = c.getApplicationContext();
        prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        audio = app.getSystemService(AudioManager.class);
        // ACQUIRE_CAUSES_WAKEUP 은 쓰지 않는다: 전원 버튼으로 끈 화면은 다시 켜지 않는다. 세지 않는 잠금이라 다시 걸면 시한만 새로 선다
        screen = app.getSystemService(PowerManager.class).newWakeLock(PowerManager.SCREEN_DIM_WAKE_LOCK | PowerManager.ON_AFTER_RELEASE, "deck:shell-input");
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

    /** 켜 두었나 (기본 끔) */
    public boolean on() { return prefs.getBoolean(ON, false); }

    /**
     * 입력 문의 토큰. 없으면 만든다. 상주는 시작 인자로 받는다: 토큰이 바뀌면 인자가 달라져 다음에 띄울 때 새 상주가 옛것을 갈아 치운다.
     * 클립보드 문의 것과 따로다. 아무 스레드에서
     */
    private synchronized String token() {
        String t = prefs.getString(TOKEN, null);
        if (t == null) {
            t = DoorAuth.newToken();
            prefs.edit().putString(TOKEN, t).apply();
        }
        return t;
    }

    private String apk() { return app.getApplicationInfo().sourceDir; }

    // ================= 듣기 =================
    /** DeckService 가 시작할 때 (여러 번 불러도 한 번, 메인 스레드). 꺼 두었으면 무선 디버깅만 지켜본다 */
    public void start() {
        if (started) return;
        started = true;
        WirelessDebugging.watch(app, wirelessWatch);
        if (on()) main.postDelayed(() -> launch("Pocketop 시작", false), START_MS);
    }

    private final ContentObserver wirelessWatch = new ContentObserver(main) {
        @Override public void onChange(boolean self) {
            if (on() && WirelessDebugging.on(app)) main.postDelayed(() -> launch("무선 디버깅 켜짐", true), WIRELESS_MS);
        }
    };

    /**
     * 설정 '무선 디버깅 쓰기' 가 바뀌었다 (메인 스레드). 끄면 상주를 내린다: 셸 uid 라 두면 앱이 붙지 않아도 계속 돈다.
     * 켜면 다시 띄운다
     */
    public void useChanged() {
        if (!on()) return;
        if (DeckSettings.wirelessUse(app)) launch("무선 디버깅 쓰기", true);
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
    /** 받는 쪽을 붙인다 (있던 것은 바꾼다: 새 Activity 가 옛것보다 먼저 붙는다). 지금 상태를 한 번 알린다 */
    public void attach(Receiver r) {
        receiver = r;
        relayChanged(InputClient.Chord.NONE);
    }

    /** 받는 쪽을 뗀다. 지금 받는 쪽일 때만이다: 쥐던 것을 놓는다 */
    public void detach(Receiver r) {
        if (receiver != r) return;
        want(r, 0);
        receiver = null;
    }

    /**
     * 그 종류를 쥐어 달라 (0 = 모두 놓아라, {@link InputClient#want}). 지금 받는 쪽의 말만 듣는다: 사라지는 Activity 가 새 것의 말을
     * 덮지 못한다. 꺼 두었으면 적어만 둔다
     */
    public void want(Receiver from, int kinds) {
        if (from != receiver) return;
        wanted = kinds;
        client.want(kinds);
        // 쥘 것이 생겼는데 연결이 없다: 바로 붙어 본다. 못 붙으면 그때 상주를 띄운다 ({@link #drop})
        if (kinds != 0 && link == null) connect();
    }

    /** 이 길로 눌러 둔 그 종류의 키·버튼을 지금 뗀다 ({@link InputClient#lift}). 받는 쪽이 잡기를 끄기 전에 부른다 */
    public void lift(Receiver from, int kinds) { if (from == receiver) client.lift(kinds); }

    /** 키보드 배열이 바뀌었을 수 있다 (안드로이드 설정에서 배열을 고름): 다음 누름부터 다시 묻는다 */
    public void layoutChanged() { keyboard.layoutChanged(); }

    private void relayChanged(InputClient.Chord chord) {
        Receiver r = receiver;
        if (r != null) r.relay(client.seesKeyboard(), client.holdsKeyboard(), chord);
    }

    // ================= 상주 띄우기 =================
    /** 켜 두었으면 상주가 떠 있게 하고 붙는다. force 가 아니면 {@value #LAUNCH_GAP_MS}ms 에 한 번까지. 결과는 로그와 status 로 */
    private void launch(String why, boolean force) {
        if (!on() || quitting) return;
        long now = SystemClock.uptimeMillis();
        if (!force && now - lastLaunchMs < LAUNCH_GAP_MS) return;
        lastLaunchMs = now;
        String apk = apk();
        int uid = android.os.Process.myUid();
        worker.execute(() -> {
            if (!on() || quitting) return;   // 줄 서 있는 사이 껐다
            String line = why + " → " + statusLine(PhoneCommand.run(app, InputShell.launch(apk, token(), uid), SHELL_MS));
            main.post(() -> {
                // 못 띄우는 동안 같은 줄이 쌓이지 않게: 바뀔 때만 남긴다
                if (!line.equals(lastLaunch)) Log.i(TAG, "입력 상주 확인: " + line);
                lastLaunch = line;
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
            Log.i(TAG, why + ": 입력 상주 내리기 → " + statusLine(cleanUp ? PhoneCommand.cleanUp(app, stop, SHELL_MS) : PhoneCommand.run(app, stop, SHELL_MS)));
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
        if (!on() || quitting || link != null) return;
        link = new InputLink(() -> DoorAuth.readPort(InputDoor.PORT_FILE), token(), main::post, events, ShellInput::raiseReader);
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
        if (was || wanted != 0) launch(was ? "연결이 끊김" : "쥘 것이 있는데 붙지 못함", false);
        main.postDelayed(retry, retryMs);
        retryMs = Math.min(RETRY_MAX_MS, retryMs * 2);
    }

    private void aliveTick() {
        if (link == null) return;
        client.alive();
        main.postDelayed(alive, ALIVE_MS);
    }

    private void repeatTick() { keyboard.repeat(SystemClock.uptimeMillis()); }

    /**
     * 화면이 꺼져 잠기지 않게 (#89 리뷰 권고): 독점한 장치의 입력은 안드로이드가 보지 못해, 다른 앱이 앞인 채 모니터에서만 일하면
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
        Receiver r = receiver;
        if (r == null || !r.key(s)) phoneKey(s);
    }

    /**
     * 모니터 앱으로 가지 않은 키: 안드로이드가 스스로 하던 일 가운데 볼륨만 대신 한다 (누르고 있으면 계속, 음소거는 첫 누름에만).
     * 전원·홈 같은 나머지는 넘길 길이 없어 버리고 센다. 미디어 키는 따로 하지 않는다
     */
    private void phoneKey(KeyStroke s) {
        boolean first = s.down() && s.repeat() == 0;
        int direction;
        switch (s.code()) {
            case KeyEvent.KEYCODE_VOLUME_UP: direction = AudioManager.ADJUST_RAISE; break;
            case KeyEvent.KEYCODE_VOLUME_DOWN: direction = AudioManager.ADJUST_LOWER; break;
            case KeyEvent.KEYCODE_VOLUME_MUTE: direction = AudioManager.ADJUST_TOGGLE_MUTE; break;
            default:
                if (first) tally.noRoute++;
                return;
        }
        if (first) tally.toPhone++;
        if (!s.down() || (!first && direction == AudioManager.ADJUST_TOGGLE_MUTE)) return;
        try {
            audio.adjustSuggestedStreamVolume(direction, AudioManager.USE_DEFAULT_STREAM_TYPE, AudioManager.FLAG_SHOW_UI);
        } catch (SecurityException e) {
            Log.w(TAG, "볼륨을 바꾸지 못함 (방해 금지 중일 수 있다)", e);
        }
    }

    // ================= 디버그 명령 =================
    /** 디버그 {@code gui "shellinput on|off|status|stats|stats reset"} (메인 스레드). 답 한 줄 */
    public String debug(String rest) {
        String[] a = rest.trim().split("\\s+");
        switch (a[0]) {
            case "on":
                prefs.edit().putBoolean(ON, true).apply();
                retryMs = RETRY_MS;
                connect();   // 이미 떠 있으면 바로 붙는다
                launch("디버그 on", true);
                return "켬: 입력 상주를 띄우는 중 (몇 초 뒤 shellinput status)";
            case "off":
                prefs.edit().putBoolean(ON, false).apply();
                stopRelay("디버그 off", false);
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

    private String status() {
        String relay;
        if (!client.connected()) relay = "연결 없음 (" + lastClosed + ")";
        else {
            int s = client.state();
            relay = "붙음, 상주는 " + (s == InputWire.HOLDING ? "쥠" : s == InputWire.WATCHING ? "지켜봄" : "쉼")
                    + (client.seesKeyboard() ? " · 키보드를 봄" : "") + (client.holdsKeyboard() ? " · 키보드를 쥠" : "");
        }
        return (on() ? "켬" : "끔") + " | " + relay + " | 바란 종류 " + kinds(wanted) + " | 받는 쪽 " + (receiver != null ? "있음" : "없음")
                + " | 마지막 띄우기: " + lastLaunch;
    }

    private static String kinds(int k) {
        if (k == 0) return "없음";
        return ((k & InputWire.KEYBOARD) != 0 ? "키보드 " : "") + ((k & InputWire.WATCH_KEYBOARD) != 0 ? "키보드는지켜보기만 " : "") + ((k & InputWire.MOUSE) != 0 ? "마우스" : "");
    }
}
