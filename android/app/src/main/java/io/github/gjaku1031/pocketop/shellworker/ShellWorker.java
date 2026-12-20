package io.github.gjaku1031.pocketop.shellworker;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import io.github.gjaku1031.pocketop.connectrace.DoorAuth;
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
 * 설정 '무선 디버깅 쓰기' 를 끄면 문으로 끝내라고 하고 더 맡기지 않는다. 프로세스에 하나 ({@link #of}), 메인 프로세스에서만. 로그 태그 {@value #TAG}.
 */
@NotShown("로그")
public final class ShellWorker {
    public static final String TAG = "PocketopWorker";
    /** 이 기기의 토큰을 두는 곳 */
    static final String PREFS = "pocketop-shell-worker";
    private static final String TOKEN = "token";
    private static final long SHELL_MS = 20_000;
    /** 띄운 뒤 문이 열리기를 기다리는 횟수와 간격 */
    private static final int WAIT_TRIES = 6;
    private static final long WAIT_MS = 500;

    @android.annotation.SuppressLint("StaticFieldLeak")   // 쥐고 있는 것은 앱 Context 다
    private static ShellWorker instance;

    /**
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
    private boolean following;

    private ShellWorker(Context c) {
        app = c.getApplicationContext();
        prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** 문의 토큰. 없으면 만든다 (아무 스레드) */
    private synchronized String token() {
        String t = prefs.getString(TOKEN, null);
        if (t == null) {
            t = DoorAuth.newToken();
            prefs.edit().putString(TOKEN, t).apply();
        }
        return t;
    }

    private String apk() { return app.getApplicationInfo().sourceDir; }
    private boolean use() { return PocketopSettings.wirelessUse(app); }

    /**
     * 상주가 살아 있다고 보는가: 마지막으로 문에 물었을 때 닿았다. 싸다 (메인 스레드에서도 부른다). 맞지 않을 수 있다: 맡겨 보다 닿지 않으면 바로 false 가 되고,
     * 부른 쪽은 셸 길로 간다.
     *
     * @return 살아 있다고 본다
     */
    public boolean alive() { return alive && use() && !quitting; }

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
    }

    /**
     * 상주에게 일 하나를 맡긴다. 막히며 돈다: 뒷 스레드에서만.
     *
     * @param r 부탁
     * @return 답. 상주에 닿지 못했거나 맡기지 않을 때(무선 디버깅 쓰기 끔, Pocketop 종료 중)는 {@link WorkerDoor.Reply#reached} 가 false: 셸 길로 간다
     */
    public WorkerDoor.Reply call(WorkerRequest r) {
        if (quitting || !use()) return WorkerDoor.Reply.unreached("맡기지 않음");
        WorkerDoor.Reply reply = WorkerDoor.call(DoorAuth.readPort(WorkerDoor.PORT_FILE), token(), r);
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
            if (now && !was[0]) look("모니터 꽂힘");
            was[0] = now;
        });
        look("Pocketop 시작");
    }

    private void look(String why) {
        worker.execute(() -> {
            WorkerDoor.Reply who = call(WorkerRequest.of(WorkerVerb.WHO));
            Log.i(TAG, why + ": 일꾼 상주 " + (who.ok() ? "있음" : "없음 (" + who.why() + ")"));
        });
    }

    /**
     * 상주가 떠 있게 한다 (아무 스레드, 일은 뒷 스레드): 문이 답하고 지금 APK 의 것이면 셸에 붙지 않는다. 아니면 셸로 띄우고 문이 열리기를 기다린다.
     * 셸에 붙지 못하면(페어링 안 됨·무선 디버깅 꺼짐) 조르지 않고 로그 한 줄.
     *
     * @param why 로그에 적는 계기
     */
    public void ensure(String why) {
        if (quitting || !use()) return;
        worker.execute(() -> {
            if (quitting || !use()) return;
            if (current(call(WorkerRequest.of(WorkerVerb.WHO)), apk())) {
                Log.i(TAG, why + ": 일꾼 상주가 떠 있음 (셸에 붙지 않음)");
                return;
            }
            PhoneCommand.Result r = PhoneCommand.run(app, WorkerShell.launch(apk(), token(), android.os.Process.myUid()), SHELL_MS);
            if (!r.ran()) { Log.i(TAG, why + ": 일꾼 상주를 띄우지 못함 — " + r.why()); return; }
            for (int i = 0; i < WAIT_TRIES; i++) {
                if (current(call(WorkerRequest.of(WorkerVerb.WHO)), apk())) { Log.i(TAG, why + ": 일꾼 상주를 띄움"); return; }
                try { Thread.sleep(WAIT_MS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
            }
            Log.w(TAG, why + ": 일꾼 상주를 띄웠으나 문이 답하지 않음 (logcat " + TAG + ")");
        });
    }

    /**
     * {@link WorkerVerb#WHO} 의 답이 지금 APK 의 상주인가.
     *
     * @param who 답
     * @param apk 지금 APK 경로
     * @return 지금 것이다 (다시 띄울 까닭이 없다)
     */
    static boolean current(WorkerDoor.Reply who, String apk) { return who.ok() && who.out().equals(apk); }

    /**
     * 설정 '무선 디버깅 쓰기' 가 바뀌었다 (메인 스레드). 끄면 상주를 문으로 끝낸다(셸 uid 라 두면 계속 돈다). 문이 답하지 않으면 셸로 내린다.
     * 켜면 {@link #ensure}.
     */
    public void useChanged() {
        if (use()) { ensure("무선 디버깅 쓰기"); return; }
        worker.execute(() -> {
            WorkerDoor.Reply q = WorkerDoor.call(DoorAuth.readPort(WorkerDoor.PORT_FILE), token(), WorkerRequest.of(WorkerVerb.QUIT));
            seen(false);
            if (q.reached()) { Log.i(TAG, "무선 디버깅 쓰지 않음: 일꾼 상주를 끝냄"); return; }
            PhoneCommand.Result r = PhoneCommand.cleanUp(app, WorkerShell.stop(apk()), SHELL_MS);
            Log.i(TAG, "무선 디버깅 쓰지 않음: 일꾼 상주 내리기 → " + (r.ran() ? r.out().trim() : r.why()));
        });
    }

    /**
     * Pocketop 종료 (아무 스레드, 막힌다): 이 뒤로는 띄우지도 맡기지도 않고, 상주를 문으로 끝낸다. 기준 화면 풀기가 끝난 뒤에 부른다
     * (풀기도 상주에게 맡긴다).
     *
     * @return 로그 한 줄
     */
    public String stopForQuit() {
        WorkerDoor.Reply q = WorkerDoor.call(DoorAuth.readPort(WorkerDoor.PORT_FILE), token(), WorkerRequest.of(WorkerVerb.QUIT));
        quitting = true;
        alive = false;
        return q.reached() ? "일꾼 상주를 끝냄" : "일꾼 상주 없음 (" + q.why() + ")";
    }
}
