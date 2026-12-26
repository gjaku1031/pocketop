package io.github.gjaku1031.pocketop.session;

/**
 * 폰 터미널의 셸이 끝났을 때 다시 띄울지: 뜬 지 {@link #SHORT_MS} 안에 끝난 것이 잇달아 {@link #MAX}번이면 그만 띄운다.
 * 셸이 깨졌거나 시작 파일에 exit 가 있으면 끝없이 다시 띄워 배터리를 쓰고, 그때마다 화면을 비워 오류 글도 읽을 수 없다.
 * 데스크탑의 규칙({@code gui.DesktopRestarts})과 달리 오래 산 셸은 세지 않는다: exit 로 끝내고 새 셸을 받는 것은 흔한 일이다.
 * 순수 판정, 시각은 부르는 쪽이 준다
 */
final class ShellRestarts {
    /** 이만큼 잇달아 짧게 살면 그만 */
    static final int MAX = 5;
    /** 이보다 짧게 살면 뜨자마자 끝난 것 (ms). 시작 파일이 느린 셸도 들게 넉넉히: 놓쳐도 이 간격으로만 다시 뜬다 */
    static final long SHORT_MS = 5_000;

    private long startedAt;
    private int count;

    /** 셸을 띄웠다 (단조 시계 ms) */
    void started(long now) { startedAt = now; }

    /** 셸이 끝났다 (단조 시계 ms). 다시 띄워도 되면 참 */
    boolean ended(long now) {
        count = now - startedAt < SHORT_MS ? count + 1 : 0;
        return count < MAX;
    }

    /** 처음부터 다시 센다 (사람이 다시 해 보거나 우분투가 새로 깔렸을 때) */
    void reset() { count = 0; }
}
