package io.github.gjaku1031.pocketop;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.util.Log;

import io.github.gjaku1031.pocketop.session.PocketopOff;

/**
 * Pocketop 이 꺼진 채 남지 않게 하는 JobScheduler 작업. 주기 작업(15분, 재부팅·업데이트 뒤에도 남음)과
 * 업데이트 직후 한 번 더 확인하는 일회성 작업 두 가지. 판단은 {@link Watchdog}.
 * force-stop 은 막지 못한다 (작업이 돌지 않음): 폰에서 am force-stop 을 쓰지 않는다 (docs/agents/team.md).
 * wake lock 은 여기서 정하지 않는다 ({@code PocketopService}). targetSdk 28 이라 여기서 startForegroundService 가 막히지 않는다.
 */
public class WatchdogJob extends JobService {
    static final int PERIODIC_ID = 6501;
    static final int RECHECK_ID = 6502;
    private static final long PERIOD_MS = 15 * 60 * 1000L;   // JobScheduler 최소 주기
    private static final long RECHECK_DELAY_MS = 10 * 1000L;

    /**
     * 주기 작업을 예약한다. 같은 주기·persisted 로 이미 있으면 그대로 둔다 (다시 예약하면 주기가 처음부터 다시 센다).
     * 주기나 조건을 바꾼 빌드로 업데이트하면 예전 작업이 남아 있으므로, 다르면 새 설정으로 다시 예약한다.
     */
    static void schedule(Context c) {
        JobScheduler js = c.getSystemService(JobScheduler.class);
        JobInfo want = new JobInfo.Builder(PERIODIC_ID, new ComponentName(c, WatchdogJob.class))
                .setPeriodic(PERIOD_MS)
                .setPersisted(true)   // 재부팅 뒤에도 남긴다 (RECEIVE_BOOT_COMPLETED 권한 필요)
                .build();
        JobInfo have = js.getPendingJob(PERIODIC_ID);
        if (have != null && have.getIntervalMillis() == want.getIntervalMillis()
                && have.isPersisted() == want.isPersisted()) return;
        int r = js.schedule(want);
        Log.i(PocketopService.TAG, "감시 작업 예약 " + (r == JobScheduler.RESULT_SUCCESS ? "됨" : "실패"));
    }

    /** 몇 초 뒤 한 번 더 확인 (업데이트 설치 마무리 kill 대비) */
    static void scheduleRecheck(Context c) {
        c.getSystemService(JobScheduler.class).schedule(
                new JobInfo.Builder(RECHECK_ID, new ComponentName(c, WatchdogJob.class))
                        .setMinimumLatency(RECHECK_DELAY_MS)
                        .setOverrideDeadline(RECHECK_DELAY_MS * 3)
                        .build());
    }

    @Override public boolean onStartJob(JobParameters params) {
        // 자동 시작을 껐으면 감시 작업도 Pocketop 을 스스로 띄우지 않는다. 예약은 그대로 둔다: 다시 켜면 다음 주기부터 돈다.
        // 종료 타일로 껐으면 작업을 취소했지만, 취소 전에 줄 선 것이 돌아도 꺼둠 표시가 막는다
        Context c = getApplicationContext();
        boolean off = PocketopOff.isOff(c);
        Watchdog.Action a = Watchdog.decide(io.github.gjaku1031.pocketop.settings.PocketopSettings.autoStart(c), off, PocketopService.isRunning());
        Log.i(PocketopService.TAG, "감시 작업 " + params.getJobId() + ": " + a + (off ? " (종료 타일로 꺼 둠)" : ""));
        if (a == Watchdog.Action.START_SERVICE) PocketopService.start(c);
        return false;
    }

    /**
     * 종료 타일: 주기 작업과 한 번 더 확인을 지운다. Pocketop 화면이 열리면 PocketopService.onCreate 가 다시 예약한다.
     *
     * @param c 아무 Context
     */
    public static void cancel(Context c) {
        JobScheduler js = c.getSystemService(JobScheduler.class);
        js.cancel(PERIODIC_ID);
        js.cancel(RECHECK_ID);
    }

    /** false: 시스템이 작업을 멈춰도 다시 돌리지 않는다 (주기 작업은 다음 주기에 또 돈다) */
    @Override public boolean onStopJob(JobParameters params) { return false; }
}
