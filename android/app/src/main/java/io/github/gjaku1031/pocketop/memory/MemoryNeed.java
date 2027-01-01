package io.github.gjaku1031.pocketop.memory;

/**
 * 뒤 앱을 지금 정리할지의 판단: 남은 메모리가 기준선 아래일 때만, 그리고 앞 정리에서 쉬는 시간이 지났을 때만.
 * <p>
 * 여유가 있을 때 죽인 앱은 안드로이드가 곧 다시 띄워 CPU 와 배터리만 쓴다. 정리해도 뜻 있게 늘지 않으면 메모리를 쥔 것이 쉬는 앱이 아니라는 뜻이라
 * 쉬는 시간을 두 배씩 늘리고, 그 뒤 넉넉해진 것을 보면 늘린 몫을 버린다: 쥐고 있던 것이 놓았으니 다음 정리는 다시 들을 수 있다. 쉬는 시간은 모니터를 뺐다 꽂아도 이어진다. 스레드 하나에서만 부른다. 안드로이드 클래스를 쓰지 않는다 (JVM 시험).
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
    /** 정리해도 늘지 않을 때 길어지는 쉬는 시간의 끝 */
    static final long MAX_REST_MS = 4 * REST_MS;
    /** 상주도 셸도 없어 정리하지 못했을 때 쉬는 시간. 모니터를 꽂은 직후에는 상주가 아직 없다가 곧 뜬다. 1분마다 무선 디버깅에 붙어 보지는 않게 한다 */
    static final long FAILED_REST_MS = 5 * 60_000;
    /** 이만큼은 달라져야 뜻이 있다: 정리로 는 양과, 넉넉해졌다고 볼 때 기준선에서 떨어진 양. 그보다 작은 것은 정리와 상관없이 오르내린다 */
    static final long MEANT_MB = 256;

    /** 본 결과 */
    enum Look { /** 넉넉하다 */ ENOUGH, /** 모자라지만 앞 정리에서 쉬는 중 */ RESTING, /** 정리한다 */ TRIM, /** 모자라지만 다른 기능이 뒤 앱을 끄고 있다 ({@link MemoryHost#clearing}) */ ELSEWHERE }

    private long rest = REST_MS;
    /** 이때까지 쉰다 (단조 시계, ms) */
    private long until = Long.MIN_VALUE;
    /** 마지막으로 정리한 때. 쉬는 시간이 늘어난 뒤에만 읽는다 */
    private long trimmedAt;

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
     * 이 판이 바라는 것까지 본 기준선.
     *
     * @param phoneMb {@link #lineMb(long, long)}
     * @param host    이 판
     * @return MB. 둘 가운데 큰 것
     */
    static long lineMb(long phoneMb, MemoryHost host) { return Math.max(phoneMb, host.spareMb()); }

    /**
     * 이 판에서 할 일. 쉬는 시간은 그대로다: 하지 않은 정리는 세지 않는다.
     *
     * @param look {@link #look} 이 정한 것
     * @param host 이 판
     * @return 정리할 때인데 다른 기능이 끄고 있으면 {@link Look#ELSEWHERE}, 아니면 그대로
     */
    static Look with(Look look, MemoryHost host) { return look == Look.TRIM && host.clearing() ? Look.ELSEWHERE : look; }

    /**
     * 지금 정리할지. 넉넉한 것을 보면 늘어난 쉬는 시간을 처음으로 돌린다.
     *
     * @param availableMb 남은 메모리
     * @param lineMb      {@link #lineMb}
     * @param now         지금 (단조 시계, ms)
     * @return 할 일. {@link Look#TRIM} 이면 해 보고 {@link #trimmed} 나 {@link #failed} 를 부른다
     */
    Look look(long availableMb, long lineMb, long now) {
        if (rest > REST_MS && availableMb >= lineMb + MEANT_MB) {
            rest = REST_MS;
            until = Math.min(until, trimmedAt + REST_MS);
        }
        if (availableMb >= lineMb) return Look.ENOUGH;
        return now < until ? Look.RESTING : Look.TRIM;
    }

    /**
     * 정리했다. 기준선을 넘지 못했어도 늘었으면 들은 것이다.
     *
     * @param gainedMb 정리로 늘어난 메모리 (MB). 모르면 0
     * @param now      지금
     */
    void trimmed(long gainedMb, long now) {
        rest = gainedMb >= MEANT_MB ? REST_MS : Math.min(MAX_REST_MS, rest * 2);
        trimmedAt = now;
        until = now + rest;
    }

    /**
     * 정리하지 못했다 (상주도 셸도 없음, 실패). 정리한 것으로 치지 않고 짧게만 쉰다.
     *
     * @param now 지금
     */
    void failed(long now) { until = now + FAILED_REST_MS; }

    /**
     * 다음에 정리할 수 있을 때까지.
     *
     * @param now 지금
     * @return 분 (올림). 쉬는 중이 아니면 0
     */
    long restMin(long now) { return now >= until ? 0 : (until - now + 59_999) / 60_000; }
}
