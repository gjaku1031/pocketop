package io.github.gjaku1031.pocketop;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

import io.github.gjaku1031.pocketop.appstop.DesktopOnly;
import io.github.gjaku1031.pocketop.cpulimit.CpuChoice;
import io.github.gjaku1031.pocketop.session.PocketopOff;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * 앱 업데이트(MY_PACKAGE_REPLACED)·폰 재부팅(BOOT_COMPLETED) 뒤 PocketopService 를 다시 띄운다.
 * 화면을 열지 않아도 세션(터미널)이 다시 선다. 종료 타일로 껐으면 띄우지 않는다 (꺼둠 표시 {@link PocketopOff}).
 * 이것이 빠지는 경우(설치 타이밍)는 {@link WatchdogJob} 이 받친다.
 * targetSdk 28 이라 백그라운드 포그라운드 서비스 시작 제한(API 31+)·FGS 타입 요구(API 34+)를 받지 않는다:
 * targetSdk 를 올리면 여기서 startForegroundService 가 막히는지 다시 봐야 한다.
 */
public class AutoStartReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent intent) {
        String a = intent.getAction();
        // 설정에서 자동 시작을 껐거나 종료 타일로 껐으면 Pocketop 을 열 때만 돈다
        boolean auto = io.github.gjaku1031.pocketop.settings.PocketopSettings.autoStart(c), off = PocketopOff.isOff(c);
        if (!Watchdog.startOnBroadcast(a, auto, off)) {
            if (Watchdog.BOOT.equals(a) || Watchdog.UPDATE.equals(a)) {
                Log.i(PocketopService.TAG, "자동 시작 안 함 (" + (off ? "종료 타일로 꺼 둠" : "자동 시작 꺼짐") + "): " + a);
                giveBack();
            }
            return;
        }
        Log.i(PocketopService.TAG, "자동 시작: " + a);
        // 사용자가 앱을 열 때까지 wake lock 은 잡히지 않는다 (KeepAwake)
        PocketopService.start(c);
        WatchdogJob.schedule(c);
        // 업데이트 땐 설치 마무리가 방금 띄운 프로세스를 한 번 더 죽일 수 있다: 몇 초 뒤 다시 확인
        if (Watchdog.recheckAfter(a)) WatchdogJob.scheduleRecheck(c);
    }

    /** 데스크탑 전용 모드가 막아 둔 앱과 켜 둔 절전 모드는 Pocketop 을 띄우지 않기로 했어도 되돌리거나 알린다: 두면 그 앱의 알림이 계속 오지 않고, 폰이 느린 채로 남는다 */
    private void giveBack() {
        PendingResult wait = goAsync();
        AtomicInteger left = new AtomicInteger(2);
        Runnable one = () -> { if (left.decrementAndGet() == 0) wait.finish(); };
        DesktopOnly only = DesktopOnly.get();
        CpuChoice cpu = CpuChoice.get();
        if (only == null || !only.giveBack(one)) one.run();
        if (cpu == null || !cpu.giveBack(one)) one.run();
    }
}
