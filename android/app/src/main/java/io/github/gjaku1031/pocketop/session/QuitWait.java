package io.github.gjaku1031.pocketop.session;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.LongSupplier;

/**
 * Pocketop 종료에서 앞 단계가 남긴 뒷 일을 프로세스를 내리기 전에 마저 기다린다 (ADR-0073, 리뷰 다시 확인 A2).
 * 기준 화면 풀기와 일꾼 상주 내리기는 기준 화면의 뒷 스레드에서 돈다. 그 단계는 짧게만 기다리고 다음으로 가므로, 마지막에 남은 시한까지 한 번 더 기다린다.
 * 상주 길은 게스트가 필요 없어 게스트를 내린 뒤에 기다려도 된다. 안드로이드 API 를 쓰지 않는다 (단위 시험).
 */
@NotShown("종료 단계의 로그")
final class QuitWait {
    private final Future<String> work;
    private final long untilMs;
    private final LongSupplier now;

    /**
     * @param work    기다릴 뒷 일 (없으면 null)
     * @param untilMs 이때(단조 시계, ms)까지만 기다린다
     * @param now     단조 시계 (ms)
     */
    QuitWait(Future<String> work, long untilMs, LongSupplier now) {
        this.work = work;
        this.untilMs = untilMs;
        this.now = now;
    }

    /**
     * 남은 시한만큼 끝나기를 기다린다 (뒷 스레드, 막힌다). 시한이 지났으면 기다리지 않는다.
     *
     * @return 로그 한 줄: 뒷 일의 결과, 또는 끝나지 않았다는 것
     */
    String await() {
        if (work == null) return "기다릴 일 없음";
        if (work.isDone()) return result(0);
        long left = untilMs - now.getAsLong();
        if (left <= 0) return "시한이 지나 기다리지 않음 (뒷 일이 아직 돈다)";
        return result(left);
    }

    private String result(long waitMs) {
        try {
            return work.get(waitMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            return "시한 안에 끝나지 않음 (뒷 일이 아직 돈다)";
        } catch (ExecutionException e) {
            return "뒷 일이 예외로 끝남 (기준 화면 로그에)";
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "기다리다 끊김";
        }
    }
}
