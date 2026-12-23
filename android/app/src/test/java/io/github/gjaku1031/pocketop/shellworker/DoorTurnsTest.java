package io.github.gjaku1031.pocketop.shellworker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.door.TestDoorKeys;

import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** 상주의 문이 연결을 받는 차례: 기록 모으기와 폰 패널만 다른 부탁을 막지 않는다 */
class DoorTurnsTest {
    private final TestDoorKeys keys = TestDoorKeys.make();
    private final CountDownLatch started = new CountDownLatch(1), finish = new CountDownLatch(1);
    private volatile boolean quit;

    /** slow 를 시작한 뒤 풀기(reset)를 보낸다. 앞의 일이 끝나기 전에 답이 왔는지 */
    private boolean resetPasses(WorkerVerb slow) throws Exception {
        WorkerLimits limits = new WorkerLimits();
        WorkerDoor.Jobs jobs = r -> {
            if (r.verb() == slow) {
                started.countDown();
                try { finish.await(10, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            }
            if (r.verb() == WorkerVerb.QUIT) quit = true;
            return new WorkerDoor.Done(0, r.verb().wire());
        };
        try (ServerSocket ss = new ServerSocket(0, 4, InetAddress.getLoopbackAddress())) {
            CompletableFuture<Void> loop = CompletableFuture.runAsync(() -> {
                try {
                    DoorTurns.run(ss, () -> quit, (s, pass) -> {
                        try {
                            WorkerDoor.serve(s.getInputStream(), s.getOutputStream(), keys.door(), ss.getLocalPort(), DoorTurns.passing(jobs, pass), limits, 0, () -> { });
                        } catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
                    });
                } catch (Exception e) { throw new IllegalStateException(e); }
            });
            CompletableFuture<WorkerDoor.Reply> first = CompletableFuture.supplyAsync(() -> WorkerDoor.call(ss.getLocalPort(), keys.app(), WorkerRequest.of(slow)));
            assertTrue(started.await(5, TimeUnit.SECONDS));
            CompletableFuture<WorkerDoor.Reply> reset = CompletableFuture.supplyAsync(() -> WorkerDoor.call(ss.getLocalPort(), keys.app(), WorkerRequest.of(WorkerVerb.RESET)));
            boolean passed;
            try { passed = reset.get(1, TimeUnit.SECONDS).ok(); } catch (java.util.concurrent.TimeoutException e) { passed = false; }
            finish.countDown();
            assertEquals(slow.wire(), first.get(5, TimeUnit.SECONDS).out(), "먼저 온 일도 제 답을 받는다");
            assertTrue(reset.get(5, TimeUnit.SECONDS).ok());
            assertTrue(WorkerDoor.call(ss.getLocalPort(), keys.app(), WorkerRequest.of(WorkerVerb.QUIT)).ok());
            loop.get(5, TimeUnit.SECONDS);
            return passed;
        }
    }

    @Test void 기록을_모으는_동안에도_풀기는_바로_된다() throws Exception { assertTrue(resetPasses(WorkerVerb.DISPLAY_LOG)); }

    @Test void 폰_패널을_끄고_켜는_동안에도_풀기는_바로_된다() throws Exception {
        assertTrue(resetPasses(WorkerVerb.PANEL_OFF));
    }

    @Test void 다른_일은_하나씩_한다() throws Exception { assertFalse(resetPasses(WorkerVerb.DISPLAYS)); }
}
