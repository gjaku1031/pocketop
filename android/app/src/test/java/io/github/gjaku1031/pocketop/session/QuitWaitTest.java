package io.github.gjaku1031.pocketop.session;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.Test;

/** 종료에서 기준 화면의 뒷 일(풀기·일꾼 상주 내리기)을 프로세스를 내리기 전에 마저 기다리기 (ADR-0073) */
class QuitWaitTest {
    @Test void 끝난_일은_결과를_그대로() {
        assertEquals("OFF · 일꾼 상주를 끝냄", new QuitWait(CompletableFuture.completedFuture("OFF · 일꾼 상주를 끝냄"), 0, () -> 1_000).await(),
                "시한이 지났어도 끝난 것은 읽는다");
    }

    @Test void 남은_시한_안에_끝나면_기다려_받는다() {
        CompletableFuture<String> work = new CompletableFuture<>();
        new Thread(() -> { try { Thread.sleep(100); } catch (InterruptedException ignored) { } work.complete("끝냄"); }).start();
        long t0 = System.nanoTime() / 1_000_000;
        assertEquals("끝냄", new QuitWait(work, t0 + 5_000, () -> System.nanoTime() / 1_000_000).await());
    }

    @Test void 시한이_지났으면_기다리지_않는다() {
        long t0 = System.nanoTime();
        String r = new QuitWait(new CompletableFuture<>(), 500, () -> 1_000).await();
        assertTrue(r.startsWith("시한이 지나"), r);
        assertTrue(System.nanoTime() - t0 < 200_000_000L, "막히지 않는다");
    }

    @Test void 시한_안에_끝나지_않으면_그만_기다린다() {
        long now = System.nanoTime() / 1_000_000;
        String r = new QuitWait(new CompletableFuture<>(), now + 150, () -> System.nanoTime() / 1_000_000).await();
        assertTrue(r.startsWith("시한 안에 끝나지 않음"), r);
    }

    @Test void 기다릴_일이_없으면() {
        assertEquals("기다릴 일 없음", new QuitWait(null, 0, () -> 0).await());
    }
}
