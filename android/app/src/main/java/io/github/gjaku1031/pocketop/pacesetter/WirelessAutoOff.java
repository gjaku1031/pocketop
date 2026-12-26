package io.github.gjaku1031.pocketop.pacesetter;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.shellworker.ShellWorker;
import io.github.gjaku1031.pocketop.shellworker.WorkerRequest;
import io.github.gjaku1031.pocketop.shellworker.WorkerVerb;
import io.github.gjaku1031.pocketop.text.NotShown;
import io.github.gjaku1031.pocketop.text.Texts;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 셸 상주가 다 살아 있으면 무선 디버깅을 스스로 끈다 (door-narrow 3, PRD 결정 131, ADR-0073 결정 9 개정).
 * 무선 디버깅이 켜져 있으면 같은 망에 adb 문이 열리고 게스트의 adb 키로 셸 전부를 얻을 수 있다. 상주가 떠 있으면 그 문이 필요 없다.
 * 늘 하는 동작이다: 화면에 스위치가 없고, 끄는 것은 명령 {@code pocketop settings set wirelessAutoOff off} 뿐이다
 * (adb 로 디버깅하는 개발자, 등급은 개발자 옵션. 설정 {@link PocketopSettings#WIRELESS_AUTO_OFF}, 기본 켬).
 * <ul>
 * <li>끄는 때 ({@link Trigger}): 일꾼 상주를 셸로 띄운 직후, Pocketop 이 시작하거나 모니터가 꽂혔을 때 지금 APK 의 일꾼 상주가 이미 떠 있으면,
 *     설정을 켰을 때, 상주를 다시 띄우려고 스스로 켠 뒤, 사람이 켠 뒤 {@value #HAND_MS}ms 가 지났을 때다. 계기가 겹치면 마지막 것 하나만 본다.</li>
 * <li>조건 ({@link #blocker}): 설정이 켜져 있고, 이 폰에서 끄면 상주가 죽는다는 표시가 없고, USB 디버깅이 <b>확실히</b> 켜져 있고(꺼져 있으면 adbd 가
 *     내려가 상주가 죽을 수 있다. 안드로이드 17 은 값을 가릴 수 있어, 모르면 끄지 않는다: ADR-0076), 무선 디버깅이 켜져 있고, 페어링 중이 아니고, 사람이 방금 켜지 않았고,
 *     쓰는 상주가 다 답하고({@link Host#residentMissing}: 띄우는 중이면 아직 답하지 않는다), 설정 권한이 있다.</li>
 * <li>끈 뒤 두 번 일꾼 상주에게 묻는다 ({@link WirelessOffCheck}). 듣는 것이 없으면 조금 뒤 한 번 더 물어, 그래도 없으면 이 폰에 표시({@value #KILLS})를 남기고
 *     무선 디버깅을 다시 켜고 상주를 다시 띄운다. 그 뒤로는 스스로 끄지 않는다. 머리줄에 알린다. 바쁨·횟수 넘김은 산 것으로 보고,
 *     물어보지 못했거나 답이 끊기면 다음 확인을 기다린다 (끝까지 모르면 표시 없이 되돌린다). 설정을 다시 켜면 표시를 지운다.</li>
 * <li>사람이 '무선 디버깅' 스위치를 끄거나 Pocketop 이 끝나면 확인도, 다시 띄우려던 것도 거둔다 ({@link #useChanged}, {@link #stopForQuit}): 그 뒤로는 앱이 켜지 않는다.</li>
 * <li>꺼진 동안 상주를 셸로 띄워야 하면({@link #needShell}: 상주가 죽음, 새 APK, 목표 주사율이 바뀜) {@value #VERIFY_MS}ms 뒤 상주를 다시 보고,
 *     하나라도 답하지 않으면 스스로 켠다. USB 디버깅이 꺼져 있거나 모르면 켜지 않는다: 켠 뒤 다시 끌 수 없어, 사람이 끈 것을 되돌리기만 한다. 켜지면 상주를 띄우는 길(무선 디버깅 켜짐을 듣는 쪽)이 돌고, {@value #RELAUNCH_MS}ms 뒤 다시 끌지 본다.
 *     설정 권한이 없으면 지금처럼 켜 달라고 알린다. 고리가 돌지 않게 스스로 켜는 사이를 잇달수록 늘린다 ({@link #gap}, {@link #streakNow}).</li>
 * <li>사람이 켠 것(개발자 옵션·가이드·'무선 디버깅' 스위치·페어링)은 {@value #HAND_MS}ms 동안 끄지 않는다. 앱이 켠 것과는 켜기 직전의 표시로 가른다.</li>
 * <li>스스로 끈 것은 폰을 다시 켠 뒤의 다시 켜기({@link WirelessReturn})에 표시를 남기지 않는다: 다음 부팅에 다시 켜지고, 상주를 띄운 뒤 다시 끈다.</li>
 * <li>계기마다 로그 한 줄: 끈 것, 끄지 않은 까닭 (설정이 꺼져 있어도).</li>
 * </ul>
 * 프로세스에 하나. 판단은 메인 스레드, 묻기는 뒷 스레드.
 */
@NotShown("로그")
public final class WirelessAutoOff {
    static final String TAG = MonitorPacesetter.TAG;
    /** 이 폰에서 무선 디버깅을 끄니 상주가 죽었다 (이 기기의 것: {@link MonitorPacesetter#PREFS}) */
    static final String KILLS = "wirelessOffKills";
    /**
     * 0.7.1 까지의 같은 표시. 답이 한 번 끊기거나 사람이 스위치를 끈 것만으로도 남았고 화면에는 푸는 길이 없었다: 읽지 않고 지운다.
     * 정말 죽는 폰이면 한 번 더 끄고 되돌린 뒤 새 표시가 남는다
     */
    private static final String WEAK_KILLS = "wirelessAutoOffKills";
    /** 상주를 띄운 뒤(또는 떠 있는 것을 본 뒤) 끄기까지, 설정을 켠 뒤 끄기까지 */
    static final long SETTLE_MS = 20_000, SWITCHED_MS = 3_000;
    /** 셸로 띄우지 못했다는 말을 듣고 상주를 다시 보기까지 (그사이 붙는 중인 것이 붙는다), 스스로 켠 뒤 다시 끌지 보기까지 */
    static final long VERIFY_MS = 8_000, RELAUNCH_MS = 45_000;
    /** 사람이 켠 뒤 끄지 않는 동안 */
    static final long HAND_MS = 10 * 60_000;
    /** 앱이 켠다고 표시한 뒤 이 안의 켜짐은 사람이 켠 것이 아니다 */
    static final long SELF_MS = 5_000;
    /** 스스로 켜는 사이의 처음 값과 끝 값, 이만큼 스스로 켜지 않았으면 잇단 횟수를 잊는다 */
    static final long GAP_MS = 60_000, GAP_MAX_MS = 60 * 60_000, STREAK_RESET_MS = 2 * 60 * 60_000;

    /** 끌지 보는 계기 */
    public enum Trigger {
        /** 일꾼 상주를 셸로 띄웠고 문이 답했다 */
        LAUNCHED("일꾼 상주를 셸로 띄움", SETTLE_MS),
        /** Pocketop 이 시작했고 지금 APK 의 일꾼 상주가 이미 떠 있다 (앱만 다시 떴다) */
        STARTED("Pocketop 시작 · 일꾼 상주가 이미 떠 있음", SETTLE_MS),
        /** 모니터가 꽂혔고 일꾼 상주가 떠 있다 */
        PLUGGED("모니터 꽂힘 · 일꾼 상주가 떠 있음", SETTLE_MS),
        /** 설정을 켰다 */
        SWITCHED("설정을 켬", SWITCHED_MS),
        /** 상주를 다시 띄우려고 스스로 켰다 */
        RELAUNCHED("상주를 다시 띄우려고 켬", RELAUNCH_MS),
        /** 사람이 켠 뒤 끄지 않는 동안이 지났다 */
        HAND_DONE("사람이 켠 뒤 " + HAND_MS / 60_000 + "분 지남", HAND_MS);

        /** 로그에 적는 글 */
        final String why;
        /** 계기에서 보기까지 (ms) */
        final long waitMs;

        Trigger(String why, long waitMs) { this.why = why; this.waitMs = waitMs; }
    }

    /**
     * 로그 한 줄.
     *
     * @param t  계기
     * @param no 끄지 않은 까닭, 껐으면 null
     * @return 로그에 적을 줄
     */
    static String line(Trigger t, String no) {
        return "무선 디버깅 스스로 끄기 (" + t.why + "): " + (no == null ? "끔. " + WirelessOffCheck.CHECK1_MS + "ms·" + WirelessOffCheck.CHECK2_MS + "ms 뒤 일꾼 상주를 본다" : "하지 않음 — " + no);
    }

    @android.annotation.SuppressLint("StaticFieldLeak")   // 쥐고 있는 것은 앱 Context 다
    private static WirelessAutoOff instance;

    /**
     * 프로세스에 하나인 것. 처음 부를 때 만든다.
     *
     * @param c 아무 Context
     * @return 늘 같은 것
     */
    public static synchronized WirelessAutoOff of(Context c) {
        if (instance == null) instance = new WirelessAutoOff(c.getApplicationContext());
        return instance;
    }

    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "pocketop-wireless-auto-off");
        t.setDaemon(true);
        return t;
    });
    // 아래는 모두 메인 스레드에서만
    /** 끈 뒤의 확인 */
    private final WirelessOffCheck check = new WirelessOffCheck(new WirelessOffCheck.Phone() {
        @Override public void ask(java.util.function.Consumer<WirelessOffCheck.Seen> then) {
            worker.execute(() -> {
                WirelessOffCheck.Seen s = WirelessOffCheck.seen(ShellWorker.of(app).call(WorkerRequest.of(WorkerVerb.WHO)));
                main.post(() -> then.accept(s));
            });
        }
        @Override public void later(long ms, Runnable r) { main.postDelayed(r, ms); }
        @Override public boolean mayTurnOn() { return WirelessAutoOff.mayTurnOn(PocketopSettings.wirelessUse(app), ending); }
        @Override public Known usb() { return WirelessAutoOff.this.usb(); }
        @Override public void restore(boolean kills) { undo(kills); }
        @Override public void log(String line) { Log.i(TAG, "무선 디버깅 스스로 끄기: " + line); }
    });
    /** Pocketop 종료가 시작됐다 ({@link #stopForQuit}): 이 뒤로는 끄지도 켜지도 않는다 */
    private boolean ending;
    /** 기다리는 계기. 겹치면 마지막 것 */
    private Trigger pending;
    private final Runnable look = () -> maybeTurnOff(pending);
    /** 셸로 띄우지 못했다는 말을 듣고 상주를 다시 보려고 기다리는 중 */
    private boolean verifying;
    /** 물러서 기다린 뒤 다시 볼 것 */
    private Runnable retry;
    /** 사람이 켠 때, 앱이 켠다고 표시한 끝 ({@link SystemClock#elapsedRealtime}) */
    private long handAt = -1, selfUntil = -1;
    /** 스스로 켠 때와 잇단 횟수 */
    private long lastOnAt = -1;
    private int streak;
    private boolean started;
    private Known was = Known.UNKNOWN;

    private WirelessAutoOff(Context app) { this.app = app; }

    /**
     * 끄지 않을 까닭.
     *
     * @param setting  설정이 켜져 있다
     * @param killed   이 폰에서 끄니 상주가 죽었다는 표시가 있다
     * @param usb      USB 디버깅을 아는 만큼. 모르면 끄지 않는다: 잘못 끄면 상주가 모두 죽는다
     * @param wireless 무선 디버깅을 아는 만큼
     * @param pairing  페어링 중이다
     * @param byHand   사람이 방금 켰다 ({@link #byHand})
     * @param missing  답하지 않는 상주 (다 답하면 null)
     * @param granted  {@code WRITE_SECURE_SETTINGS} 가 있다
     * @return 끄면 null, 아니면 로그에 적을 까닭
     */
    static String blocker(boolean setting, boolean killed, Known usb, Known wireless, boolean pairing, boolean byHand, String missing, boolean granted) {
        if (!setting) return "설정 꺼짐";
        if (killed) return "이 폰은 끄면 상주가 죽음 (표시 있음)";
        if (usb == Known.OFF) return "USB 디버깅 꺼짐 (끄면 adbd 가 내려갈 수 있다)";
        if (wireless == Known.OFF) return "무선 디버깅이 이미 꺼짐";
        if (usb == Known.UNKNOWN) return "USB 디버깅이 켜졌는지 모름 (안드로이드가 값을 가릴 수 있고 상주도 답하지 않음)";
        if (wireless == Known.UNKNOWN) return "무선 디버깅이 켜졌는지 모름";
        if (pairing) return "페어링 중";
        if (byHand) return "사람이 방금 켬";
        if (missing != null) return missing + "가 답하지 않음 (띄우는 중이거나 없음)";
        if (!granted) return "설정 권한 없음";
        return null;
    }

    /**
     * 사람이 켠 뒤 끄지 않는 동안인가.
     *
     * @param now    지금
     * @param handAt 사람이 켠 때 (없으면 음수)
     * @return 끄지 않는 동안이다
     */
    static boolean byHand(long now, long handAt) { return handAt >= 0 && now - handAt < HAND_MS; }

    /**
     * 설정이 바뀌었다는 소식을 사람이 켠 것으로 볼지. 켜졌는지 모르면 켠 것으로 본다: 방금 켠 것을 끄는 것보다 10분 늦게 끄는 것이 낫다.
     *
     * @param was  바뀌기 전에 알던 것
     * @param now  지금 아는 것
     * @param self 앱이 켠다고 표시한 동안이다
     * @return 사람이 켰다고 본다
     */
    static boolean turnedOnByHand(Known was, Known now, boolean self) { return !self && now != Known.OFF && was != Known.ON; }

    /**
     * 잇단 스스로 켜기의 횟수: 오래 켜지 않았으면 잊는다.
     *
     * @param streak    지금까지 잇단 횟수
     * @param sinceLast 마지막으로 스스로 켠 뒤 지난 시간 (켠 적이 없으면 아주 큰 값)
     * @return 셈에 쓸 횟수
     */
    static int streakNow(int streak, long sinceLast) { return sinceLast >= STREAK_RESET_MS ? 0 : streak; }

    /**
     * 스스로 켠 뒤 다음에 스스로 켜기까지 둘 사이: 잇달수록 두 배, 끝은 {@value #GAP_MAX_MS}ms. 꺼 두면 상주가 죽고 켜면 사는 폰에서 고리가 돌지 않게.
     *
     * @param streak 잇단 횟수 ({@link #streakNow})
     * @return 둘 사이 (ms). 처음이면 0
     */
    static long gap(int streak) {
        if (streak <= 0) return 0;
        return Math.min(GAP_MAX_MS, GAP_MS << Math.min(streak - 1, 16));
    }

    /** PocketopService 가 시작할 때 (메인 스레드, 여러 번 불러도 한 번): 무선 디버깅 켜짐을 들어 사람이 켠 것을 가린다 */
    public void start() {
        if (started) return;
        started = true;
        if (prefs().contains(WEAK_KILLS)) {
            prefs().edit().remove(WEAK_KILLS).apply();
            Log.i(TAG, "무선 디버깅 스스로 끄기: 앞 판이 남긴 \"끄니 죽음\" 표시를 지움 (근거가 약하다)");
        }
        DebugFlags.of(app).watch(DebugFlag.USB, check::usbChanged);
        was = wireless();
        WirelessDebugging.watch(app, () -> {
            Known now = wireless();
            if (turnedOnByHand(was, now, SystemClock.elapsedRealtime() <= selfUntil)) handOn("개발자 옵션이나 다른 앱에서 켬");
            was = now;
        });
        // 바뀐 것이 아니라 상주에게 들어 알게 된 것: 다음에 바뀔 때 견줄 값만 고친다
        DebugFlags.of(app).onTold(() -> was = wireless());
    }

    /**
     * 앱이 곧 무선 디버깅을 켠다 (메인 스레드): 그 켜짐을 사람이 켠 것으로 보지 않는다. 폰을 다시 켠 뒤의 다시 켜기({@link WirelessReturn})가 부른다
     */
    void selfTurningOn() { selfUntil = SystemClock.elapsedRealtime() + SELF_MS; }

    /**
     * 사람이 무선 디버깅을 켜려 한다 (메인 스레드): {@value #HAND_MS}ms 동안 끄지 않고, 그 뒤에 끌지 본다.
     * 페어링·'무선 디버깅' 스위치처럼 앱을 거쳐 켜는 것은 여기로, 개발자 옵션에서 켠 것은 켜짐을 듣는 쪽이 부른다.
     *
     * @param why 로그에 적는 계기
     */
    public void handOn(String why) {
        handAt = SystemClock.elapsedRealtime();
        Log.i(TAG, "무선 디버깅 스스로 끄기: 사람이 켬 (" + why + ") → " + HAND_MS / 60_000 + "분 동안 끄지 않음");
        later(Trigger.HAND_DONE, HAND_MS + 1_000);
    }

    /** 페어링을 시작한다 (메인 스레드): 사람이 켜는 것과 같다 ({@link #handOn}) */
    public void pairingStarts() { handOn("페어링"); }

    /**
     * 설정이 바뀌었다 (메인 스레드). 켰으면 이 폰의 "끄니 죽음" 표시를 지우고 곧 끌지 본다: 상주가 이미 떠 있으면 다음에 셸로 띄울 일이 없다.
     * 껐으면 기다리던 것을 거둔다.
     */
    public void settingChanged() {
        if (!PocketopSettings.wirelessAutoOff(app)) {
            main.removeCallbacks(look);
            Log.i(TAG, "무선 디버깅 스스로 끄기: 설정을 끔 (명령) → 이제 끄지 않음");
            return;
        }
        if (prefs().getBoolean(KILLS, false)) {
            prefs().edit().remove(KILLS).apply();
            Log.i(TAG, "무선 디버깅 스스로 끄기: 설정을 다시 켜 \"끄니 죽음\" 표시를 지움");
        }
        soon(Trigger.SWITCHED);
    }

    /**
     * 설정 '무선 디버깅 쓰기' 가 바뀌었다 (메인 스레드). 껐으면 끈 뒤의 확인과 다시 띄우려던 것을 거둔다: 이제 상주는 일부러 내려가고,
     * 그것을 죽음으로 보면 사람이 방금 끈 무선 디버깅을 앱이 다시 켠다.
     */
    public void useChanged() { if (!PocketopSettings.wirelessUse(app)) dropAll("무선 디버깅 쓰지 않음"); }

    /** Pocketop 종료가 시작됐다 (메인 스레드, 상주를 내리기 전에): 하던 것을 거두고 이 뒤로는 무선 디버깅을 끄지도 켜지도 않는다 */
    public void stopForQuit() {
        ending = true;
        dropAll("Pocketop 종료");
    }

    private void dropAll(String why) {
        main.removeCallbacks(look);
        if (retry != null) main.removeCallbacks(retry);
        retry = null;
        check.cancel(why);
    }

    /**
     * 앱이 무선 디버깅을 켜도 되는가. 켜기 바로 전마다 본다: 상주를 보고 오는 몇 초 사이에 사람이 끌 수 있다.
     *
     * @param use    설정 '무선 디버깅 쓰기'
     * @param ending Pocketop 종료가 시작됐다
     * @return 켜도 된다
     */
    static boolean mayTurnOn(boolean use, boolean ending) { return use && !ending; }

    /** 일꾼 상주를 셸로 띄웠고 문이 답했다 (아무 스레드): 조금 뒤 끌지 본다 */
    public void launched() { soon(Trigger.LAUNCHED); }

    /**
     * 지금 APK 의 일꾼 상주가 이미 떠 있는 것을 보았다 (아무 스레드): 조금 뒤 끌지 본다.
     *
     * @param plugged 모니터가 꽂혀서 보았다 (아니면 Pocketop 시작)
     */
    public void found(boolean plugged) { soon(plugged ? Trigger.PLUGGED : Trigger.STARTED); }

    /**
     * 상주를 셸로 띄우려 했으나 셸에 붙지 못했다 (아무 스레드). 스스로 끈 동안이면 조금 뒤 상주를 다시 보고, 하나라도 답하지 않으면 무선 디버깅을 켜 다시 띄운다.
     * 무선 디버깅이 켜져 있거나, 설정이 꺼져 있거나, 쓰기를 껐거나, 페어링하지 않은 폰이면 할 일이 없다 (다른 까닭으로 붙지 못했다).
     *
     * @param why 로그에 적는 계기 (어느 상주를 왜 띄우려 했는지)
     */
    public void needShell(String why) {
        main.post(() -> {
            if (verifying || !PocketopSettings.wirelessAutoOff(app) || !mayTurnOn(PocketopSettings.wirelessUse(app), ending) || !AndroidWirelessReturn.paired(app)
                    || wireless() == Known.ON) return;
            verifying = true;
            main.postDelayed(() -> worker.execute(() -> {
                String missing = host().residentMissing();
                DebugFlags.of(app).refresh();
                main.post(() -> { verifying = false; relaunch(why, missing); });
            }), VERIFY_MS);
        });
    }

    /**
     * 무선 디버깅이 꺼진 것을 스스로 끄기가 맡고 있는가: 설정이 켜져 있고, "끄니 죽음" 표시가 없고, USB 디버깅이 켜져 있고, 일꾼 상주가 산다. 싸다 (아무 스레드).
     * 설정 화면이 "켜기 필요" 대신 "준비됨" 을 말하고, 폰을 다시 켠 뒤의 다시 켜기가 켜 달라고 알리지 않을 때 쓴다.
     * USB 디버깅이 꺼진 채 무선 디버깅이 꺼졌으면 adbd 가 내려가 상주도 죽었다: 맡은 것이 아니다 ({@link #usbBlocks})
     *
     * @return 맡고 있다
     */
    public boolean keepsOff() {
        return PocketopSettings.wirelessAutoOff(app) && !prefs().getBoolean(KILLS, false) && usb() == Known.ON && ShellWorker.of(app).alive();
    }

    /**
     * 스스로 끄기가 USB 디버깅 때문에만 쉬는가: 설정이 켜져 있고 "끄니 죽음" 표시가 없는데 USB 디버깅이 꺼져 있거나 켜졌는지 모른다. 싸다 (아무 스레드).
     * AOSP {@code AdbService.stopAdbd} 는 USB·무선 디버깅이 둘 다 꺼질 때 {@code ctl.stop adbd} 를 하고, init 이 adbd 서비스를 멈추면
     * 그 아래에서 뜬 셸 상주도 함께 죽는다 (S24U 12-21: 사람이 무선 디버깅을 끄자 상주 셋이 다 새 pid 로 다시 떴다).
     * 설정 화면의 ⓘ 와 {@code pocketop status} 가 켜 두는 이유를 사실로만 말할 때 쓴다. USB 디버깅을 권하지 않고 앱이 켜지도 않는다 (은행 앱 등이 싫어한다, 사용자 12-21)
     *
     * @return 쉬게 하는 USB 디버깅의 상태: 꺼짐이나 모름. USB 디버깅 때문이 아니면 켜짐
     */
    public Known usbBlocks() { return PocketopSettings.wirelessAutoOff(app) && !prefs().getBoolean(KILLS, false) ? usb() : Known.ON; }

    /**
     * {@code pocketop status} 의 무선 디버깅 한 줄 (명령의 답이라 영어 벌, 결정 128).
     *
     * @param wireless  폰의 무선 디버깅을 아는 만큼. 모르면 모른다고 한다
     * @param keptOff   꺼진 것을 스스로 끄기가 맡고 있다 ({@link #keepsOff})
     * @param usbBlocks 스스로 끄기를 쉬게 하는 USB 디버깅 ({@link #usbBlocks}). 그 때문이 아니면 켜짐
     * @return "Wireless debugging: On · kept on because USB debugging is off" 꼴
     */
    public static String statusLine(Known wireless, boolean keptOff, Known usbBlocks) {
        String state = Texts.get(wireless == Known.ON ? R.string.home_wireless_on : wireless == Known.OFF ? R.string.home_wireless_off : R.string.pocketop_wireless_unknown);
        if (wireless == Known.ON && usbBlocks != Known.ON)
            state += " · " + Texts.get(usbBlocks == Known.OFF ? R.string.pocketop_wireless_usb_off : R.string.pocketop_wireless_usb_unknown);
        else if (wireless == Known.OFF && keptOff) state += " · " + Texts.get(R.string.pocketop_wireless_kept_off);
        return Texts.get(R.string.pocketop_wireless, state);
    }

    /** 계기 하나를 받아 그 계기의 때만큼 뒤에 본다 */
    private void soon(Trigger t) { later(t, t.waitMs); }

    /** 계기 하나를 받아 waitMs 뒤에 본다. 앞에 기다리던 것은 거둔다. 설정이 꺼져 있으면 그 까닭만 적는다 */
    private void later(Trigger t, long waitMs) {
        if (!PocketopSettings.wirelessAutoOff(app)) { Log.i(TAG, line(t, "설정 꺼짐")); return; }
        main.post(() -> {
            if (ending) return;
            pending = t;
            main.removeCallbacks(look);
            main.postDelayed(look, waitMs);
        });
    }

    private SharedPreferences prefs() { return app.getSharedPreferences(MonitorPacesetter.PREFS, Context.MODE_PRIVATE); }

    private Known usb() { return DebugFlags.of(app).known(DebugFlag.USB); }

    private Known wireless() { return WirelessDebugging.known(app); }

    private boolean granted() { return app.checkSelfPermission(SecureSettingsGrant.PERMISSION) == PackageManager.PERMISSION_GRANTED; }

    private Host host() { return (Host) app; }

    /** 상주를 묻는 것은 뒷 스레드, 판단은 메인 스레드 */
    private void maybeTurnOff(Trigger t) {
        if (check.running()) { Log.i(TAG, line(t, "앞서 끈 뒤 일꾼 상주를 보는 중")); return; }
        if (!PocketopSettings.wirelessAutoOff(app) || wireless() == Known.OFF) {   // 물을 것도 없다
            decide(t, null);
            return;
        }
        worker.execute(() -> {
            String missing = host().residentMissing();
            DebugFlags.of(app).refresh();   // 가려진 값이면 앞에 들은 것이 아니라 지금 값으로 정한다
            main.post(() -> decide(t, missing));
        });
    }

    private void decide(Trigger t, String missing) {
        if (ending) return;
        if (check.running()) { Log.i(TAG, line(t, "앞서 끈 뒤 일꾼 상주를 보는 중")); return; }
        long now = SystemClock.elapsedRealtime();
        String no = blocker(PocketopSettings.wirelessAutoOff(app), prefs().getBoolean(KILLS, false), usb(), wireless(),
                MonitorPacesetter.of(app).status() == PacesetterStatus.PAIRING, byHand(now, handAt), missing, granted());
        if (no != null) {
            Log.i(TAG, line(t, no));
            // 사람이 켠 동안 다른 계기가 기다리던 것을 밀어냈다: 그 동안이 끝날 때 다시 본다
            if (byHand(now, handAt) && t != Trigger.HAND_DONE) later(Trigger.HAND_DONE, handAt + HAND_MS + 1_000 - now);
            return;
        }
        WirelessDebugging.Failure why = WirelessDebugging.set(app, false);
        if (why != null) { Log.i(TAG, line(t, "끄지 못함 (" + why + ")")); return; }
        Log.i(TAG, line(t, null));
        toast(false, Texts.get(R.string.wireless_auto_off_done));
        check.begin();
    }

    /** 꺼진 동안 상주를 띄워야 한다는 말을 듣고 다시 본 뒤 (메인 스레드) */
    private void relaunch(String why, String missing) {
        String head = "무선 디버깅 스스로 끄기 (" + why + "): ";
        if (!PocketopSettings.wirelessAutoOff(app) || wireless() == Known.ON) return;
        if (!mayTurnOn(PocketopSettings.wirelessUse(app), ending)) { Log.i(TAG, head + "그사이 무선 디버깅을 쓰지 않기로 했거나 Pocketop 종료 중 → 켜지 않음"); return; }
        if (missing == null) { Log.i(TAG, head + "상주가 모두 답함 → 켜지 않음"); return; }
        // USB 디버깅이 꺼져 있으면 켠 뒤에 다시 끌 수 없다 (끄면 adbd 와 상주가 함께 내려간다): 사람이 끈 것을 되돌리기만 한다 (S24U 12-21)
        // 모르면 켜지 않는다: 사람이 USB 디버깅까지 꺼서 상주가 죽었을 수 있다 (ADR-0076)
        if (usb() != Known.ON) {
            Log.i(TAG, head + missing + "가 답하지 않으나 USB 디버깅 " + (usb() == Known.OFF ? "꺼짐" : "모름") + " → 켜지 않음 (켜면 다시 끌 수 없다)");
            return;
        }
        long now = SystemClock.elapsedRealtime();
        streak = streakNow(streak, lastOnAt < 0 ? Long.MAX_VALUE : now - lastOnAt);
        long wait = lastOnAt < 0 ? 0 : lastOnAt + gap(streak) - now;
        if (wait > 0) {
            // 물러서 기다린다: 그때 한 번 더 본다 (쌓이지 않게 하나만)
            Log.i(TAG, head + missing + "가 답하지 않으나 " + streak + "번 잇달아 켰음 → " + wait / 1000 + "초 뒤 다시 봄");
            if (retry != null) main.removeCallbacks(retry);
            retry = () -> { retry = null; needShell(why); };
            main.postDelayed(retry, wait);
            return;
        }
        lastOnAt = now;
        streak++;
        if (!granted()) {
            Log.i(TAG, head + missing + "가 답하지 않으나 설정 권한이 없어 켜지 못함 → 켜 달라고 알림");
            MonitorPacesetter.of(app).remindWireless();
            return;
        }
        selfTurningOn();
        WirelessDebugging.Failure f = WirelessDebugging.set(app, true);
        Log.i(TAG, head + missing + "가 답하지 않음 → 다시 띄우려고 무선 디버깅을 " + (f == null ? "켬, " + RELAUNCH_MS / 1000 + "초 뒤 다시 끌지 봄" : "켜지 못함 (" + f + ")")
                + " · 다음 스스로 켜기는 " + gap(streak) / 1000 + "초 뒤부터");
        if (f == null) {
            // 사람이 방금 끈 것을 앱이 말없이 켜면 "꺼도 안 꺼진다" 로 보인다: 왜 켰는지 머리줄(모니터 구석)에 알린다
            toast(false, Texts.get(R.string.wireless_auto_off_relaunch));
            soon(Trigger.RELAUNCHED);
        } else MonitorPacesetter.of(app).remindWireless();
    }

    /**
     * 되돌린다.
     *
     * @param dead 상주가 죽은 것을 보았다 (표시를 남긴다). 끝까지 모르면 표시 없이 되돌리기만 한다
     */
    private void undo(boolean dead) {
        if (dead) prefs().edit().putBoolean(KILLS, true).apply();
        selfTurningOn();
        WirelessDebugging.Failure why = WirelessDebugging.set(app, true);
        Log.w(TAG, "무선 디버깅 스스로 끄기: 끈 뒤 일꾼 상주 " + (dead ? "답하지 않음 → 이 폰에 표시" : "끝까지 모름 → 표시 없이")
                + ", 무선 디버깅 다시 켜기 " + (why == null ? "켬" : why));
        if (dead) toast(true, Texts.get(R.string.wireless_auto_off_back));
        // 다시 켜지면 상주를 띄우는 길(무선 디버깅 켜짐을 듣는 쪽)이 돈다. 듣는 쪽이 놓쳐도 여기서 한 번
        if (why == null) main.postDelayed(() -> ShellWorker.of(app).ensure("무선 디버깅을 다시 켬"), 5_000);
    }

    /** 폰 머리줄에 잠깐 알린다 (세션이 없으면 버린다). 기준 화면은 머리줄·세션을 모른다: 앱이 잇는다 ({@link Host}) */
    private void toast(boolean warn, String text) { host().wirelessAutoOffSaid(warn, text); }

    /** 스스로 끄기가 앱에 부탁하는 일. 앱({@code PocketopApp})이 구현한다 (docs/layers.md 꼴 7) */
    public interface Host {
        /**
         * 폰 머리줄에 잠깐 알린다. 세션이 없으면 버린다.
         *
         * @param warn 경고면 true, 안내면 false
         * @param text 알릴 글
         */
        void wirelessAutoOffSaid(boolean warn, String text);

        /**
         * 쓰는 상주(일꾼, 켜 두었으면 연결 순간 경주·입력)가 다 답하는지 본다. 막히며 돈다: 뒷 스레드에서만.
         * 기준 화면 쪽은 경주·입력 패키지를 모른다: 앱이 잇는다.
         *
         * @return 답하지 않는 첫 상주의 이름 (로그용), 다 답하면 null
         */
        String residentMissing();
    }
}
