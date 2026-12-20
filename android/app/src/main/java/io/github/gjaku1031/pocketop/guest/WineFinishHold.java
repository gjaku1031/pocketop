package io.github.gjaku1031.pocketop.guest;

/**
 * Windows 프로그램 준비({@link GuestInstall.Job#WINE_FINISH}) 동안 데스크탑을 붙잡고 푸는 짝 (메인 결정 12-20, 사용자 S24U 시험).
 * 끝남·실패·'나중에'·시간 한도({@link WineFinish#LIMIT_MS}) 가운데 먼저 온 것이 한 번만 푼다: 사람이 갇히지 않게.
 * 안드로이드 없이 돈다 (WineFinishHoldTest)
 */
final class WineFinishHold {
    private final Runnable close, open;
    private boolean held;

    /**
     * @param close 데스크탑을 내린 채 둔다
     * @param open 붙잡은 것을 푼다
     */
    WineFinishHold(Runnable close, Runnable open) {
        this.close = close;
        this.open = open;
    }

    /** 붙잡는다 (이미 붙잡았으면 그대로) */
    synchronized void begin() {
        if (held) return;
        held = true;
        close.run();
    }

    /** 푼다. 붙잡지 않았으면 아무것도 하지 않는다 */
    synchronized void end() {
        if (!held) return;
        held = false;
        open.run();
    }

    /** @return 지금 붙잡고 있다 */
    synchronized boolean held() { return held; }
}
