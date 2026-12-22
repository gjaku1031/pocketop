package io.github.gjaku1031.pocketop.shellworker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** 앱 안의 부탁이 서는 줄: 폰 패널과 기록 모으기는 줄 밖이라 케이블을 뽑을 때의 풀기가 기다리지 않는다 */
class WorkerLineTest {
    private static final WorkerDoor.Reply BUSY = new WorkerDoor.Reply(true, 0, "", WorkerDoor.BUSY);

    /** slow 의 답을 기다리는 동안 풀기(reset)를 보낸다. 앞의 답이 오기 전에 풀기의 답이 왔는지 */
    private static boolean resetPasses(WorkerVerb slow) throws Exception {
        CountDownLatch started = new CountDownLatch(1), finish = new CountDownLatch(1);
        WorkerLine line = new WorkerLine(r -> {
            if (r.verb() == slow) {
                started.countDown();
                try { finish.await(10, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            }
            return new WorkerDoor.Reply(true, 0, r.verb().wire(), null);
        });
        CompletableFuture<WorkerDoor.Reply> first = CompletableFuture.supplyAsync(() -> line.call(WorkerRequest.of(slow)));
        assertTrue(started.await(5, TimeUnit.SECONDS));
        CompletableFuture<WorkerDoor.Reply> reset = CompletableFuture.supplyAsync(() -> line.call(WorkerRequest.of(WorkerVerb.RESET)));
        boolean passed;
        try { passed = reset.get(1, TimeUnit.SECONDS).ok(); } catch (TimeoutException e) { passed = false; }
        finish.countDown();
        assertEquals(slow.wire(), first.get(5, TimeUnit.SECONDS).out());
        assertTrue(reset.get(5, TimeUnit.SECONDS).ok());
        return passed;
    }

    @Test void 케이블을_뽑는_풀기는_폰_패널_부탁을_기다리지_않는다() throws Exception {
        assertTrue(resetPasses(WorkerVerb.PANEL_ON));
        assertTrue(resetPasses(WorkerVerb.PANEL_OFF));
        assertTrue(resetPasses(WorkerVerb.DISPLAY_LOG));
    }

    @Test void 다른_부탁은_한_줄로_선다() throws Exception { assertFalse(resetPasses(WorkerVerb.DISPLAYS)); }

    @Test void 줄_선_부탁이_잇달아_바쁘면_멈춘_상주로_보고_답이_오면_푼다() {
        WorkerDoor.Reply[] next = {BUSY};
        WorkerLine line = new WorkerLine(r -> next[0]);
        for (int i = 1; i < WorkerLine.BUSY_LIMIT; i++) assertTrue(line.call(WorkerRequest.of(WorkerVerb.WHO)).reached());
        assertFalse(line.stuck());
        assertFalse(line.call(WorkerRequest.of(WorkerVerb.WHO)).reached());
        assertTrue(line.stuck());
        next[0] = new WorkerDoor.Reply(true, 0, "x", null);
        assertTrue(line.call(WorkerRequest.of(WorkerVerb.WHO)).ok());
        assertFalse(line.stuck());
    }

    @Test void 줄_밖의_바쁨은_세지_않는다() {
        WorkerLine line = new WorkerLine(r -> BUSY);
        for (int i = 0; i < 3 * WorkerLine.BUSY_LIMIT; i++) assertTrue(line.call(WorkerRequest.of(WorkerVerb.PANEL_ON)).busy());
        assertFalse(line.stuck());
    }
}
