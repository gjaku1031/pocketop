package io.github.gjaku1031.pocketop.terminal;

import java.util.concurrent.Executor;
import java.util.concurrent.Semaphore;
import java.util.function.Consumer;

/**
 * PTY 에서 읽은 것을 메인 스레드로 넘기되, 아직 터미널에 먹이지 않은 양을 묶는다. 다 차면 읽는 쪽이 기다리고, 그러면 PTY 가 차서 쏟아 내던
 * 프로그램이 쓰다가 멈춘다. 묶지 않으면 끝없이 쓰는 프로그램(yes) 하나가 메인 스레드의 줄과 메모리를 채워 누름과 그리기가 그 뒤에 선다.
 * <p>
 * 터미널을 띄울 때마다 하나다. 안드로이드 클래스를 쓰지 않는다 (단위 시험).
 */
final class Backlog {
    /** 초당 10 MB 로 느리게 먹여도 누른 것이 기다리는 시간은 6ms 다. 커널의 PTY 는 한 번에 4 KB 쯤만 주므로 읽는 쪽이 놀지도 않는다 */
    static final int MAX = 64 * 1024;

    private final Semaphore room = new Semaphore(MAX);
    private final Executor main;

    Backlog(Executor main) { this.main = main; }

    /**
     * 읽는 스레드에서 부른다. 자리가 날 때까지 기다린다.
     *
     * @param chunk {@link #MAX} 보다 짧아야 한다
     * @param feed  메인 스레드에서 먹인다. 그새 끝난 터미널의 것이라 버리더라도 자리는 난다: 터미널을 닫을 때 읽는 쪽을 따로 깨우지 않는다
     */
    void pass(byte[] chunk, Consumer<byte[]> feed) throws InterruptedException {
        room.acquire(chunk.length);
        main.execute(() -> {
            try { feed.accept(chunk); } finally { room.release(chunk.length); }
        });
    }
}
