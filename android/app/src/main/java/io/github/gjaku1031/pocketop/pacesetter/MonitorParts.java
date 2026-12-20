package io.github.gjaku1031.pocketop.pacesetter;

import android.annotation.SuppressLint;
import android.content.Context;

/**
 * 프로세스에 하나인 모니터 module·기준 화면 일꾼·도는 주사율을 쥔다 ({@link MonitorFeed#of}·{@link MonitorPacesetter#of}·{@link ActualRefreshFeed#of}).
 * 처음 부를 때 만든다: {@code :wayland} 프로세스는 부르지 않아 만들지 않는다. 메인 스레드에서만.
 * <p>
 * 앱(조립)이 쥐지 않고 이 패키지가 쥐는 까닭: 셋을 만드는 데 이 패키지의 것만 든다. 기능이 위의 {@code PocketopApp} 을 몰라도 된다 (docs/layers.md 꼴 2).
 */
final class MonitorParts {
    @SuppressLint("StaticFieldLeak")   // 쥐는 것은 앱 Context 로 만든 것이다
    private static MonitorFeed monitor;
    @SuppressLint("StaticFieldLeak")
    private static MonitorPacesetter pacesetter;
    private static ActualRefreshFeed actualRefresh;

    private MonitorParts() {}

    /**
     * 모니터 module 은 기준 화면 상태를 듣고, 기준 화면 일꾼은 모니터가 꽂혔는지를 듣는다: 둘을 한 번에 만들어 잇는다.
     *
     * @param c 아무 Context (앱의 것으로 바꿔 쓴다)
     */
    private static void monitorAndPacesetter(Context c) {
        if (monitor != null) return;
        Context app = c.getApplicationContext();
        monitor = new MonitorFeed(app);
        pacesetter = new MonitorPacesetter(app, monitor);
        monitor.follow(pacesetter);
    }

    /**
     * @param c 아무 Context
     * @return 모니터 module
     */
    static MonitorFeed monitor(Context c) {
        monitorAndPacesetter(c);
        return monitor;
    }

    /**
     * @param c 아무 Context
     * @return 기준 화면 일꾼
     */
    static MonitorPacesetter pacesetter(Context c) {
        monitorAndPacesetter(c);
        return pacesetter;
    }

    /**
     * 모니터의 도는 주사율. 기준 화면 옆에 둔다: 그 상태를 듣는다.
     *
     * @param c 아무 Context
     * @return 도는 주사율
     */
    static ActualRefresh actualRefresh(Context c) {
        if (actualRefresh == null) actualRefresh = new ActualRefreshFeed(c.getApplicationContext(), pacesetter(c), monitor(c));
        return actualRefresh.rate();
    }
}
