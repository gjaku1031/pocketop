package io.github.gjaku1031.pocketop.net;

import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/**
 * 비싼 물음을 묶는다. 부른 뒤에 시작한 물음의 답만 주므로 답이 낡지 않고, 여럿이 한꺼번에 불러도 도는 것 하나와 기다리는 것 하나뿐이다.
 *
 * @param <T> 답
 */
final class Fresh<T> {
    private final Supplier<T> ask;
    /** 마지막으로 시작한 물음 */
    private CompletableFuture<T> last = CompletableFuture.completedFuture(null);
    /** 아직 시작하지 않은 물음. 시작하기 전까지는 누구나 함께 기다린다 */
    private CompletableFuture<T> next;

    /** @param ask 물음. 한꺼번에 하나만 부른다. 던지지 않아야 한다 */
    Fresh(Supplier<T> ask) { this.ask = ask; }

    /** @return 이 부름 뒤에 시작한 물음의 답. 나올 때까지 기다린다 */
    T get() {
        CompletableFuture<T> mine, before = null;
        synchronized (this) {
            if (next == null) {
                before = last;
                next = new CompletableFuture<>();
            }
            mine = next;
        }
        if (before == null) return mine.join();
        try {
            before.join();
            synchronized (this) {
                last = mine;
                next = null;
            }
            mine.complete(ask.get());
        } finally {
            mine.complete(null);   // 던졌어도 함께 기다리던 쪽을 놓아준다. 답이 났으면 아무 일 없다
        }
        return mine.join();
    }
}
