package io.github.gjaku1031.pocketop.shellworker;

import java.util.ArrayDeque;
import java.util.EnumMap;
import java.util.Map;

/**
 * 일꾼 상주의 일마다 받는 횟수 (ADR-0073): 지난 {@link #WINDOW_MS} 안에 {@link WorkerVerb#perWindow} 번까지. 넘으면 그 부탁은 하지 않고
 * {@code err limit} 으로 답한다. 메모리 정리({@link WorkerVerb#TRIM})는 1분에 한 번이다: 앱은 메모리가 모자랄 때만 부른다. 스스로는 빨라도 30분마다 ({@code memory.MemoryNeed}),
 * 가상 머신이 모자라다고 하면 빨라도 2분마다다 ({@code vm.RoomAsk}).
 * 상주의 문 스레드 하나에서만 부른다. 안드로이드 클래스를 쓰지 않는다 (시각은 부르는 쪽이 준다, JVM 시험).
 */
final class WorkerLimits {
    static final long WINDOW_MS = 60_000;

    /** 일마다 받은 시각들 (오래된 것부터) */
    private final Map<WorkerVerb, ArrayDeque<Long>> seen = new EnumMap<>(WorkerVerb.class);

    /**
     * 이 부탁을 받을지 보고, 받으면 센다.
     *
     * @param verb  일
     * @param nowMs 지금 (단조 시계, ms)
     * @return 받는다
     */
    boolean allow(WorkerVerb verb, long nowMs) {
        ArrayDeque<Long> q = seen.computeIfAbsent(verb, v -> new ArrayDeque<>());
        while (!q.isEmpty() && nowMs - q.peekFirst() >= WINDOW_MS) q.pollFirst();
        if (q.size() >= verb.perWindow) return false;
        q.addLast(nowMs);
        return true;
    }
}
