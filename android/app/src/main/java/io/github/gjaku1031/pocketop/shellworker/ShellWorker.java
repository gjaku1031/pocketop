package io.github.gjaku1031.pocketop.shellworker;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import io.github.gjaku1031.pocketop.door.DoorAuth;
import io.github.gjaku1031.pocketop.pacesetter.Monitor;
import io.github.gjaku1031.pocketop.pacesetter.PhoneCommand;
import io.github.gjaku1031.pocketop.settings.PocketopSettings;
import io.github.gjaku1031.pocketop.text.NotShown;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 일꾼 상주의 앱 쪽 (ADR-0073): 셸 uid 의 상주({@link ShellWorkerMain})를 폰을 켠 뒤 한 번 셸(무선 디버깅)로 띄우고, 그 뒤로는 문({@link WorkerDoor})으로
 * 정해 둔 일({@link WorkerVerb})을 맡긴다. 메모리 정리·기준 화면·폰 사용량이 먼저 {@link #call} 하고, 상주에 닿지 못하면({@link WorkerDoor.Reply#reached}
 * 가 false) 예전의 셸 길로 간다. 그래서 상주가 살아 있으면 모니터가 꽂힌 동안 무선 디버깅에 붙어 있을 까닭이 없다 ({@code PhoneLinkFeed}).
 * <p>
 * 띄우는 때({@link #ensure})는 다른 상주와 같다: 앱 시작, 무선 디버깅 켜짐, 페어링 ({@code connectrace.ConnectRace} 의 셸 길이 열릴 때).
 * 이미 떠 있고 지금 APK 의 것이면 셸에 붙지 않는다. 앱이 새로 깔렸으면 새 상주가 옛것을 갈아 치운다.
 * 쓰는 도중 상주가 사라지면(adbd 재시작 등) 셸 길이 열려 있을 때 한 번 다시 띄운다 (리뷰 R3).
 * 설정 '무선 디버깅 쓰기' 를 끄거나 Pocketop 을 끝내면, 기준 화면 쪽이 상주로 남은 강제 지정을 푼 <b>뒤에</b> {@link #quit} 로 끝낸다
 * ({@code MonitorPacesetter}, 리뷰 B1·R2). 프로세스에 하나 ({@link #of}), 메인 프로세스에서만. 로그 태그 {@value #TAG}.
 */
@NotShown("로그")
public final class ShellWorker {
    public static final String TAG = "PocketopWorker";
    /** 이 기기의 것: 앞 판의 문 토큰 (앞 판 상주를 끝낼 때만, ADR-0074) */
    static final String PREFS = "pocketop-shell-worker";
    private static final String LEGACY_TOKEN = "token", DOOR_TOKEN = "doorToken";   // 문 토큰은 지난 것: 지운다
    /** 앱의 문 서명 키 (ADR-0074) */
    private final DoorAuth.Signer signer = io.github.gjaku1031.pocketop.door.DoorKey.signer();
    private static final long SHELL_MS = 20_000;
    /** 띄운 뒤 문이 열리기를 기다리는 횟수와 간격 */
    private static final int WAIT_TRIES = 6;
    private static final long WAIT_MS = 500;
    /** 잇달아 이만큼 바쁘다고 하면({@link WorkerDoor#BUSY}) 닿지 않은 것으로 본다: 포트를 잡고 답하지 않는 것에 셸 길을 막히지 않게 */
    static final int BUSY_LIMIT = 3;
    /** 끝낼 때 바쁘다고 하면 이만큼 쉬고 한 번 더 */
    private static final long QUIT_RETRY_MS = 3_000;

    @android.annotation.SuppressLint("StaticFieldLeak")   // 쥐고 있는 것은 앱 Context 다
    private static ShellWorker instance;

    /**
     * 프로세스에 하나인 일꾼 상주의 앱 쪽을 얻는다. 처음 부르면 만든다 (앱 Context 만 쥔다).
     *
     * @param c 아무 Context
     * @return 프로세스에 하나인 것
     */
    public static synchronized ShellWorker of(Context c) {
        if (instance == null) instance = new ShellWorker(c);
        return instance;
    }

    private final Context app;
    private final SharedPreferences prefs;
    private final Handler main = new Handler(Looper.getMainLooper());
    /** 띄우기와 알아보기는 줄 서서 하나씩 */
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "pocketop-shell-worker");
        t.setDaemon(true);
        return t;
    });
    private final List<Runnable> observers = new ArrayList<>();
    /** 마지막으로 문에 닿았는가 (아무 스레드에서 읽는다) */
    private volatile boolean alive;
    private volatile boolean quitting;
    /** Pocketop 종료가 시작됐다: 마지막 풀기에는 맡기지만 다시 띄우지는 않는다 (리뷰 셋째 확인 3) */
    private volatile boolean ending;
    /** 잇달아 바쁘다고 한 횟수 */
    private int busies;
    /** 상주가 떠 있지만 답하지 않는다 (바쁨이 잇달았다) */
    private volatile boolean stuck;
    private boolean following;

    private ShellWorker(Context c) {
        app = c.getApplicationContext();
        prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** 앱의 서명 키와 상주가 적어 둔 공개 키 (ADR-0074) */
    private DoorAuth.App side() {
        return new DoorAuth.App(signer, io.github.gjaku1031.pocketop.door.DoorKeys.residentKey(
                io.github.gjaku1031.pocketop.door.DoorKeys.pubFile(WorkerDoor.PORT_FILE)));
    }

    /**
     * 앞 판(HMAC 토큰)의 일꾼 상주가 남았으면 옛 방식으로 끝내라고 한다 (뒷 스레드, ADR-0074 올라오는 폰). 무선 디버깅 없이도 된다:
     * 꺼져 있으면 새 상주는 다음에 셸에 붙을 때 뜨고, 그때까지 셸 일은 셸 길(닿지 않으면 하지 않음)로 간다
     */
    private void retireLegacy() {
        if (prefs.contains(DOOR_TOKEN)) prefs.edit().remove(DOOR_TOKEN).apply();
        String old = prefs.getString(LEGACY_TOKEN, null);
        if (old == null) return;
        io.github.gjaku1031.pocketop.door.LegacyResident.Outcome o = io.github.gjaku1031.pocketop.door.LegacyResident.retire(
                DoorAuth.readPort(WorkerDoor.PORT_FILE), old, WorkerDoor.LEGACY_HELLO, WorkerDoor.BIND,
                out -> DoorAuth.writeLine(out, WorkerRequest.of(WorkerVerb.QUIT).line()));
        Log.i(TAG, "앞 판 일꾼 상주 끝내기 → " + o);
        if (o.forget()) prefs.edit().remove(LEGACY_TOKEN).remove(DOOR_TOKEN).apply();
    }

    private String apk() { return app.getApplicationInfo().sourceDir; }
    private boolean use() { return PocketopSettings.wirelessUse(app); }

    /**
     * 상주가 살아 있다고 보는가: 마지막으로 문에 물었을 때 닿았다. 싸다 (메인 스레드에서도 부른다). 맞지 않을 수 있다: 맡겨 보다 닿지 않으면 바로 false 가 되고,
     * 부른 쪽은 셸 길로 간다. 설정 '무선 디버깅 쓰기' 는 보지 않는다: 그것은 셸 길을 써도 되는가이고, 쓰기를 끈 순간에도 상주로 강제 지정을 풀어야 한다 (리뷰 B1).
     *
     * @return 살아 있다고 본다
     */
    public boolean alive() { return alive && !quitting; }

    /**
     * {@link #alive} 가 바뀔 때 부를 것 (메인 스레드에서 부른다).
     *
     * @param r 부를 것
     */
    public void addObserver(Runnable r) { main.post(() -> observers.add(r)); }

    private void seen(boolean now) {
        if (alive == now) return;
        alive = now;
        Log.i(TAG, now ? "일꾼 상주에 닿음: 셸 일은 상주가 한다" : "일꾼 상주에 닿지 않음: 셸 길로 간다");
        main.post(() -> { for (Runnable r : new ArrayList<>(observers)) r.run(); });
        // 쓰던 상주가 사라졌다 (리뷰 R3): 셸 길로 돌아간 김에 다시 띄운다. 쓰기를 껐거나 끝내는 중이면 띄우지 않는다
        if (relaunch(now, use(), quitting || ending)) ensure("일꾼 상주 사라짐");
    }

    /**
     * 닿다가 닿지 않게 됐을 때 다시 띄울지 (리뷰 R3). 쓰기를 껐거나 Pocketop 이 끝나는 중이면 띄우지 않는다: 종료 뒤에 상주가 남는다.
     *
     * @param now    지금 닿았는가
     * @param use    설정 '무선 디버깅 쓰기'
     * @param ending Pocketop 종료가 시작됐다
     * @return 다시 띄운다
     */
    static boolean relaunch(boolean now, boolean use, boolean ending) { return !now && use && !ending; }

    /**
     * Pocketop 종료가 시작됐다 (아무 스레드): 이 뒤로는 상주를 띄우지 않는다. 기준 화면의 마지막 풀기는 아직 맡긴다 ({@link #stopForQuit} 이 그 뒤).
     */
    public void endingStarts() { ending = true; }

    /**
     * 바쁨이 잇달면 닿지 않은 것으로 바꾼다.
     *
     * @param reply  문의 답
     * @param busies 이 답 앞에 잇달아 바쁘다고 한 횟수
     * @return 셈에 쓸 답 ({@link #BUSY_LIMIT} 번째 바쁨이면 닿지 않음)
     */
    static WorkerDoor.Reply judge(WorkerDoor.Reply reply, int busies) {
        return reply.busy() && busies + 1 >= BUSY_LIMIT ? WorkerDoor.Reply.unreached("일꾼 상주가 잇달아 답하지 않음") : reply;
    }

    /**
     * 상주에게 일 하나를 맡긴다. 막히며 돈다: 뒷 스레드에서만.
     *
     * @param r 부탁
     * @return 답. 상주에 닿지 못했거나 Pocketop 이 끝나는 중이면 {@link WorkerDoor.Reply#reached} 가 false: 셸 길로 간다.
     *         상주가 앞 일로 바쁘면 {@link WorkerDoor.Reply#busy} (닿았다: 셸로 다시 하지 않는다)
     */
    public WorkerDoor.Reply call(WorkerRequest r) {
        String no = refusal(quitting, use(), false);
        return no != null ? WorkerDoor.Reply.unreached(no) : callToRelease(r);
    }

    /**
     * 상주에게 디버깅 설정 셋의 진짜 값을 묻는다 (ADR-0076, 뒷 스레드에서만). 살아 있는지의 판단({@link #alive})은 바꾸지 않는다: 살펴보는 물음이
     * 상주를 다시 띄우는 계기가 되지 않게. 앞 판의 상주는 이 일을 몰라 답하지 못한다.
     *
     * @return {@link WorkerOutputs#debugFlagsBlock} 의 글, 답을 받지 못했으면 null
     */
    public String debugFlags() {
        if (refusal(quitting, use(), false) != null) return null;
        synchronized (this) {
            WorkerDoor.Reply r = WorkerDoor.call(DoorAuth.readPort(WorkerDoor.PORT_FILE), side(), WorkerRequest.of(WorkerVerb.DEBUG_FLAGS));
            return r.ok() ? r.out() : null;
        }
    }

    /**
     * 상주에게 화면 기록을 모으게 한다 (뒷 스레드에서만). 길면 6초라 다른 부탁의 줄에 서지 않고 줄도 막지 않는다: 그 사이 모니터를 뽑아도 화면 풀기가 바로 나간다.
     * 살아 있는지의 판단({@link #alive})은 바꾸지 않는다.
     *
     * @return 답. 맡기지 않을 때이거나 닿지 못했으면 {@link WorkerDoor.Reply#reached} 가 false
     */
    public WorkerDoor.Reply displayLog() {
        String no = refusal(quitting, use(), false);
        return no != null ? WorkerDoor.Reply.unreached(no) : WorkerDoor.call(DoorAuth.readPort(WorkerDoor.PORT_FILE), side(), WorkerRequest.of(WorkerVerb.DISPLAY_LOG));
    }

    /**
     * 정해 둔 일 하나를 상주에게 먼저 맡기고, 닿지 않으면 그 일의 셸 길로 간다 (꽂는 순간의 셸 일, 뒷 스레드에서만).
     * 상주가 닿았는데 하지 못했으면(횟수를 넘음·바쁨·거절) 셸로 다시 하지 않는다 (ADR-0073 결정 5).
     *
     * @param verb    일 (인자 없는 것)
     * @param command 같은 일의 셸 명령
     * @param shellMs 셸 길의 시한
     * @return 셸 길과 같은 꼴의 결과 (상주가 했으면 그 출력)
     */
    @NotShown("로그용 까닭")
    public PhoneCommand.Result orShell(WorkerVerb verb, String command, long shellMs) {
        PhoneCommand.Result byWorker = asShell(call(WorkerRequest.of(verb)));
        if (byWorker != null) {
            Log.i(TAG, verb.wire() + ": 일꾼 상주가 함" + (byWorker.ran() ? "" : " (" + byWorker.why() + ")"));
            return byWorker;
        }
        return PhoneCommand.run(app, command, shellMs);
    }

    /**
     * 상주의 답을 셸 길의 결과 꼴로.
     *
     * @param r 상주의 답
     * @return 닿지 않았으면 null (셸 길로), 했으면 그 출력, 닿았지만 하지 못했으면 까닭이 든 결과
     */
    @NotShown("로그용 까닭")
    static PhoneCommand.Result asShell(WorkerDoor.Reply r) {
        if (!r.reached()) return null;
        return r.ok() ? new PhoneCommand.Result(r.out(), null) : new PhoneCommand.Result("", "일꾼 상주가 하지 못함 (" + r.why() + ")");
    }

    /**
     * 맡기지 않을 까닭. '쓰기' 를 끈 뒤에는 기준 화면 풀기만 맡긴다: 내리기가 실패해 남은 상주를 메모리 정리·사용량이 계속 쓰지 않게 (리뷰 다시 확인).
     *
     * @param quitting  Pocketop 이 끝나는 중
     * @param use       설정 '무선 디버깅 쓰기'
     * @param toRelease 기준 화면이 남은 강제 지정을 푸는 부탁이다
     * @return 맡기면 null, 아니면 로그에 적을 까닭
     */
    @NotShown("로그")
    static String refusal(boolean quitting, boolean use, boolean toRelease) {
        if (quitting) return "맡기지 않음 (Pocketop 종료 중)";
        if (!use && !toRelease) return "맡기지 않음 (무선 디버깅 쓰지 않음)";
        return null;
    }

    /**
     * {@link #call} 과 같되 '무선 디버깅 쓰기' 를 보지 않는다: 기준 화면이 쓰기를 끈 뒤에도 상주로 남은 강제 지정을 풀 때 (뒷 스레드).
     *
     * @param r 부탁
     * @return 답 ({@link #call} 과 같다)
     */
    public WorkerDoor.Reply callToRelease(WorkerRequest r) {
        String no = refusal(quitting, true, true);
        if (no != null) return WorkerDoor.Reply.unreached(no);
        WorkerDoor.Reply reply;
        // 앱 안의 부탁도 줄 세운다: 상주는 연결을 하나씩 받으므로, 겹쳐 보내면 뒤의 것이 바쁨이 될 뿐이다. 바쁨은 남(게스트)이 쓰는 동안에만 난다
        synchronized (this) {
            WorkerDoor.Reply raw = WorkerDoor.call(DoorAuth.readPort(WorkerDoor.PORT_FILE), side(), r);
            reply = judge(raw, busies);
            busies = reply.busy() ? busies + 1 : 0;
            // 바쁨이 잇달아 닿지 않음으로 내렸다: 상주는 떠 있지만 멈췄다. 다시 띄울 때 먼저 내린다 (같은 인자의 새것은 쌍둥이로 보고 물러나므로)
            if (raw.reached()) stuck = !reply.reached();
        }
        seen(reply.reached());
        return reply;
    }

    /**
     * 모니터를 듣는다 (메인 스레드, 여러 번 불러도 한 번): 꽂힐 때 상주가 살아 있는지 먼저 물어, 기준 화면 걸기(꽂고 1.5초 뒤)가 셸에 붙을지를 맞게 고른다.
     * 시작할 때도 한 번 묻는다.
     *
     * @param m 모니터 module
     */
    public void follow(Monitor m) {
        if (following) return;
        following = true;
        boolean[] was = {m.connected()};
        m.listen(() -> {
            boolean now = m.connected();
            if (now && !was[0]) look(true);
            was[0] = now;
        });
        // 앞 판의 상주가 남았으면 먼저 끝낸다 (같은 줄이라 아래 물음보다 앞이다)
        worker.execute(this::retireLegacy);
        look(false);
    }

    /**
     * 상주가 살아 있는지 묻는다 (일은 뒷 스레드). 지금 APK 의 상주가 떠 있으면 무선 디버깅 스스로 끄기에 알린다:
     * 상주가 이미 떠 있으면 셸로 띄울 일이 없어, 띄운 직후만 보면 앱을 다시 띄우거나 설정을 나중에 켠 폰에서 끄지 못한다.
     * 옛 APK 의 상주면 알리지 않는다: 시작 때 {@link #ensure} 가 새것을 띄우고 그때 알린다.
     *
     * @param plugged 모니터가 꽂혀서 묻는다 (아니면 Pocketop 시작)
     */
    private void look(boolean plugged) {
        String why = plugged ? "모니터 꽂힘" : "Pocketop 시작";
        worker.execute(() -> {
            WorkerDoor.Reply who = call(WorkerRequest.of(WorkerVerb.WHO));
            Log.i(TAG, why + ": 일꾼 상주 " + (who.ok() ? "있음" : "없음 (" + who.why() + ")"));
            if (current(who, apk())) io.github.gjaku1031.pocketop.pacesetter.WirelessAutoOff.of(app).found(plugged);
        });
    }

    /**
     * 상주가 떠 있게 한다 (아무 스레드, 일은 뒷 스레드): 문이 답하고 지금 APK 의 것이면 셸에 붙지 않는다. 아니면 셸로 띄우고 문이 열리기를 기다린다.
     * 셸에 붙지 못하면(페어링 안 됨·무선 디버깅 꺼짐) 조르지 않고 로그 한 줄.
     *
     * @param why 로그에 적는 계기
     */
    public void ensure(String why) {
        if (quitting || ending || !use()) return;
        worker.execute(() -> {
            if (quitting || ending || !use()) return;
            if (current(call(WorkerRequest.of(WorkerVerb.WHO)), apk())) {
                Log.i(TAG, why + ": 일꾼 상주가 떠 있음 (셸에 붙지 않음)");
                return;
            }
            boolean replace = stuck;
            PhoneCommand.Result r = PhoneCommand.run(app, WorkerShell.launch(replace, apk(), app.getPackageName(), android.os.Process.myUid()), SHELL_MS);
            String died = r.ran() ? io.github.gjaku1031.pocketop.pacesetter.EarlyExit.of(r.out()) : null;
            if (died != null) Log.w(TAG, why + ": 일꾼 상주를 " + died);
            if (replace) Log.i(TAG, why + ": 멈춘 일꾼 상주를 내리고 새로 띄움");
            if (!r.ran()) {
                Log.i(TAG, why + ": 일꾼 상주를 띄우지 못함 — " + r.why());
                // 스스로 끈 동안이면 켜서 다시 띄운다 (무선 디버깅이 켜져 있으면 할 일이 없다)
                io.github.gjaku1031.pocketop.pacesetter.WirelessAutoOff.of(app).needShell("일꾼 상주 · " + why);
                return;
            }
            // 셸로 띄웠다: 인자가 달라 새것이 앞 판 상주를 내렸다. 앞 판 토큰은 쓸 일이 없다
            prefs.edit().remove(LEGACY_TOKEN).apply();
            for (int i = 0; i < WAIT_TRIES; i++) {
                if (current(call(WorkerRequest.of(WorkerVerb.WHO)), apk())) {
                    Log.i(TAG, why + ": 일꾼 상주를 띄움");
                    // 셸로 띄운 직후 한 번: 설정이 켜져 있으면 조금 뒤 무선 디버깅을 끌지 본다 (door-narrow 3)
                    io.github.gjaku1031.pocketop.pacesetter.WirelessAutoOff.of(app).launched();
                    return;
                }
                try { Thread.sleep(WAIT_MS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
            }
            Log.w(TAG, why + ": 일꾼 상주를 띄웠으나 문이 답하지 않음 (logcat " + TAG + ")");
        });
    }

    /**
     * 지금 APK 의 일꾼 상주가 문에서 답하는가 (뒷 스레드, 막힌다). 무선 디버깅 스스로 끄기가 끄기 전에 본다.
     *
     * @return 답한다
     */
    public boolean answers() { return current(call(WorkerRequest.of(WorkerVerb.WHO)), apk()); }

    /**
     * {@link WorkerVerb#WHO} 의 답이 지금 APK 의 상주인가.
     *
     * @param who 답
     * @param apk 지금 APK 경로
     * @return 지금 것이다 (다시 띄울 까닭이 없다)
     */
    static boolean current(WorkerDoor.Reply who, String apk) { return who.ok() && who.out().equals(apk); }

    /**
     * 상주를 끝낸다 (뒷 스레드, 막힌다): 문으로 {@link WorkerVerb#QUIT}. 바쁘면 조금 쉬고 한 번 더, 그래도 끝내지 못하면 셸로 내린다(셸 uid 라 두면 계속 돈다). 듣는 것이 없으면 할 일이 없다.
     * 기준 화면 쪽이 상주로 강제 지정을 푼 뒤에 부른다 ({@code MonitorPacesetter} 의 뒷 스레드, 리뷰 B1·R2).
     *
     * @param why 로그에 적는 계기
     * @return 로그 한 줄
     */
    @NotShown("로그")
    public String quit(String why) {
        int port = DoorAuth.readPort(WorkerDoor.PORT_FILE);
        WorkerDoor.Reply q = WorkerDoor.call(port, side(), WorkerRequest.of(WorkerVerb.QUIT));
        if (q.busy()) {
            try { Thread.sleep(QUIT_RETRY_MS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            q = WorkerDoor.call(port, side(), WorkerRequest.of(WorkerVerb.QUIT));
        }
        seen(false);
        String line;
        if (q.ok()) line = "일꾼 상주를 끝냄";
        else if (!q.reached()) line = "일꾼 상주 없음 (" + q.why() + ")";   // 듣는 것이 없다: 내릴 것도 없다
        else {
            // 듣고는 있는데 끝내지 못했다 (계속 바쁨 등): 셸 uid 라 두면 계속 돈다
            PhoneCommand.Result r = PhoneCommand.cleanUp(app, WorkerShell.stop(apk()), SHELL_MS);
            line = "일꾼 상주를 셸로 내림 (" + q.why() + ") → " + (r.ran() ? r.out().trim() : r.why());
        }
        Log.i(TAG, why + ": " + line);
        return line;
    }

    /**
     * Pocketop 종료 (뒷 스레드, 막힌다): 이 뒤로는 띄우지도 맡기지도 않고 {@link #quit}. 기준 화면 풀기가 끝난 뒤에, 같은 뒷 스레드에서 부른다
     * ({@code MonitorPacesetter#releaseForQuit}).
     *
     * @return 로그 한 줄
     */
    public String stopForQuit() {
        quitting = true;
        alive = false;
        return quit("Pocketop 종료");
    }
}
