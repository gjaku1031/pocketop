package io.github.gjaku1031.pocketop.notify;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.function.LongSupplier;

/**
 * 알림 쏟아짐 막기. 스크립트가 잘못 돌아 1초에 수십 개를 보내도 폰의 알림창이 묻히지 않게 한다.
 * 지난 {@link #WINDOW_MS} 동안 {@link #SHOWN} 개까지는 저마다 띄우고, 그 뒤 {@link #FOLDED} 개까지는 한 줄로 묶어 그 줄만 고쳐 쓰고,
 * 그보다 많으면 거절한다. 앱이 다시 뜨면 처음부터 센다. 안드로이드 API 를 쓰지 않는다 (NotifyFloodTest).
 */
public final class NotifyFlood {
    /** 세는 창 (ms) */
    public static final long WINDOW_MS = 60_000;
    /** 창 안에서 저마다 띄우는 수. 진행을 알리는 스크립트가 1분에 대여섯 번이면 모자라지 않는다 */
    public static final int SHOWN = 5;
    /** 창 안에서 받는 모든 수 (묶은 것 포함). 넘으면 거절한다 */
    public static final int FOLDED = 30;

    /** 이 알림을 어떻게 할지 */
    public enum Decision {
        /** 저마다 한 줄로 띄운다 */
        SHOW,
        /** 묶음 줄 하나에 넣는다 (소리 없이 고쳐 쓴다) */
        FOLD,
        /** 받지 않는다 */
        REFUSE
    }

    private final LongSupplier clock;
    private final Deque<Long> times = new ArrayDeque<>();

    /**
     * 쏟아짐 막기를 만든다. 앱에 하나를 두고 명령 표를 다시 만들어도 넘긴다.
     *
     * @param clock 지금 (ms, 단조 시계면 된다)
     */
    public NotifyFlood(LongSupplier clock) { this.clock = clock; }

    /**
     * 알림 하나를 센다. 거절한 것은 세지 않는다.
     * @return 어떻게 할지. 아무 스레드에서나 (synchronized)
     */
    public synchronized Decision next() {
        long now = clock.getAsLong();
        while (!times.isEmpty() && now - times.peekFirst() >= WINDOW_MS) times.removeFirst();
        if (times.size() >= FOLDED) return Decision.REFUSE;
        times.addLast(now);
        return times.size() <= SHOWN ? Decision.SHOW : Decision.FOLD;
    }

    /**
     * 지금 창에서 묶인 알림 수.
     *
     * @return 지금 창에서 묶인 수 (0 이상). {@link Decision#FOLD} 뒤에 묶음 줄의 글에 쓴다
     */
    public synchronized int folded() { return Math.max(0, times.size() - SHOWN); }

    /**
     * 거절이 풀리기까지 기다릴 시간.
     *
     * @return 거절이 풀리기까지 남은 초 (1 이상). 받는 중이면 0
     */
    public synchronized int waitSeconds() {
        if (times.size() < FOLDED) return 0;
        long left = WINDOW_MS - (clock.getAsLong() - times.peekFirst());
        return (int) Math.max(1, (left + 999) / 1000);
    }
}
