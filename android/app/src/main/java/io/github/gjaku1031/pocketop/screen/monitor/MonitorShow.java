package io.github.gjaku1031.pocketop.screen.monitor;

import io.github.gjaku1031.pocketop.pacesetter.Monitor;

/**
 * 모니터 화면(MonitorPresentation)을 언제 띄울지. 모니터 module 의 바뀜을 받아 띄우기를 예약한다:
 * 새로 꽂힘 → {@value #PLUG_MS}ms 뒤, 꽂힌 모니터가 켜짐(폰 화면이 막 켜지는 중이었음) → {@value #WAKE_MS}ms 뒤, 띄우기 실패 → 다시.
 * <p>
 * 예약은 Runnable 하나({@link #task})다. 다시 예약하면 앞 예약을 지운다: 예전에는 {@code removeCallbacks(this::showOnExternal)} 이
 * 쓸 때마다 새 Runnable 이라 앞 예약(1500·500·300ms)을 지우지 못해, 띄우기가 겹쳐 돌며 Presentation 을 다시 만들었다.
 * 안드로이드 없이 돈다 (JVM 시험, 운영 {@link Timer} 는 메인 Handler). 메인 스레드 전용.
 */
public final class MonitorShow {
    public static final long PLUG_MS = 500, WAKE_MS = 300, RETRY_MS = 1_500;

    /** 미뤄 부르기 (운영: Handler.postDelayed·removeCallbacks — 같은 객체여야 지운다) */
    public interface Timer {
        /**
         * ms 뒤에 r 을 부른다.
         *
         * @param r  부를 것
         * @param ms 기다릴 시간 (ms)
         */
        void post(Runnable r, long ms);
        /**
         * {@link #post} 로 맡긴 r 을 지운다.
         *
         * @param r 맡긴 것 (같은 객체)
         */
        void remove(Runnable r);
    }

    private final Timer timer;
    /** 띄우기 예약. 이 필드 하나만 예약한다 */
    private final Runnable task;
    /** 마지막으로 본 모니터 화면 id·켜짐 */
    private int seenId = -1;
    private boolean seenAwake;
    /** 예약이 걸려 있다 */
    private boolean pending;

    /**
     * 모니터 화면 띄우기의 예약을 만든다.
     *
     * @param timer 미뤄 부르기
     * @param show  모니터 화면을 띄우는 일 (이 객체 하나만 예약한다)
     */
    public MonitorShow(Timer timer, Runnable show) {
        this.timer = timer;
        this.task = show;
    }

    /**
     * 지금 모니터를 본 것으로 (Activity 가 뜰 때, 바로 띄우기 전에)
     *
     * @param m 지금 모니터 상태
     */
    public void seen(Monitor m) {
        seenId = m.displayId();
        seenAwake = m.awake();
    }

    /**
     * 모니터 module 이 바뀜. 모니터가 빠지면 예약을 지운다.
     * @param m     바뀐 모니터 상태
     * @param shown 모니터 화면이 지금 이 모니터에 떠 있다 (띄울 일이 없다)
     */
    public void changed(Monitor m, boolean shown) {
        boolean plugged = m.displayId() != seenId, woke = !plugged && m.awake() && !seenAwake;
        seen(m);
        if (!m.connected()) { cancel(); return; }
        if (shown) return;
        if (plugged) later(PLUG_MS);
        else if (woke) later(WAKE_MS);
    }

    /**
     * ms 뒤 띄운다. 앞 예약은 지운다
     *
     * @param ms 기다릴 시간 (ms)
     */
    public void later(long ms) {
        timer.remove(task);
        pending = true;
        timer.post(task, ms);
    }

    /** 예약을 지운다 (지금 띄우는 중이거나 모니터가 빠졌다) */
    public void cancel() {
        pending = false;
        timer.remove(task);
    }

    /**
     * 화면이 앞으로 돌아왔을 때 지금 띄워야 하는지: 모니터가 켜져 있는데 모니터 화면이 없고, 띄울 예약도 없다. 여러 번 실패해 그만둔 뒤가 그렇다.
     *
     * @param m     지금 모니터 상태
     * @param shown 모니터 화면이 떠 있다
     * @return 지금 띄워야 하면 true
     */
    public boolean missing(Monitor m, boolean shown) { return !shown && !pending && m.connected() && m.awake(); }
}
