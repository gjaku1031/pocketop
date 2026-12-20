package io.github.gjaku1031.pocketop;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

import io.github.gjaku1031.pocketop.session.PocketopOff;

/**
 * 앱 업데이트(MY_PACKAGE_REPLACED)·폰 재부팅(BOOT_COMPLETED) 뒤 PocketopService 를 다시 띄운다.
 * 화면을 열지 않아도 세션(터미널)이 다시 선다 (#28). 종료 타일로 껐으면 띄우지 않는다 (꺼둠 표시 {@link PocketopOff}, #496).
 * 이것이 빠지는 경우(설치 타이밍)는 {@link WatchdogJob} 이 받친다 (#65).
 * targetSdk 28 이라 백그라운드 포그라운드 서비스 시작 제한(API 31+)·FGS 타입 요구(API 34+)를 받지 않는다:
 * targetSdk 를 올리면 여기서 startForegroundService 가 막히는지 다시 봐야 한다.
 */
public class AutoStartReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent intent) {
        String a = intent.getAction();
        // 설정에서 자동 시작을 껐거나(#18) 종료 타일로 껐으면(#496) Pocketop 을 열 때만 돈다
        boolean auto = io.github.gjaku1031.pocketop.settings.PocketopSettings.autoStart(c), off = PocketopOff.isOff(c);
        if (!Watchdog.startOnBroadcast(a, auto, off)) {
            if (Watchdog.BOOT.equals(a) || Watchdog.UPDATE.equals(a)) Log.i(PocketopService.TAG, "자동 시작 안 함 (" + (off ? "종료 타일로 꺼 둠" : "자동 시작 꺼짐") + "): " + a);
            return;
        }
        Log.i(PocketopService.TAG, "자동 시작: " + a);
        // 사용자가 앱을 열 때까지 wake lock 은 잡히지 않는다 (KeepAwake)
        PocketopService.start(c);
        WatchdogJob.schedule(c);
        // 업데이트 땐 설치 마무리가 방금 띄운 프로세스를 한 번 더 죽일 수 있다: 몇 초 뒤 다시 확인 (#65)
        if (Watchdog.recheckAfter(a)) WatchdogJob.scheduleRecheck(c);
    }
}
