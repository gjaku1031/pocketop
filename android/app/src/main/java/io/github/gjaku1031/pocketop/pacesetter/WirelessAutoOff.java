package io.github.gjaku1031.pocketop.pacesetter;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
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
 * 셸 상주가 돌면 무선 디버깅을 스스로 끈다 (door-narrow 3, 설정 {@link PocketopSettings#WIRELESS_AUTO_OFF}, 기본 끔, ADR-0073 결정 9 개정).
 * 무선 디버깅이 켜져 있으면 같은 망에 adb 문이 열리고 게스트의 adb 키로 셸 전부를 얻을 수 있다. 상주 셋이 떠 있으면 그 문이 필요 없다.
 * <ul>
 * <li>끄는 때 ({@link Trigger}): 일꾼 상주를 셸로 띄운 직후, Pocketop 이 시작하거나 모니터가 꽂혔을 때 지금 APK 의 일꾼 상주가 이미 떠 있으면,
 *     그리고 설정을 켰을 때다. 앞의 셋은 다른 상주 둘이 뜰 틈을 두고 {@value #SETTLE_MS}ms 뒤에 본다. 사람이 무선 디버깅을 켜 둔 것은 다음 계기까지 둔다
 *     (무선 디버깅이 켜질 때 상주가 이미 떠 있으면 셸로 띄우지 않으므로 이 길에 오지 않는다). 계기가 겹치면 마지막 것 하나만 본다.</li>
 * <li>조건 ({@link #blocker}): 설정이 켜져 있고, 이 폰에서 끄면 상주가 죽는다는 표시가 없고, USB 디버깅이 켜져 있고(꺼져 있으면 adbd 가
 *     내려가 상주가 죽을 수 있다), 무선 디버깅이 켜져 있고, 일꾼 상주가 지금 답하고, 설정 권한이 있고, 페어링 중이 아니다.</li>
 * <li>끈 뒤 {@value #CHECK1_MS}ms·{@value #CHECK2_MS}ms 에 일꾼 상주에게 묻는다. 답이 없으면 이 폰에 표시({@value #KILLS})를 남기고
 *     무선 디버깅을 다시 켜고 상주를 다시 띄운다. 그 뒤로는 스스로 끄지 않는다. 머리줄에 알린다. 바쁨·횟수 넘김은 산 것으로 보고,
 *     앱의 서명 키를 못 써 물어보지 못하면 다음 확인을 기다린다 (끝까지 모르면 표시 없이 되돌린다). 설정을 다시 켜면 표시를 지운다.</li>
 * <li>스스로 끈 것은 폰을 다시 켠 뒤의 다시 켜기({@link WirelessReturn})에 표시를 남기지 않는다: 다음 부팅에 다시 켜지고, 상주를 띄운 뒤 다시 끈다.</li>
 * <li>계기마다 로그 한 줄: 끈 것, 끄지 않은 까닭 (설정이 꺼져 있어도).</li>
 * </ul>
 * 프로세스에 하나. 판단은 메인 스레드, 묻기는 뒷 스레드.
 */
@NotShown("로그")
public final class WirelessAutoOff {
    static final String TAG = MonitorPacesetter.TAG;
    /** 이 폰에서 무선 디버깅을 끄니 상주가 죽었다 (이 기기의 것: {@link MonitorPacesetter#PREFS}) */
    static final String KILLS = "wirelessAutoOffKills";
    /** 상주를 띄운 뒤(또는 떠 있는 것을 본 뒤) 끄기까지, 설정을 켠 뒤 끄기까지, 끈 뒤 묻는 두 때 */
    static final long SETTLE_MS = 20_000, SWITCHED_MS = 3_000, CHECK1_MS = 5_000, CHECK2_MS = 30_000;

    /** 끌지 보는 계기 */
    public enum Trigger {
        /** 일꾼 상주를 셸로 띄웠고 문이 답했다 */
        LAUNCHED("일꾼 상주를 셸로 띄움", SETTLE_MS),
        /** Pocketop 이 시작했고 지금 APK 의 일꾼 상주가 이미 떠 있다 (앱만 다시 떴다) */
        STARTED("Pocketop 시작 · 일꾼 상주가 이미 떠 있음", SETTLE_MS),
        /** 모니터가 꽂혔고 일꾼 상주가 떠 있다 */
        PLUGGED("모니터 꽂힘 · 일꾼 상주가 떠 있음", SETTLE_MS),
        /** 설정을 켰다 */
        SWITCHED("설정을 켬", SWITCHED_MS);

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
        return "무선 디버깅 스스로 끄기 (" + t.why + "): " + (no == null ? "끔. " + CHECK1_MS + "ms·" + CHECK2_MS + "ms 뒤 일꾼 상주를 본다" : "하지 않음 — " + no);
    }

    @android.annotation.SuppressLint("StaticFieldLeak")   // 쥐고 있는 것은 앱 Context 다
    private static WirelessAutoOff instance;

    /**
     * 프로세스에 하나인 것. 처음 부를 때 만든다.
     *
     * @param c 아무 Context (앱 Context 로 바꿔 쥔다)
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
    /** 끈 뒤 확인하는 중 (메인 스레드) */
    private boolean checking;
    /** 기다리는 계기 (메인 스레드). 겹치면 마지막 것 */
    private Trigger pending;
    private final Runnable look = () -> maybeTurnOff(pending);

    private WirelessAutoOff(Context app) { this.app = app; }

    /**
     * 끄지 않을 까닭.
     *
     * @param setting  설정이 켜져 있다
     * @param killed   이 폰에서 끄니 상주가 죽었다는 표시가 있다
     * @param usb      USB 디버깅이 켜져 있다
     * @param wireless 무선 디버깅이 켜져 있다
     * @param alive    일꾼 상주가 지금 답한다
     * @param granted  {@code WRITE_SECURE_SETTINGS} 가 있다
     * @param pairing  페어링 중이다
     * @return 끄면 null, 아니면 로그에 적을 까닭
     */
    static String blocker(boolean setting, boolean killed, boolean usb, boolean wireless, boolean alive, boolean granted, boolean pairing) {
        if (!setting) return "설정 꺼짐";
        if (killed) return "이 폰은 끄면 상주가 죽음 (표시 있음)";
        if (!usb) return "USB 디버깅 꺼짐 (끄면 adbd 가 내려갈 수 있다)";
        if (!wireless) return "무선 디버깅이 이미 꺼짐";
        if (!alive) return "일꾼 상주가 답하지 않음";
        if (!granted) return "설정 권한 없음";
        if (pairing) return "페어링 중";
        return null;
    }

    /** 끈 뒤 일꾼 상주를 본 결과 */
    enum Seen {
        /** 문이 답했다 (일을 했든, 바쁘든, 횟수를 넘었든: 살아 있다) */
        ALIVE,
        /** 앱이 서명하지 못해 물어보지 못했다: 상주가 죽었는지 모른다 */
        UNKNOWN,
        /** 문에 닿지 못했다: 죽었다 */
        DEAD
    }

    /**
     * 끈 뒤 상주를 본 결과 (리뷰 R4: 바쁨을 죽음으로 보지 않는다).
     *
     * @param who 일꾼 상주에게 물은 답
     * @return 결과
     */
    static Seen seen(io.github.gjaku1031.pocketop.shellworker.WorkerDoor.Reply who) {
        if (who.reached()) return Seen.ALIVE;
        return io.github.gjaku1031.pocketop.shellworker.WorkerDoor.NO_KEY.equals(who.why()) ? Seen.UNKNOWN : Seen.DEAD;
    }

    /**
     * 설정이 바뀌었다 (메인 스레드). 켰으면 이 폰의 "끄니 죽음" 표시를 지우고 곧 끌지 본다: 상주가 이미 떠 있으면 다음에 셸로 띄울 일이 없다.
     * 껐으면 기다리던 것을 거둔다.
     */
    public void settingChanged() {
        if (!PocketopSettings.wirelessAutoOff(app)) {
            main.removeCallbacks(look);
            return;
        }
        if (prefs().getBoolean(KILLS, false)) {
            prefs().edit().remove(KILLS).apply();
            Log.i(TAG, "무선 디버깅 스스로 끄기: 설정을 다시 켜 \"끄니 죽음\" 표시를 지움");
        }
        soon(Trigger.SWITCHED);
    }

    /** 일꾼 상주를 셸로 띄웠고 문이 답했다 (아무 스레드): 조금 뒤 끌지 본다 */
    public void launched() { soon(Trigger.LAUNCHED); }

    /**
     * 지금 APK 의 일꾼 상주가 이미 떠 있는 것을 보았다 (아무 스레드): 조금 뒤 끌지 본다.
     *
     * @param plugged 모니터가 꽂혀서 보았다 (아니면 Pocketop 시작)
     */
    public void found(boolean plugged) { soon(plugged ? Trigger.PLUGGED : Trigger.STARTED); }

    /**
     * 무선 디버깅이 꺼진 것을 스스로 끄기가 맡고 있는가: 설정이 켜져 있고, "끄니 죽음" 표시가 없고, 일꾼 상주가 산다. 싸다 (아무 스레드).
     * 설정 화면이 "켜기 필요" 대신 "꺼 둠" 을 말할 때 쓴다.
     *
     * @return 맡고 있다
     */
    public boolean keepsOff() {
        return PocketopSettings.wirelessAutoOff(app) && !prefs().getBoolean(KILLS, false) && ShellWorker.of(app).alive();
    }

    /** 계기 하나를 받아 그 계기의 때만큼 뒤에 본다. 앞에 기다리던 것은 거둔다. 설정이 꺼져 있으면 그 까닭만 적는다 */
    private void soon(Trigger t) {
        if (!PocketopSettings.wirelessAutoOff(app)) { Log.i(TAG, line(t, "설정 꺼짐")); return; }
        main.post(() -> {
            pending = t;
            main.removeCallbacks(look);
            main.postDelayed(look, t.waitMs);
        });
    }

    private SharedPreferences prefs() { return app.getSharedPreferences(MonitorPacesetter.PREFS, Context.MODE_PRIVATE); }

    private boolean usbDebugging() { return Settings.Global.getInt(app.getContentResolver(), Settings.Global.ADB_ENABLED, 0) == 1; }

    private void maybeTurnOff(Trigger t) {
        if (checking) { Log.i(TAG, line(t, "앞서 끈 뒤 일꾼 상주를 보는 중")); return; }
        boolean granted = app.checkSelfPermission(SecureSettingsGrant.PERMISSION) == PackageManager.PERMISSION_GRANTED;
        String no = blocker(PocketopSettings.wirelessAutoOff(app), prefs().getBoolean(KILLS, false), usbDebugging(), WirelessDebugging.on(app),
                ShellWorker.of(app).alive(), granted, MonitorPacesetter.of(app).status() == PacesetterStatus.PAIRING);
        if (no != null) { Log.i(TAG, line(t, no)); return; }
        WirelessDebugging.Failure why = WirelessDebugging.set(app, false);
        if (why != null) { Log.i(TAG, line(t, "끄지 못함 (" + why + ")")); return; }
        Log.i(TAG, line(t, null));
        toast(false, Texts.get(R.string.wireless_auto_off_done));
        checking = true;
        main.postDelayed(() -> check(false), CHECK1_MS);
        main.postDelayed(() -> check(true), CHECK2_MS);
    }

    /** @param last 마지막 확인 (그 뒤로는 확인 중이 아니다) */
    private void check(boolean last) {
        if (!checking) return;   // 앞의 확인에서 죽은 것을 보고 되돌렸다
        worker.execute(() -> {
            Seen s = seen(ShellWorker.of(app).call(WorkerRequest.of(WorkerVerb.WHO)));
            main.post(() -> {
                if (!checking) return;
                if (s == Seen.ALIVE || s == Seen.UNKNOWN && !last) {
                    Log.i(TAG, "무선 디버깅 스스로 끄기: 끈 뒤 일꾼 상주 " + (s == Seen.ALIVE ? "답함" : "모름 (앱의 서명 키), 다음에 다시")
                            + (last ? " (확인 끝)" : ""));
                    if (last) checking = false;
                    return;
                }
                checking = false;
                undo(s == Seen.DEAD);
            });
        });
    }

    /**
     * 되돌린다.
     *
     * @param dead 상주가 죽은 것을 보았다 (표시를 남긴다). 끝까지 모르면 표시 없이 되돌리기만 한다
     */
    private void undo(boolean dead) {
        if (dead) prefs().edit().putBoolean(KILLS, true).apply();
        WirelessDebugging.Failure why = WirelessDebugging.set(app, true);
        Log.w(TAG, "무선 디버깅 스스로 끄기: 끈 뒤 일꾼 상주 " + (dead ? "답하지 않음 → 이 폰에 표시" : "끝까지 모름 → 표시 없이")
                + ", 무선 디버깅 다시 켜기 " + (why == null ? "켬" : why));
        if (dead) toast(true, Texts.get(R.string.wireless_auto_off_back));
        // 다시 켜지면 상주를 띄우는 길(무선 디버깅 켜짐을 듣는 쪽)이 돈다. 듣는 쪽이 놓쳐도 여기서 한 번
        if (why == null) main.postDelayed(() -> ShellWorker.of(app).ensure("무선 디버깅을 다시 켬"), 5_000);
    }

    /** 폰 머리줄에 잠깐 알린다 (세션이 없으면 버린다). 기준 화면은 머리줄·세션을 모른다: 앱이 잇는다 ({@link Host}) */
    private void toast(boolean warn, String text) { ((Host) app).wirelessAutoOffSaid(warn, text); }

    /** 스스로 끄기가 앱에 부탁하는 일. 앱({@code PocketopApp})이 구현한다 (docs/layers.md 꼴 7) */
    public interface Host {
        /**
         * 폰 머리줄에 잠깐 알린다. 세션이 없으면 버린다.
         *
         * @param warn 경고면 true, 안내면 false
         * @param text 알릴 글
         */
        void wirelessAutoOffSaid(boolean warn, String text);
    }
}
