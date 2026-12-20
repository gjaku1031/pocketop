package io.github.gjaku1031.pocketop;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;

/**
 * 앱을 내렸다 다시 연다. 다른 프로세스({@code :restart})에 빈 화면으로 떠서 앱의 프로세스를 끝내고 {@link PocketopActivity} 를 연다.
 * 앱이 죽은 뒤에 알람으로 여는 길은 안드로이드가 막는다: 보이는 화면이 없는 앱은 화면을 열 수 없다. 이 화면이 보이는 동안 연다 (F-59).
 */
public final class RestartActivity extends Activity {
    private static final String PID = "pid";
    /** 이 화면이 뜨지 못했을 때(앱이 앞에 없으면 막힌다) 앱이 스스로 끝나기까지. 그때는 {@link PocketopService} 만 다시 뜬다 */
    private static final long GIVE_UP_MS = 5000;
    /** 끝낸 프로세스를 시스템이 알아챌 때까지. 이르면 새 화면이 죽은 프로세스의 것으로 붙어 같이 닫힌다 */
    private static final long SETTLE_MS = 500;

    /**
     * 지금 프로세스를 끝내고 앱을 다시 연다. 메인 스레드가 아닌 곳에서 부른다. 돌아오지 않는다.
     *
     * @param c 아무 Context
     */
    public static void restart(Context c) {
        c.startActivity(new Intent(c, RestartActivity.class).putExtra(PID, Process.myPid()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        SystemClock.sleep(GIVE_UP_MS);
        Process.killProcess(Process.myPid());
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        int old = getIntent().getIntExtra(PID, 0);
        if (old > 0 && old != Process.myPid()) Process.killProcess(old);
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            startActivity(new Intent(this, PocketopActivity.class).setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
            finish();
        }, SETTLE_MS);
    }

    /** 할 일이 끝난 프로세스를 남기지 않는다 */
    @Override protected void onDestroy() {
        super.onDestroy();
        if (isFinishing()) Process.killProcess(Process.myPid());
    }
}
