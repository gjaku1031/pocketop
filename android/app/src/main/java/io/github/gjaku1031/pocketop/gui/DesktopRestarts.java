package io.github.gjaku1031.pocketop.gui;

/**
 * 데스크탑(deck-desktop)이 끝났을 때 다시 띄울지 (#412 ② 기술 결정 3c): 최근 {@link #WINDOW_MS} 안에 {@link #MAX}번 끝났으면
 * 그만 띄운다. 그때 모니터는 '깔렸는데 뜨지 않음' 안내다 ({@code MonitorNotice}). 계속 죽는 데스크탑을 끝없이 다시 띄워
 * 폰 CPU·배터리를 쓰지 않게. 순수 판정 (단위 테스트), 시각은 부르는 쪽이 준다. {@link GuiService} 의 lock 안에서 부른다
 */
final class DesktopRestarts {
    /** 이만큼 끝나면 그만 */
    static final int MAX = 3;
    /** 끝난 수를 세는 창 (ms) */
    static final long WINDOW_MS = 60_000;

    private final long[] ends = new long[MAX];
    private int count;

    /** 데스크탑이 끝났다 (now = elapsedRealtime ms). 다시 띄워도 되면 true */
    boolean ended(long now) {
        // 가장 오래된 것을 밀어내며 최근 MAX 개만 둔다
        if (count == MAX) System.arraycopy(ends, 1, ends, 0, MAX - 1);
        else count++;
        ends[count - 1] = now;
        return count < MAX || now - ends[0] > WINDOW_MS;
    }

    /** 처음부터 다시 센다 (모니터를 다시 꽂거나 사용자가 다시 띄울 때) */
    void reset() { count = 0; }
}
