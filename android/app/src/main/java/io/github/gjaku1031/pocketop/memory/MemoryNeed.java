package io.github.gjaku1031.pocketop.memory;

/**
 * 뒤 앱을 지금 정리할지의 판단: 남은 메모리가 기준선 아래일 때만, 그리고 앞 정리에서 쉬는 시간이 지났을 때만.
 * <p>
 * 여유가 있을 때 죽인 앱은 안드로이드가 곧 다시 띄워 CPU 와 배터리만 쓴다. 정리해도 기준선을 넘지 못하면 메모리를 쥔 것이 쉬는 앱이 아니라는 뜻이라
 * 쉬는 시간을 두 배씩 늘린다. 쉬는 시간은 모니터를 뺐다 꽂아도 이어진다. 스레드 하나에서만 부른다. 안드로이드 클래스를 쓰지 않는다 (JVM 시험).
 */
final class MemoryNeed {
    /**
     * 기준선은 폰 램의 이 몫이다. 8GB 폰 1.2GB, 12GB 폰 1.9GB, 16GB 폰 2.5GB 쯤 (커널이 보는 전체는 이름보다 조금 작다).
     * 안드로이드의 저메모리 선({@code MemoryInfo.threshold})은 램이 700MB 를 넘으면 더 커지지 않아 AOSP 의 기본값으로는 어느 폰이나 216MB 다
     * ({@code ProcessList.updateOomLevels}). 그 선에 닿을 때는 이미 앱이 죽는 중이라, 우분투에서 큰 프로그램 하나를 더 열 자리가 남았을 때 정리한다.
     * 12GB 폰에서 화상회의를 시험하며 한 번씩 읽은 값은 2.6~6.1GB 였다(30분마다 정리하던 판). 그만큼 써도 정리하지 않는다
     */
    static final int SHARE = 6;
    /** 기준선의 상한. 남겨 둘 자리는 프로그램의 크기를 따르지 폰의 크기를 따르지 않는다: 24GB 폰에서 4GB 를 비워 둘 까닭이 없다 */
    static final long MAX_LINE_MB = 2_560;
    /** 제조사가 저메모리 선을 높여 두었어도 그보다 먼저 정리하게, 그 선의 이 배수보다 아래로는 잡지 않는다 */
    static final int ANDROID_TIMES = 2;
    /** 정리한 뒤 쉬는 시간. 0.7.1 까지의 주기(30분)와 같아, 모자란 채여도 전보다 자주 죽이지 않는다 */
    static final long REST_MS = 30 * 60_000;
    /** 정리해도 모자랄 때 늘어나는 쉬는 시간의 끝 */
    static final long MAX_REST_MS = 4 * REST_MS;

    /** 본 결과 */
    enum Look { /** 넉넉하다 */ ENOUGH, /** 모자라지만 앞 정리에서 쉬는 중 */ RESTING, /** 정리한다 */ TRIM }

    private long rest = REST_MS;
    /** 이때까지 쉰다 (단조 시계, ms) */
    private long until = Long.MIN_VALUE;

    /**
     * 이 폰의 기준선.
     *
     * @param totalMb   폰 램 전체 ({@code MemoryInfo.totalMem})
     * @param androidMb 안드로이드의 저메모리 선 ({@code MemoryInfo.threshold})
     * @return MB. 남은 메모리가 이보다 적으면 모자란 것이다
     */
    static long lineMb(long totalMb, long androidMb) {
        return Math.max(Math.min(totalMb / SHARE, MAX_LINE_MB), androidMb * ANDROID_TIMES);
    }

    /**
     * 지금 정리할지.
     *
     * @param availableMb 남은 메모리
     * @param lineMb      {@link #lineMb}
     * @param now         지금 (단조 시계, ms)
     * @return 할 일. {@link Look#TRIM} 이면 해 보고 {@link #trimmed} 나 {@link #failed} 를 부른다
     */
    Look look(long availableMb, long lineMb, long now) {
        if (availableMb >= lineMb) return Look.ENOUGH;
        return now < until ? Look.RESTING : Look.TRIM;
    }

    /**
     * 정리했다.
     *
     * @param enough 정리한 뒤 남은 메모리가 기준선을 넘었다
     * @param now    지금
     */
    void trimmed(boolean enough, long now) {
        rest = enough ? REST_MS : Math.min(MAX_REST_MS, rest * 2);
        until = now + rest;
    }

    /**
     * 셸 권한이 없어 정리하지 못했다: 1분마다 무선 디버깅에 붙어 보지 않게 쉰다.
     *
     * @param now 지금
     */
    void failed(long now) { until = now + REST_MS; }

    /**
     * 다음에 정리할 수 있을 때까지.
     *
     * @param now 지금
     * @return 분 (올림). 쉬는 중이 아니면 0
     */
    long restMin(long now) { return now >= until ? 0 : (until - now + 59_999) / 60_000; }
}
