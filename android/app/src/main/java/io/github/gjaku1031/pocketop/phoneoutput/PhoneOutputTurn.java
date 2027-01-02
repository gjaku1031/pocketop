package io.github.gjaku1031.pocketop.phoneoutput;

/**
 * 폰 출력이 가로인지 세로인지. 보이는 동안은 폰을 돌린 대로지만, 폰 화면이 잠깐 없어졌다 돌아올 때는(홈으로 나감, 화면을 끔) 떠날 때의 방향 그대로여야 한다:
 * 홈과 잠금 화면은 세로라, 폰을 눕혀 두면 안드로이드가 그 방향을 이어받아 둘째 모니터가 세로로 바뀌고 그 위의 창이 밀린다. 처음 켤 때도 앱의 가로에서 폰을 쥔 방향으로 돌아간 뒤의 크기를 쓴다.
 * 순수 값.
 */
public final class PhoneOutputTurn {
    /** 처음 켠 폰 화면의 크기가 이만큼 그대로면 다 돌아간 것이다 (ms) */
    static final int SETTLE_MS = 300;
    /** 돌아온 폰 화면이 떠날 때의 방향이 되기를 기다리는 한도 (ms). 큰 화면에서는 안드로이드가 앱이 청한 방향을 따르지 않는다 */
    static final int BACK_MS = 1000;

    private boolean known, wide, held;

    /**
     * 폰 화면이 없어졌다.
     *
     * @return 돌아올 때까지 지금 방향을 붙들어야 하면 true. 보인 적이 없으면 붙들 것이 없다
     */
    public boolean left() {
        held = known;
        return held;
    }

    /** @return 마지막으로 보인 방향이 가로면 true */
    public boolean wide() { return wide; }

    /**
     * 생긴 폰 화면을 쓰기까지 얼마나 기다릴지. 그사이 다른 크기가 오면 그것으로 다시 묻는다.
     *
     * @param w 너비
     * @param h 높이
     * @return 기다릴 시간 (ms). 0 이면 바로 쓴다
     */
    public int wait(int w, int h) { return !known ? SETTLE_MS : held && w >= h != wide ? BACK_MS : 0; }

    /**
     * 이 크기로 보인다.
     *
     * @param w 너비
     * @param h 높이
     * @return 붙들던 것을 놓아야 하면 true: 이제 다시 폰을 돌린 대로다
     */
    public boolean shown(int w, int h) {
        boolean was = held;
        known = true;
        held = false;
        wide = w >= h;
        return was;
    }

    /** 폰 출력이 꺼졌다: 다음에 켤 때는 처음부터 */
    public void forget() { known = held = false; }
}
