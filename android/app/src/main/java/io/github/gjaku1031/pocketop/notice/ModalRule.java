package io.github.gjaku1031.pocketop.notice;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 폰 모달에 무엇을 보일지: 기다리는 요청을 온 차례로 하나씩. 바깥을 눌러 미룬 요청은 저절로 다시 뜨지 않고, 알림 타일이나 시스템 알림을
 * 누르면 다시 뜬다. 안드로이드 API 를 쓰지 않는다 (단위 시험).
 */
final class ModalRule {
    /** @param at 몇 번째 (1부터), total 기다리는 수 */
    record Shown(Notices.Waiting waiting, int at, int total) { }

    private final Set<Long> later = new HashSet<>();

    /** 지금 보일 것. 없으면 null */
    Shown pick(List<Notices.Waiting> waiting) {
        Set<Long> alive = new HashSet<>();
        for (Notices.Waiting w : waiting) alive.add(w.id());
        later.retainAll(alive);
        for (int i = 0; i < waiting.size(); i++)
            if (!later.contains(waiting.get(i).id())) return new Shown(waiting.get(i), i + 1, waiting.size());
        return null;
    }

    /** 답하지 않고 닫았다 */
    void later(List<Notices.Waiting> waiting) { for (Notices.Waiting w : waiting) later.add(w.id()); }

    /** 미룬 것도 다시 */
    void again() { later.clear(); }
}
