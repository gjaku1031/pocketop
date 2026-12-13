package io.github.gjaku1031.pocketop.extension;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * 확장이 얼마나 자주 부탁할 수 있는지 (규격 4.3 의 코드 3). 모달을 쏟아내 지친 사람이 아무거나 누르게 하는 것을 막는다.
 * 앱이 다시 뜨면 처음부터 센다. 안드로이드 API 를 쓰지 않는다 (단위 시험).
 */
final class AskLimit {
    static final long WINDOW_MS = TimeUnit.MINUTES.toMillis(10);
    /** 창 안의 모달 수. ssh 머신 하나를 더하는 데 드는 물음이 네댓이라, 한 번 틀려 다시 해도 걸리지 않는 값이다 */
    static final int MODALS = 10;
    /** 창 안의 묶음 없는 알림 수. 1분에 하나꼴이면 진행을 알리는 데 모자라지 않는다 */
    static final int NOTICES = 10;
    /** 창 안의 묶음 수. 묶음 하나가 폰의 알림 한 줄이라, 같은 묶음을 바꿔 쓰는 것은 세지 않는다. 에이전트 서른이 저마다 한 묶음이어도 빠지지 않는 값이다 */
    static final int TAGS = 30;
    /** 한 확장의 알림이 소리와 진동을 내는 간격. 두 번 떠는 진동(0.3초)이 이어 붙지 않고, 그 안의 알림은 소리 없이 뜬다 */
    static final long ALOUD_MS = 3_000;
    /** 잇달아 이만큼 거절하거나 답하지 않으면 창의 길이만큼 쉬게 한다: 사람은 이미 싫다고 했다 */
    static final int REFUSALS = 3;

    private static final class Use {
        final Deque<Long> modals = new ArrayDeque<>(), notices = new ArrayDeque<>();
        /** 묶음 → 마지막으로 알린 때 */
        final Map<String, Long> tags = new HashMap<>();
        long aloudAt = -ALOUD_MS;
        int refused;
        long restUntil;
    }

    private final LongSupplier clock;
    private final Map<String, Use> uses = new HashMap<>();
    /** 확장의 모달이 떠 있다. 확장이 여럿이어도 하나만: 이름을 바꿔 대며 줄을 세우지 못하게 */
    private boolean asking;

    AskLimit(LongSupplier clock) { this.clock = clock; }

    private Use use(String id) { return uses.computeIfAbsent(id, k -> new Use()); }

    private boolean full(Deque<Long> times, int max, long now) {
        while (!times.isEmpty() && now - times.peekFirst() >= WINDOW_MS) times.removeFirst();
        return times.size() >= max;
    }

    /** 부른 확장 모두에게 센다: 다른 확장의 명령을 거쳐도 제 몫이 준다. 되면 {@link #answered} 로 끝낸다 */
    synchronized boolean ask(List<String> ids) {
        if (asking) return false;
        long now = clock.getAsLong();
        for (String id : ids) if (now < use(id).restUntil || full(use(id).modals, MODALS, now)) return false;
        for (String id : ids) use(id).modals.addLast(now);
        return asking = true;
    }

    /** @param refused 거절했거나 답이 없었다. 부른 쪽이 그만둔 것은 사람의 답이 아니라 null */
    synchronized void answered(List<String> ids, Boolean refused) {
        asking = false;
        if (refused == null) return;
        for (String id : ids) {
            Use u = use(id);
            u.refused = refused ? u.refused + 1 : 0;
            if (u.refused < REFUSALS) continue;
            u.refused = 0;
            u.restUntil = clock.getAsLong() + WINDOW_MS;
        }
    }

    /** @param tag 묶음. 적지 않았으면 null */
    synchronized boolean tell(List<String> ids, String tag) {
        long now = clock.getAsLong();
        for (String id : ids) {
            Use u = use(id);
            u.tags.values().removeIf(at -> now - at >= WINDOW_MS);
            if (tag == null ? full(u.notices, NOTICES, now) : !u.tags.containsKey(tag) && u.tags.size() >= TAGS) return false;
        }
        for (String id : ids) if (tag == null) use(id).notices.addLast(now); else use(id).tags.put(tag, now);
        return true;
    }

    /** 이 알림이 소리와 진동을 내도 되나 */
    synchronized boolean aloud(List<String> ids) {
        long now = clock.getAsLong();
        for (String id : ids) if (now - use(id).aloudAt < ALOUD_MS) return false;
        for (String id : ids) use(id).aloudAt = now;
        return true;
    }
}
