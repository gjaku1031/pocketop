package io.github.gjaku1031.pocketop.memory;

import android.app.ActivityManager;
import android.content.Context;
import android.os.SystemClock;
import android.util.Log;

import io.github.gjaku1031.pocketop.pacesetter.Monitor;
import io.github.gjaku1031.pocketop.pacesetter.PhoneCommand;
import io.github.gjaku1031.pocketop.shellworker.ShellWorker;
import io.github.gjaku1031.pocketop.shellworker.WorkerDoor;
import io.github.gjaku1031.pocketop.shellworker.WorkerRequest;
import io.github.gjaku1031.pocketop.shellworker.WorkerVerb;
import io.github.gjaku1031.pocketop.text.NotShown;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * 모니터를 쓰는 동안 폰의 메모리가 모자라면 뒤 앱을 정리한다: {@link #PERIOD_SEC}초마다 남은 메모리를 보고({@link MemoryNeed}), 기준선 아래일 때만
 * Pocketop 의 셸 권한({@link PhoneCommand}, 무선 디버깅)으로 {@code am kill-all} ({@link MemoryTrim}). 넉넉하면 꽂을 때도 하지 않는다.
 * 일꾼 상주가 살아 있으면 그에게 맡기고(ADR-0073), 닿지 않을 때만 셸로 한다.
 * 셸 권한이 없으면(페어링 안 됨·무선 디버깅 꺼짐) 조르지 않고 로그 한 줄로 건너뛴다.
 * <p>
 * 보는 일은 안드로이드에 묻는 것 하나({@code getMemoryInfo})이고, 모니터가 없거나 꺼져 있으면(폰을 재웠을 때) 아예 돌지 않는다. 알람을 쓰지 않아 폰을 깨우지 않는다.
 * <p>
 * 본체와 닿는 곳은 {@link #follow} 하나 ({@code PocketopService} 가 부른다): 모니터 module 을 듣는다 (Activity 가 없어도: 서비스가 모니터 module 에 직접 붙는다).
 * 이 기능을 없앨 땐 이 패키지와 그 호출만 지운다.
 * 프로세스에 하나 ({@link #of}). 일은 스레드 하나("pocketop-memory")에서 한다. 로그 태그 {@value #TAG}.
 */
public final class MemoryKeeper {
    public static final String TAG = "PocketopMemory";
    /** 남은 메모리를 보는 사이. 이보다 갑자기 모자라지는 것은 안드로이드의 lmkd 가 맡는다 */
    static final long PERIOD_SEC = 60;
    /** 모니터가 켜진 뒤 처음 보기까지: 기준 화면 걸기(같은 adb 길)와 첫 그리기가 먼저 자리 잡게 */
    static final long FIRST_DELAY_SEC = 10;
    /** 셸 전체 (adb 붙기 + 정리 + 쉼) 상한 */
    static final long SHELL_MS = 30_000;

    private static MemoryKeeper instance;
    private static volatile MemoryHost host = MemoryHost.NONE;

    /**
     * 이 판이 메모리 정리에 바라는 것을 꽂는다. 꽂지 않으면 {@link MemoryHost#NONE}.
     *
     * @param h 이 판의 것
     */
    public static void use(MemoryHost h) { host = h; }

    /**
     * 프로세스에 하나인 것을 꺼낸다. 처음 부를 때 만든다.
     *
     * @param c 아무 Context. 그 앱 Context 만 쥔다
     * @return 늘 같은 것 (null 아님)
     */
    public static synchronized MemoryKeeper of(Context c) {
        if (instance == null) instance = new MemoryKeeper(c);
        return instance;
    }

    private final Context app;
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "pocketop-memory");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });
    /** 모니터가 켜져 있는 동안의 주기 일 (null = 없거나 꺼짐) */
    private ScheduledFuture<?> timer;
    /** 아래 둘은 뒷 스레드만 만진다 */
    private final MemoryNeed need = new MemoryNeed();
    /** 마지막으로 로그에 적은 결과: 같으면 1분마다 되풀이해 적지 않는다 */
    private MemoryNeed.Look logged;
    private boolean following;

    private MemoryKeeper(Context c) { app = c.getApplicationContext(); }

    /**
     * 모니터 module 을 듣기 시작한다 (메인 스레드, 여러 번 불러도 한 번). 부르는 때 이미 켜져 있으면 곧바로 주기를 건다.
     *
     * @param m 꽂힘·빠짐·켜짐·꺼짐을 알려 줄 모니터 module
     */
    public void follow(Monitor m) {
        if (following) return;
        following = true;
        m.listen(() -> monitor(m.awake()));
        monitor(m.awake());
    }

    /**
     * 모니터가 꽂혀 켜져 있음(true)·빠졌거나 꺼짐(false). 같은 것이 다시 와도 주기는 그대로 둔다. 아무 스레드에서 불러도 된다
     */
    synchronized void monitor(boolean lit) {
        if (lit == (timer != null)) return;
        if (lit) {
            worker.execute(() -> logged = null);   // 꽂을 때마다 처음 본 것을 한 번은 적는다
            timer = worker.scheduleWithFixedDelay(this::look, FIRST_DELAY_SEC, PERIOD_SEC, TimeUnit.SECONDS);
            Log.i(TAG, "모니터 켜짐: 남은 메모리를 " + PERIOD_SEC + "초마다 본다");
        } else {
            timer.cancel(false);
            timer = null;
            Log.i(TAG, "모니터 빠짐·꺼짐: 남은 메모리를 보지 않는다");
        }
    }

    /** {@link #makeRoom} 의 답: 일꾼이 방금 정리했거나 바빠 하지 않았다. 헛일이었던 것이 아니다 */
    public static final int NOT_YET = -2;

    /**
     * 지금 한 번 정리한다: 우분투를 켜거나 돌리는 데 자리가 모자라다. 모니터와 쉬는 시간을 보지 않고, 스스로 정리할 때의 쉬는 시간도 바꾸지 않는다. 얼마나 자주 부를지는 부르는 쪽이 정하고, 일꾼 상주도 1분에 한 번만 받는다.
     * {@link MemoryHost#clearing} 이어도 상주가 있으면 한다: 상주는 남기기로 한 앱을 빼고 쉬는 프로세스만 정리한다
     *
     * @param done 끝나면 뒷 스레드에서 는 메모리 (MB) 를 받는다. 방금 정리해 아직 하지 않았으면 {@link #NOT_YET}, 정리하지 못했으면 그 밖의 음수
     */
    public void makeRoom(java.util.function.IntConsumer done) {
        worker.execute(() -> {
            int gained = -1;
            try {
                gained = trim(forUbuntu());
            } catch (RuntimeException e) {
                Log.w(TAG, "메모리 정리 실패", e);
            }
            done.accept(gained);
        });
    }

    /**
     * 상주가 한 정리의 로그 한 줄.
     *
     * @param why 계기
     * @param w   상주의 답 (닿았다)
     * @return 로그 한 줄
     */
    @NotShown("로그")
    static String byWorker(String why, WorkerDoor.Reply w) {
        if (w.limited()) return "kill-all 건너뜀 (" + why + "): 일꾼 상주가 1분에 한 번만 받음";
        if (w.busy()) return "kill-all 건너뜀 (" + why + "): 일꾼 상주가 앞 일을 하는 중 — 다음에 볼 때";
        if (!w.ok()) return "kill-all 실패 (" + why + ", 일꾼 상주): " + w.why();
        MemoryTrim.Result m = MemoryTrim.parse(w.out());
        return (m != null ? MemoryTrim.describe(why, m) : "kill-all (" + why + "): MemAvailable 을 못 읽음 — " + w.out().trim()) + " · 일꾼 상주";
    }

    /** 뒷 스레드: 남은 메모리를 보고 모자라면 정리한다 */
    private void look() {
        synchronized (this) {
            if (timer == null) return;
        }
        if (host.elsewhere()) {
            logged = null;   // 다시 맡으면 처음 본 것을 적는다
            return;
        }
        try {
            ActivityManager.MemoryInfo m = new ActivityManager.MemoryInfo();
            app.getSystemService(ActivityManager.class).getMemoryInfo(m);
            long available = m.availMem >> 20, line = MemoryNeed.lineMb(m.totalMem >> 20, m.threshold >> 20), now = SystemClock.elapsedRealtime();
            MemoryNeed.Look look = MemoryNeed.with(need.look(available, line, now), host);
            if (look != logged) Log.i(TAG, seen(look, available, line, m.threshold >> 20, need.restMin(now)));
            logged = look;
            if (look == MemoryNeed.Look.TRIM) rest(trim(why(line)));
        } catch (RuntimeException e) {
            // 주기 일은 예외가 나면 다음 차례가 취소된다: 삼키고 로그만. 같은 예외를 1분마다 되풀이하지 않게 쉰다
            need.failed(SystemClock.elapsedRealtime());
            Log.w(TAG, "메모리 정리 실패", e);
        }
    }

    /**
     * 본 것의 로그 한 줄.
     *
     * @param look      본 결과
     * @param available 남은 메모리 (MB)
     * @param line      기준선 (MB)
     * @param android   안드로이드의 저메모리 선 (MB)
     * @param restMin   쉬는 시간이 남은 분
     * @return 로그 한 줄
     */
    @NotShown("로그")
    static String seen(MemoryNeed.Look look, long available, long line, long android, long restMin) {
        String s = "남은 메모리 " + available + "MB, 기준 " + line + "MB (안드로이드의 선 " + android + "MB): ";
        switch (look) {
            case ENOUGH: return s + "넉넉해 정리하지 않음";
            case RESTING: return s + "모자라지만 앞 정리 뒤 쉬는 중, " + restMin + "분 남음";
            case ELSEWHERE: return s + "모자라지만 다른 기능이 뒤 앱을 끄고 있어 정리하지 않음";
            default: return s + "모자라 정리함";
        }
    }

    @NotShown("로그")
    private static String forUbuntu() { return "우분투의 자리가 모자람"; }

    @NotShown("로그")
    private static String why(long line) { return "기준 " + line + "MB"; }

    /** 뒷 스레드: 정리한다. 돌려주는 것은 {@link #makeRoom} 의 답. 얼마나 늘었는지 못 읽었으면 늘지 않은 것으로 본다 */
    private int trim(String why) {
        // 일꾼 상주가 살아 있으면 그에게 (ADR-0073): 무선 디버깅에 붙지 않는다. 닿지 않을 때만 셸 길
        WorkerDoor.Reply w = ShellWorker.of(app).call(WorkerRequest.of(WorkerVerb.TRIM));
        if (w.reached()) {
            Log.i(TAG, byWorker(why, w));
            if (w.limited() || w.busy()) return NOT_YET;   // 하지 않았다: 다음에 볼 때 다시
            return w.ok() ? gained(w.out()) : -1;
        }
        if (host.clearing()) return -1;   // 셸 길의 정리는 남기기로 한 앱을 가리지 못한다
        PhoneCommand.Result r = PhoneCommand.run(app, MemoryTrim.COMMAND, SHELL_MS);
        MemoryTrim.Result m = MemoryTrim.parse(r.out());
        if (!r.ran()) Log.i(TAG, "kill-all 건너뜀 (" + why + "): " + r.why());
        else Log.i(TAG, m != null ? MemoryTrim.describe(why, m) : "kill-all (" + why + "): MemAvailable 을 못 읽음 — " + r.out().trim());
        return r.ran() ? gained(r.out()) : -1;
    }

    private static int gained(String out) {
        MemoryTrim.Result m = MemoryTrim.parse(out);
        return m == null ? 0 : (int) Math.max(0, m.gainedMb());
    }

    /** 스스로 정리한 뒤 얼마나 쉴지 정한다. gainedMb 는 {@link #trim} 의 답 */
    private void rest(int gainedMb) {
        if (gainedMb == NOT_YET) return;
        long now = SystemClock.elapsedRealtime();
        if (gainedMb < 0) need.failed(now);
        else need.trimmed(gainedMb, now);
        Log.i(TAG, "다음 정리는 빨라도 " + need.restMin(now) + "분 뒤");
    }
}
