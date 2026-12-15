package io.github.gjaku1031.pocketop.memory;

import android.content.Context;
import android.util.Log;

import io.github.gjaku1031.pocketop.pacesetter.Monitor;
import io.github.gjaku1031.pocketop.pacesetter.PhoneCommand;
import io.github.gjaku1031.pocketop.text.NotShown;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * 모니터를 쓰는 동안 폰 메모리를 Pocketop 에 몰아준다 (#312): 모니터가 꽂힐 때 한 번, 꽂혀 있는 동안 {@link #PERIOD_MIN}분마다
 * Pocketop 의 셸 권한({@link PhoneCommand}, 무선 디버깅)으로 {@code am kill-all} ({@link MemoryTrim}).
 * 셸 권한이 없으면(페어링 안 됨·무선 디버깅 꺼짐) 조르지 않고 로그 한 줄로 건너뛴다.
 * <p>
 * 본체와 닿는 곳은 {@link #follow} 하나 ({@code PocketopService} 가 부른다): 모니터 module 의 꽂힘·빠짐을 듣는다 (#353, Activity 가 없어도).
 * 이 기능을 없앨 땐 이 패키지와 그 호출만 지운다.
 * 프로세스에 하나 ({@link #of}). 일은 스레드 하나("pocketop-memory")에서 한다. 로그 태그 {@value #TAG}.
 */
public final class MemoryKeeper {
    public static final String TAG = "PocketopMemory";
    static final long PERIOD_MIN = 30;
    /** 모니터가 꽂힌 뒤 정리까지: 기준 화면 걸기(같은 adb 길)와 첫 그리기가 먼저 자리 잡게 */
    static final long FIRST_DELAY_SEC = 10;
    /** 셸 전체 (adb 붙기 + 정리 + 쉼) 상한 */
    static final long SHELL_MS = 30_000;

    private static MemoryKeeper instance;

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
    /** 붙어 있는 동안의 주기 일 (null = 떨어짐) */
    private ScheduledFuture<?> timer;
    private int runs;
    private boolean following;

    private MemoryKeeper(Context c) { app = c.getApplicationContext(); }

    /** 모니터 module 을 듣기 시작한다 (메인 스레드, 여러 번 불러도 한 번) */
    public void follow(Monitor m) {
        if (following) return;
        following = true;
        m.listen(() -> monitor(m.connected()));
        monitor(m.connected());
    }

    /**
     * 모니터가 꽂힘(true)·빠짐(false). 꽂힌 채로 다시 꽂힘이 와도 주기는 그대로 둔다. 아무 스레드에서 불러도 된다
     */
    synchronized void monitor(boolean attached) {
        if (attached == (timer != null)) return;
        if (attached) {
            runs = 0;
            timer = worker.scheduleWithFixedDelay(this::trim, FIRST_DELAY_SEC, TimeUnit.MINUTES.toSeconds(PERIOD_MIN), TimeUnit.SECONDS);
            Log.i(TAG, "모니터 꽂힘: " + FIRST_DELAY_SEC + "초 뒤, 그 뒤 " + PERIOD_MIN + "분마다 뒤 앱 정리");
        } else {
            timer.cancel(false);
            timer = null;
            Log.i(TAG, "모니터 빠짐: 뒤 앱 정리 멈춤");
        }
    }

    @NotShown("로그")
    private static String reason(int run) { return run == 0 ? "모니터 붙음" : PERIOD_MIN + "분 주기"; }

    /** 뒷 스레드 */
    private void trim() {
        String why;
        synchronized (this) {
            if (timer == null) return;
            why = reason(runs++);
        }
        try {
            PhoneCommand.Result r = PhoneCommand.run(app, MemoryTrim.COMMAND, SHELL_MS);
            if (!r.ran()) { Log.i(TAG, "kill-all 건너뜀 (" + why + "): " + r.why()); return; }
            MemoryTrim.Result m = MemoryTrim.parse(r.out());
            Log.i(TAG, m != null ? MemoryTrim.describe(why, m) : "kill-all (" + why + "): MemAvailable 을 못 읽음 — " + r.out().trim());
        } catch (RuntimeException e) {
            // 주기 일은 예외가 나면 다음 차례가 취소된다: 삼키고 로그만
            Log.w(TAG, "kill-all 실패 (" + why + ")", e);
        }
    }
}
