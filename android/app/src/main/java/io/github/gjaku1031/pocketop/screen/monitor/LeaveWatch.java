package io.github.gjaku1031.pocketop.screen.monitor;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;

import io.github.gjaku1031.pocketop.capability.Api;

/**
 * 사람이 홈이나 최근 앱으로 나가기 시작한 것을 듣는다. 쓸어 올리기가 시작되면 홈 앱이, 단추를 누르면 안드로이드가 방송으로 알린다.
 * 포커스가 옮겨 가기 전에 오고, 우리 화면이 맨 앞에서 내려갔다는 부름은 움직임이 끝난 뒤에야 온다 (F-200, UPSTREAM.md U-65)
 */
public final class LeaveWatch {
    private LeaveWatch() {}

    /**
     * 듣기 시작한다. 부름은 메인 스레드로 온다.
     *
     * @param c       화면
     * @param leaving 나가기 시작했을 때 할 일
     * @return 그만 들을 때 부를 것
     */
    @android.annotation.SuppressLint("UnspecifiedRegisterReceiverFlag")   // 안드로이드 12 까지는 그 표시가 없다
    @SuppressWarnings("deprecation")   // 보내는 것만 막혔다. 듣는 것은 된다 (안드로이드 17)
    public static Runnable listen(Context c, Runnable leaving) {
        BroadcastReceiver r = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent i) {
                String why = i.getStringExtra("reason");
                if ("homekey".equals(why) || "recentapps".equals(why)) leaving.run();
            }
        };
        IntentFilter f = new IntentFilter(Intent.ACTION_CLOSE_SYSTEM_DIALOGS);
        if (Api.android13()) c.registerReceiver(r, f, Context.RECEIVER_EXPORTED);
        else c.registerReceiver(r, f);
        return () -> c.unregisterReceiver(r);
    }
}
