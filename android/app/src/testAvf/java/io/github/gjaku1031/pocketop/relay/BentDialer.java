package io.github.gjaku1031.pocketop.relay;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.atomic.AtomicInteger;

/** 느리거나 답 없는 게스트를 시험하려고 연결을 조금 비튼다: 늦게 걸기, 한도 줄이기, 열린 연결 세기 */
final class BentDialer implements RelayDialer {
    private final RelayDialer real;
    /** 걸 때 걸리는 시간 (ms) */
    volatile int slowMs;
    /** 0 이 아닌 읽기 한도는 모두 이것으로 바꾼다 (ms). 0 이면 그대로 */
    volatile int hurryMs;
    /** 답이 먼저 와 있는지 볼 수 없는 연결로 한다 */
    volatile boolean blind;
    /** 이 스레드가 쓰면 안드로이드의 메인 스레드처럼 {@link IOException} 이 아닌 것을 던진다 */
    volatile Thread mainThread;
    /** 마지막으로 건 읽기 한도 (ms) */
    volatile int lastTimeout = -1;
    /** 걸고 아직 닫지 않은 연결 */
    final AtomicInteger open = new AtomicInteger();

    BentDialer(RelayDialer real) { this.real = real; }

    @Override public RelayLink dial(int port) throws IOException {
        try {
            Thread.sleep(slowMs);
        } catch (InterruptedException e) {
            throw new IOException(e);
        }
        RelayLink l = real.dial(port);
        open.incrementAndGet();
        return new RelayLink() {
            private boolean closed;

            @Override public InputStream input() {
                return !blind ? l.input() : new FilterInputStream(l.input()) {
                    @Override public int available() { return 0; }
                };
            }
            @Override public OutputStream output() {
                if (Thread.currentThread() == mainThread) throw new IllegalStateException("메인 스레드에서 소켓에 썼다");   // NetworkOnMainThreadException 대신
                return l.output();
            }
            @Override public void readTimeout(int ms) throws IOException {
                lastTimeout = ms;
                l.readTimeout(ms > 0 && hurryMs > 0 ? hurryMs : ms);
            }
            @Override public synchronized void close() throws IOException {
                if (!closed) open.decrementAndGet();
                closed = true;
                l.close();
            }
        };
    }
}
