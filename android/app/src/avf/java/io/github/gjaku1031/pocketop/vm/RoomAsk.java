package io.github.gjaku1031.pocketop.vm;

/**
 * 가상 머신이 도는 동안 폰의 쉬는 앱을 언제 정리할지. 그동안은 여기서만 정한다: 모니터를 쓰는 동안 스스로 보던 쪽({@code memory.MemoryKeeper})은 쉬고 부탁만 들어준다.
 * 끄는 선({@link VmEngine#LOW_MB})보다 한참 위에서 시작한다. 정리된 앱은 곧 다시 뜨기도 하므로 사이를 두고, 정리해도 늘지 않으면 사이를 늘렸다가 넉넉해지면 되돌린다:
 * 다시 뜨는 앱과 다투며 CPU 를 쓰지 않는다. 급하지 않을 때의 값은 가상 머신이 없을 때의 것({@code memory.MemoryNeed})과 같다. 안드로이드 클래스를 쓰지 않는다 (단위 시험).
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
    /** 정리해도 늘지 않을 때 길어지는, 급하지 않을 때의 사이의 끝 (ms) */
    static final long MAX_GAP_MS = 4 * GAP_MS;
    /** 급하지 않은데 정리하지 못했을 때의 사이 (ms): 모니터를 꽂은 직후에는 정리해 줄 상주가 아직 없다가 곧 뜬다 */
    static final long UNDONE_GAP_MS = 5 * 60_000;
    /** 급할 때의 사이 (ms). 정리해도 늘지 않을 때마다 두 배 */
    static final long URGENT_GAP_MS = 2 * 60_000;
    /** 이만큼은 달라져야 뜻이 있다 (MB): 정리로 는 양과, 넉넉해졌다고 볼 때 {@link #SOON_MB} 에서 떨어진 양 */
    static final int MEANT_MB = 256;

    private boolean ever, undone;
    private long last, gap = GAP_MS, urgentGap = URGENT_GAP_MS;

    /**
     * 볼 때마다 묻는다: 넉넉한 것을 보면 늘어난 사이를 되돌린다.
     *
     * @param availableMb 폰에 남은 메모리
     * @param now         지금 (ms, 흐르기만 하면 된다)
     * @return 지금 부탁할지. 그러면 {@link #asked} 를 부른다
     */
    boolean due(long availableMb, long now) {
        if (availableMb >= SOON_MB + MEANT_MB) reset();
        if (availableMb >= SOON_MB) return false;
        return !ever || now - last >= (availableMb < URGENT_MB ? urgentGap : undone ? UNDONE_GAP_MS : gap);
    }

    /** @param now 부탁한 때 */
    void asked(long now) {
        ever = true;
        last = now;
    }

    /** @param gainedMb 정리로 는 메모리. 방금 정리해 하지 않았으면 {@link #NOT_YET}, 정리하지 못했으면 그 밖의 음수 */
    void answered(int gainedMb) {
        undone = gainedMb < 0;
        if (gainedMb == NOT_YET) return;   // 들었는지 모른다: 사이는 그대로 둔다
        if (gainedMb >= MEANT_MB) {
            reset();
            return;
        }
        urgentGap = Math.min(GAP_MS, urgentGap * 2);
        if (!undone) gap = Math.min(MAX_GAP_MS, gap * 2);
    }

    private void reset() {
        gap = GAP_MS;
        urgentGap = URGENT_GAP_MS;
    }
}
