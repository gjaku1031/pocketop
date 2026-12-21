package io.github.gjaku1031.pocketop.session;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;

/**
 * 폰의 시간대가 바뀜. 안드로이드가 이 방송보다 먼저 프로세스의 {@code TimeZone.getDefault()} 를 새 값으로 바꾼다.
 * 여름 시간이 시작되고 끝나는 것은 시간대가 바뀌는 것이 아니라 여기 오지 않는다: 시각을 그릴 때마다 시간대가 셈한다
 */
public final class TimeZoneWatch {
    private TimeZoneWatch() { }

    /**
     * 시간대가 바뀔 때마다 메인 스레드에서 changed 를 부르게 건다 ({@code PocketopService}·폰 화면 위젯).
     *
     * @param c       receiver 를 걸 Context. 돌려준 것을 부를 때까지 쥔다
     * @param changed 바뀐 뒤 할 일 (메인 스레드, 길면 스레드를 따로 띄운다)
     * @return 부르면 그만 듣는다 (한 번만)
     */
    public static Runnable on(Context c, Runnable changed) {
        BroadcastReceiver r = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) { changed.run(); }
        };
        c.registerReceiver(r, new IntentFilter(Intent.ACTION_TIMEZONE_CHANGED));
        return () -> c.unregisterReceiver(r);
    }
}
