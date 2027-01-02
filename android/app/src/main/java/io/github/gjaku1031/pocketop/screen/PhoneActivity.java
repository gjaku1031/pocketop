package io.github.gjaku1031.pocketop.screen;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.Context;
import android.util.Log;

import io.github.gjaku1031.pocketop.screen.monitor.PhoneFront;

/**
 * 폰에 뜨는 우리 화면의 바탕. 어느 화면이 앞에 있는지를 {@link #FRONT} 에 모은다: 모니터 창은 PocketopActivity 가 띄우지만, 안드로이드 17 이
 * 띄워도 되는지 보는 포커스는 태스크의 것이라 그 위에 권한 화면이나 가이드가 떠 있어도 된다 (F-200)
 */
public abstract class PhoneActivity extends Activity {
    /** 우리 화면 가운데 앞에 있는 것. 메인 스레드 전용 */
    protected static final PhoneFront<PhoneActivity> FRONT = new PhoneFront<>();
    /** 우리 화면이 마지막으로 앞에 온 시각 (uptime ms) */
    protected static long resumedAt;
    /** 손가락이 폰의 우리 화면에 마지막으로 닿아 있던 시각 (uptime ms) */
    protected static long fingerAt;
    /** 안드로이드가 우리 화면을 누르던 손가락을 가져갔을 때 할 일: 홈이나 최근 앱으로, 또는 뒤로 쓸기 시작했다. 없으면 null */
    protected static Runnable onSwipe;

    @Override
    protected void onResume() {
        super.onResume();
        FRONT.resumed(this);
        resumedAt = android.os.SystemClock.uptimeMillis();
    }

    @Override
    protected void onPause() {
        FRONT.paused(this);
        super.onPause();
    }

    @Override
    public void onTopResumedActivityChanged(boolean top) {
        super.onTopResumedActivityChanged(top);
        FRONT.top(this, top);
    }

    @Override
    public boolean dispatchTouchEvent(android.view.MotionEvent e) {
        fingerAt = android.os.SystemClock.uptimeMillis();
        if (e.getActionMasked() == android.view.MotionEvent.ACTION_CANCEL && onSwipe != null) onSwipe.run();
        return super.dispatchTouchEvent(e);
    }

    @Override
    public void onWindowFocusChanged(boolean has) {
        super.onWindowFocusChanged(has);
        FRONT.focus(this, has);
    }

    /**
     * 이 화면이 든 태스크를 그대로 맨 앞으로 부른다: 위에 뜬 화면을 닫지 않는다.
     *
     * @return 불렀으면 true. 안드로이드가 거절했으면 false
     */
    protected boolean taskToFront() {
        try {
            for (ActivityManager.AppTask t : ((ActivityManager) getSystemService(Context.ACTIVITY_SERVICE)).getAppTasks()) {
                if (t.getTaskInfo().taskId != getTaskId()) continue;
                t.moveToFront();
                return true;
            }
        } catch (RuntimeException e) {
            Log.w("Pocketop", "태스크를 앞으로 부르지 못함", e);
        }
        return false;
    }
}
