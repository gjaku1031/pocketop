package io.github.gjaku1031.pocketop.pacesetter;

/**
 * 무선 디버깅이 켜졌는지 모를 때 셸에 붙어 보는 횟수를 묶는다 (ADR-0076). 정말 꺼져 있으면 붙어 볼 때마다 몇 초의 mDNS 듣기와 포트 훑기가 헛되이 돈다.
 * 못 붙을 때마다 다음까지 두 배로 쉬고({@value #FIRST_MS}ms 부터 {@value #MAX_MS}ms 까지), 스스로 다시 붙지는 않는다: 부르는 일이 있을 때 붙어 봐도 되는지만 답한다.
 * 켜짐을 확실히 아는 폰에서는 보지 않는다. 안드로이드 클래스를 쓰지 않는다 (단위 시험).
 */
final class ShellTries {
    /** 첫 쉼은 기준 화면의 다시 걸기({@link PacesetterFlow#RETRY_MS})보다 짧다: 폰을 켠 직후 adbd 가 늦게 여는 때를 놓치지 않는다 */
    static final long FIRST_MS = LocalAdbd.Rest.FIRST_MS, MAX_MS = 60 * 60_000;
    /** 모니터 꽂기·Wi-Fi 붙기가 쉬는 것을 한 번 건너뛸 수 있는 사이: Wi-Fi 가 떨며 붙었다 끊겨도 1분에 한 번을 넘지 않는다 */
    static final long NUDGE_MS = 60_000;

    private LocalAdbd.Rest rest = new LocalAdbd.Rest(MAX_MS);
    /** 마지막으로 못 붙은 때 (없으면 null) */
    private Long failedAt;
    /** 쉬는 동안이라도 한 번은 붙어 본다 */
    private boolean nudged;

    /** 지금 붙어 봐도 된다 */
    synchronized boolean open(long nowMs) { return nudged || rest.over(nowMs); }

    /** 붙어 봤으나 adbd 를 찾지 못했다 */
    synchronized void failed(long nowMs) {
        nudged = false;
        failedAt = nowMs;
        rest.scanned(false, nowMs);
    }

    /** 붙었거나, 설정이 바뀌었다는 소식을 들었다: 앞의 실패는 지난 일이다 */
    synchronized void reset() {
        rest = new LocalAdbd.Rest(MAX_MS);
        failedAt = null;
        nudged = false;
    }

    /**
     * 붙을 수 있게 됐을지도 모르거나(Wi-Fi 붙음) 붙는 것이 값진 때(모니터 꽂힘)다: 마지막 실패가 {@value #NUDGE_MS}ms 넘게 지났으면 한 번 허락한다.
     * 쉬는 길이는 그대로 이어진다
     */
    synchronized void nudge(long nowMs) { if (failedAt != null && nowMs - failedAt >= NUDGE_MS) nudged = true; }
}
