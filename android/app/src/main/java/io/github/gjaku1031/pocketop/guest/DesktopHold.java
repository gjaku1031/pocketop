package io.github.gjaku1031.pocketop.guest;

/**
 * 게스트를 손보는 동안(Windows 프로그램 준비 {@link GuestInstall.Job#WINE_FINISH}, KWin 바꾸기 {@link GuestInstall.Job#KWIN}) 데스크탑을 붙잡고 푸는 짝.
 * 끝남·실패·'나중에'·시간 한도({@link WineFinish#LIMIT_MS}) 가운데 먼저 온 것이 한 번만 푼다: 사람이 갇히지 않게.
 * 한도는 잠든 동안에도 가는 시계(부르는 쪽이 {@code SystemClock.elapsedRealtime} 을 넘긴다)로 잰다. 안드로이드 없이 돈다 (DesktopHoldTest)
 */
final class DesktopHold {
    private final Runnable close, open;
    private boolean held;
    /** 한도가 지나는 때 (begin 에 받은 시계로) */
    private long deadline;

    /**
     * @param close 데스크탑을 내린 채 둔다
     * @param open 붙잡은 것을 푼다
     */
    DesktopHold(Runnable close, Runnable open) {
        this.close = close;
        this.open = open;
    }

    /**
     * 붙잡는다 (이미 붙잡았으면 그대로)
     * @param now 잠든 동안에도 가는 시계 (밀리초)
     */
    synchronized void begin(long now) {
        if (held) return;
        held = true;
        deadline = now + WineFinish.LIMIT_MS;
        close.run();
    }

    /** 푼다. 붙잡지 않았으면 아무것도 하지 않는다 */
    synchronized void end() {
        if (!held) return;
        held = false;
        open.run();
    }

    /**
     * 한도가 지났으면 푼다
     * @param now begin 과 같은 시계
     * @return 이번에 풀었다
     */
    synchronized boolean expire(long now) {
        if (!held || now < deadline) return false;
        end();
        return true;
    }

    /** @return 지금 붙잡고 있다 */
    synchronized boolean held() { return held; }
}
