package io.github.gjaku1031.pocketop.media;

import java.util.function.LongSupplier;

/**
 * 마이크를 언제 열고 다시 여나 ({@link MicIn} 의 스레드). 게스트가 쓰는 동안 녹음 한 번을 돌리고, 끝난 까닭에 따라 기다리거나 다시 한다.
 * 안드로이드 클래스를 쓰지 않는다 (단위 시험).
 */
final class MicLoop {
    /** 게스트로 가는 통로가 끊기면 쉬었다 다시 여는 횟수. 이만큼 안 되면 장치가 없다고 말하고, 그 뒤로는 드물게 해 본다 */
    static final int PIPE_TRIES = 5;
    /** 이만큼 이어졌던 통로는 멀쩡했던 것으로 친다 (ms) */
    static final long PIPE_GOOD_MS = 10_000;

    /** 녹음 한 번이 끝난 까닭: 그만 씀 · 마이크를 열어야 하는데 권한이 없음 · 통로를 못 열었거나 끊김 */
    enum Ended { UNWANTED, NO_PERMISSION, PIPE }

    /** 모두 {@link #run} 의 스레드에서 부른다 */
    interface Work {
        /** 게스트가 쓰는 동안({@link #wanted}) 녹음해 넣는다. 그만 쓰거나 더 할 수 없으면 돌아온다 */
        Ended record();

        /** 녹음이 끝났다. null 이면 못 열고 기다리던 것까지 끝났다 */
        void ended(Ended how);

        /** 여러 번 다시 열어도 통로가 없다(true), 그것이 지나갔다(false) */
        void noPipe(boolean yes);
    }

    private final Work work;
    private final LongSupplier clock;
    private final long againMs, slowMs;
    private final Object lock = new Object();
    /** 게스트가 소스를 쓴다. lock */
    private boolean want;
    /** 다시 해 볼 일이 생긴 횟수 (권한 답 등). lock */
    private int pokes;

    /**
     * @param work    녹음
     * @param clock   지금 (ms)
     * @param againMs 끊긴 통로를 다시 열기까지 (ms)
     * @param slowMs  장치가 없다고 말한 뒤로 다시 열기까지 (ms)
     */
    MicLoop(Work work, LongSupplier clock, long againMs, long slowMs) {
        this.work = work;
        this.clock = clock;
        this.againMs = againMs;
        this.slowMs = slowMs;
    }

    /** 게스트가 Pocketop 마이크 소스를 쓰기 시작(true)·그만(false) */
    void want(boolean w) {
        synchronized (lock) {
            if (want == w) return;
            want = w;
            lock.notifyAll();
        }
    }

    /** 권한이 바뀌었을 수 있다: 쓰는 중인데 못 열었으면 다시 */
    void retry() {
        synchronized (lock) { pokes++; lock.notifyAll(); }
    }

    boolean wanted() { synchronized (lock) { return want; } }

    /** 끼어들 때까지 돈다 */
    void run() {
        int broken = 0;
        try {
            while (true) {
                int seen;
                synchronized (lock) {
                    while (!want) lock.wait();
                    seen = pokes;
                }
                long began = clock.getAsLong();
                Ended how = work.record();
                work.ended(how);
                // 통로가 끊겼거나 아직 없다(게스트의 소리 프로그램이 다시 뜨는 중): 게스트의 녹음은 그대로 열려 있으므로 다시 잇는다
                if (how == Ended.PIPE && wanted()) {
                    if (clock.getAsLong() - began > PIPE_GOOD_MS) broken = 0;
                    boolean none = ++broken > PIPE_TRIES;
                    if (none) work.noPipe(true);
                    synchronized (lock) { if (want && pokes == seen) lock.wait(none ? slowMs : againMs); }
                    if (wanted()) continue;
                    if (none) work.noPipe(false);
                } else {
                    // 그만 쓰거나 권한이 없으면 게스트가 다시 열거나 권한 답이 올 때까지 기다린다: 시간으로 다시 해 보지 않는다
                    synchronized (lock) {
                        while (want && pokes == seen) lock.wait();
                    }
                }
                broken = 0;
                if (!wanted()) work.ended(null);
            }
        } catch (InterruptedException e) {
            work.ended(null);
        }
    }
}
