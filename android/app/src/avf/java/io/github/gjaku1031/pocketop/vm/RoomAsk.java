package io.github.gjaku1031.pocketop.vm;

/**
 * 도는 동안 폰의 쉬는 앱을 정리해 달라고 언제 부탁할지. 끄는 선({@link VmEngine#LOW_MB})보다 한참 위에서 시작한다. 정리된 앱은 곧 다시 뜨기도 하므로
 * 사이를 두고, 정리해도 늘지 않으면 사이를 늘린다: 다시 뜨는 앱과 다투며 CPU 를 쓰지 않는다. 안드로이드 클래스를 쓰지 않는다 (단위 시험).
 */
final class RoomAsk {
    /** 부탁의 답: 방금 정리했거나 바빠 하지 않았다. 헛일이었던 것이 아니다. 정리해 주는 쪽({@code MemoryKeeper.NOT_YET})과 같은 값이다: 프로세스 사이를 숫자로 건넌다 */
    static final int NOT_YET = -2;
    /** 이 아래면 부탁한다 (MB). 스왑을 서둘러 압축하기 시작하는 선과 같다 */
    static final int SOON_MB = SwapPlan.HURRY_MB;
    /** 이 아래면 짧은 사이로도 부탁한다 (MB): 스왑이 담기를 멈추기 바로 앞이다 */
    static final int URGENT_MB = SwapPlan.STOP_MB + 256;
    /** 급하지 않을 때의 사이. 급할 때의 사이도 이보다 길어지지 않는다 (ms) */
    static final long GAP_MS = 30 * 60_000;
    /** 급할 때의 사이 (ms). 정리해도 늘지 않을 때마다 두 배 */
    static final long URGENT_GAP_MS = 2 * 60_000;
    /** 이만큼은 늘어야 정리가 들은 것이다 (MB) */
    static final int MEANT_MB = 256;

    private boolean ever;
    private long last, urgentGap = URGENT_GAP_MS;

    /**
     * @param availableMb 폰에 남은 메모리
     * @param now         지금 (ms, 흐르기만 하면 된다)
     * @return 지금 부탁할지. 그러면 {@link #asked} 를 부른다
     */
    boolean due(long availableMb, long now) {
        if (availableMb >= SOON_MB) return false;
        return !ever || now - last >= (availableMb < URGENT_MB ? urgentGap : GAP_MS);
    }

    /** @param now 부탁한 때 */
    void asked(long now) {
        ever = true;
        last = now;
    }

    /** @param gainedMb 정리로 는 메모리. 방금 정리해 하지 않았으면 {@link #NOT_YET}, 정리하지 못했으면 그 밖의 음수 */
    void answered(int gainedMb) {
        if (gainedMb == NOT_YET) return;   // 들었는지 모른다: 사이는 그대로 둔다
        urgentGap = gainedMb >= MEANT_MB ? URGENT_GAP_MS : Math.min(GAP_MS, urgentGap * 2);
    }
}
