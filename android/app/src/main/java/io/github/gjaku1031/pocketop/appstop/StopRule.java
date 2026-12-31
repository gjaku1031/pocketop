package io.github.gjaku1031.pocketop.appstop;

import java.util.ArrayDeque;

/**
 * 앱 하나를 언제 또 끌지. 같은 앱을 끝없이 끄지 않는다: 자꾸 다시 뜨면 뒤에서 돌기를 막고, 그래도 뜨면 둔다. 그래서 한 앱을 끄는 것은
 * 사람이 그 앱을 열지 않는 한 {@link #WINDOW_MS} 안에 많아야 {@code SQUEEZE_AFTER + LEAVE_AFTER} 번이다. 안드로이드 클래스를 쓰지 않는다 (단위 시험).
 */
final class StopRule {
    /** 이 안에 다시 뜬 것을 센다 */
    static final long WINDOW_MS = 600_000;
    /** 다시 뜬 것이 이만큼이면 뒤에서 돌기를 막는다 */
    static final int SQUEEZE_AFTER = 3;
    /** 막은 뒤에도 이만큼 다시 뜨면 둔다 */
    static final int LEAVE_AFTER = 3;
    /** 같은 앱을 끈 뒤 다음에 끄기까지. 끌 때마다 두 배 */
    static final long GAP_MS = 10_000, GAP_MAX_MS = 80_000;
    /** {@code oom_score_adj}: 이 아래는 화면에 보이거나 막 방송을 받는 중, 이 위는 사람이 떠난 앱 */
    static final int SHOWN = 100, GONE = 700;
    /** 잇달아 이만큼 보이면 사람이 연 것이다. 방송을 받는 것은 이렇게 길지 않다 */
    static final int OPENED_AFTER = 2;

    /** 할 일 */
    enum Do { NOTHING, STOP, /** 뒤에서 돌기를 막고 끈다 */ SQUEEZE, /** 이제 끄지 않는다 */ LEAVE }

    private final ArrayDeque<Long> stops = new ArrayDeque<>();
    private long gap = GAP_MS, last = Long.MIN_VALUE / 2;
    private int shown;
    private boolean opened, squeezed, left;

    /**
     * 이 앱이 돌고 있다.
     *
     * @param now 지금 (단조 시계, ms)
     * @param adj 그 앱의 프로세스들의 {@code oom_score_adj} 가운데 가장 작은 것
     * @return 할 일. 끄라고 했으면 {@link #stopped} 를 부른다
     */
    Do running(long now, int adj) {
        if (left) return Do.NOTHING;
        if (adj <= SHOWN) {
            if (++shown >= OPENED_AFTER) opened = true;
            return Do.NOTHING;
        }
        shown = 0;
        if (opened && adj < GONE) return Do.NOTHING;   // 사람이 연 앱이 화면을 떠나 일하는 중이다 (통화, 내려받기)
        if (opened) {
            // 사람이 열었다 떠난 것은 스스로 다시 뜬 것이 아니다
            opened = false;
            stops.clear();
            gap = GAP_MS;
            return Do.STOP;
        }
        if (now - last < gap) return Do.NOTHING;
        while (!stops.isEmpty() && now - stops.peekFirst() >= WINDOW_MS) stops.pollFirst();
        if (stops.size() < (squeezed ? LEAVE_AFTER : SQUEEZE_AFTER)) return Do.STOP;
        if (!squeezed) return Do.SQUEEZE;
        left = true;
        return Do.LEAVE;
    }

    /** 돌지 않는다 */
    void absent() {
        shown = 0;
        opened = false;
    }

    /**
     * 껐다.
     *
     * @param now 지금
     */
    void stopped(long now) {
        gap = stops.isEmpty() ? GAP_MS : Math.min(GAP_MAX_MS, gap * 2);
        stops.addLast(now);
        last = now;
    }

    /** 뒤에서 돌기를 막았다: 다시 뜨는 것을 처음부터 센다 */
    void squeezed() {
        squeezed = true;
        stops.clear();
    }

    /** 뒤에서 돌기를 막지 못했다: 둔다 */
    void leave() { left = true; }

    boolean isLeft() { return left; }
}
