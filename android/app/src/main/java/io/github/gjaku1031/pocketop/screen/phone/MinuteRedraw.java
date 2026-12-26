package io.github.gjaku1031.pocketop.screen.phone;

/**
 * 알림 목록의 '몇 분 전' 을 분마다 고치는 예약. 늘 하나뿐이다: 새로 걸면 앞의 것을 지우고, 목록을 버리거나 화면이 숨으면 지운다.
 * 목록마다 제 예약을 두면 버린 목록이 스스로 다음 1분을 걸어 계속 돈다. 메인 스레드 전용
 */
final class MinuteRedraw {
    /** 메인 스레드의 예약 (운영: Handler) */
    interface Later {
        void post(Runnable r, long ms);
        void drop(Runnable r);
    }

    private final Later later;
    private boolean running;
    private Runnable next;

    MinuteRedraw(Later later) { this.later = later; }

    /** 화면이 보인다: 이제부터 예약을 받는다 */
    void start() { running = true; }

    /** 화면이 숨는다 */
    void stop() {
        running = false;
        clear();
    }

    /** 걸어 둔 예약을 지운다 (목록을 버리거나 새로 그릴 때) */
    void clear() {
        if (next != null) later.drop(next);
        next = null;
    }

    /**
     * 다음 분이 시작된 바로 뒤에 다시 그리게 한다. 화면이 숨었으면 걸지 않는다.
     *
     * @param now  지금 (벽시계 ms)
     * @param draw 다시 그리기
     */
    void next(long now, Runnable draw) {
        clear();
        if (!running) return;
        next = draw;
        later.post(draw, 60_000 - now % 60_000 + 50);
    }
}
