package io.github.gjaku1031.pocketop.gui;

/**
 * 데스크탑(pocketop-desktop)이 끝났을 때 다시 띄울지 (#412 ② 기술 결정 3c): 최근 {@link #WINDOW_MS} 안에 {@link #MAX}번 끝났으면
 * 그만 띄운다 = 한 번은 저절로 다시 띄우고 잇달아 끝나면 멈춘다 (#114). 그때 모니터는 '멈췄어요' 안내고, 사용자가 우분투 데스크탑 타일로
 * 다시 띄운다 ({@code MonitorNotice}). 계속 죽는 데스크탑을 끝없이 다시 띄워 폰 CPU·배터리를 쓰지 않게, 그때마다 열어 둔 프로그램을 잃지 않게. 사람이 로그아웃한 것은 세지 않는다 (부르지 않는다, #169). 순수 판정 (단위 테스트), 시각은 부르는 쪽이 준다. {@link DesktopOwner} 만 부른다
 */
final class DesktopRestarts {
    /** 이만큼 끝나면 그만 */
    static final int MAX = 2;
    /** 끝난 수를 세는 창 (ms). 뜬 뒤 4분 반마다 죽은 일(#114)이 잇달아 죽은 것으로 잡히는 길이 */
    static final long WINDOW_MS = 10 * 60_000;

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
