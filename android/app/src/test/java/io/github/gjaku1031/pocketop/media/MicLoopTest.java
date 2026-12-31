package io.github.gjaku1031.pocketop.media;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** 마이크를 언제 다시 여나. 녹음 자리는 시험이 끝낼 때까지 도는 가짜다 */
@Timeout(20)
class MicLoopTest implements MicLoop.Work {
    private final BlockingQueue<String> said = new LinkedBlockingQueue<>();
    private final BlockingQueue<MicLoop.Ended> ends = new LinkedBlockingQueue<>();
    private volatile long now;
    private final MicLoop loop = new MicLoop(this, () -> now, 1, 300);
    private final Thread thread = new Thread(loop::run);

    @BeforeEach void start() { thread.start(); }

    @AfterEach void stop() throws InterruptedException {
        ends.add(MicLoop.Ended.UNWANTED);
        thread.interrupt();
        thread.join();
    }

    @Override public MicLoop.Ended record() {
        said.add("녹음");
        try {
            return ends.take();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return MicLoop.Ended.UNWANTED;
        }
    }

    @Override public void ended(MicLoop.Ended how) { said.add(String.valueOf(how)); }
    @Override public void noPipe(boolean yes) { said.add(yes ? "통로 없음" : "통로 없음이 지나감"); }

    private void expect(String... all) throws InterruptedException {
        for (String s : all) assertEquals(s, said.poll(10, TimeUnit.SECONDS));
    }

    private void quiet() throws InterruptedException { assertNull(said.poll(100, TimeUnit.MILLISECONDS)); }

    @Test void 쓰는_동안_통로가_끊기면_다시_잇는다() throws InterruptedException {
        quiet();
        loop.want(true);
        expect("녹음");
        for (int i = 0; i < 20; i++) {   // 이어져 있던 것이 끊긴 것이면 몇 번이든
            now += MicLoop.PIPE_GOOD_MS + 1;
            ends.add(MicLoop.Ended.PIPE);
            expect("PIPE", "녹음");
        }
    }

    @Test void 다섯_번_다시_열어도_없으면_말하고_드물게_해_본다() throws InterruptedException {
        loop.want(true);
        for (int i = 0; i <= MicLoop.PIPE_TRIES; i++) {
            ends.add(MicLoop.Ended.PIPE);
            expect("녹음", "PIPE");
        }
        expect("통로 없음");
        quiet();
        ends.add(MicLoop.Ended.PIPE);
        expect("녹음", "PIPE", "통로 없음");   // 녹음이 열려 있는 동안 소리 프로그램이 돌아올 수 있다
        loop.want(false);
        expect("통로 없음이 지나감", "null");
        loop.want(true);
        expect("녹음");
    }

    @Test void 그만_쓰면_끊긴_통로를_다시_열지_않는다() throws InterruptedException {
        loop.want(true);
        expect("녹음");
        loop.want(false);
        ends.add(MicLoop.Ended.PIPE);
        expect("PIPE", "null");
        quiet();
    }

    @Test void 권한이_없으면_답이_올_때까지_다시_열지_않는다() throws InterruptedException {
        loop.want(true);
        ends.add(MicLoop.Ended.NO_PERMISSION);
        expect("녹음", "NO_PERMISSION");
        quiet();
        loop.retry();
        expect("녹음");
    }
}
