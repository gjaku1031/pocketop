package io.github.gjaku1031.pocketop.shellworker;

import io.github.gjaku1031.pocketop.text.NotShown;

/**
 * 앱 안의 부탁이 상주의 문 앞에 서는 줄. 상주는 연결을 하나씩 받으므로 겹쳐 보내면 뒤의 것이 바쁨이 될 뿐이다. 바쁨은 남(게스트)이 쓰는 동안에만 난다.
 * <p>
 * 상주가 차례를 비키는 일({@link WorkerVerb#yields})은 줄 밖이다: 답이 몇 초 걸려도 모니터를 뽑을 때의 화면 풀기가 기다리지 않는다.
 * 안드로이드 클래스를 쓰지 않는다 (JVM 시험).
 */
final class WorkerLine {
    /** 잇달아 이만큼 바쁘다고 하면({@link WorkerDoor#BUSY}) 닿지 않은 것으로 본다: 포트를 잡고 답하지 않는 것에 셸 길을 막히지 않게 */
    static final int BUSY_LIMIT = 3;

    /** 문에 붙어 부탁 하나 */
    interface Door {
        /**
         * 막히며 돈다.
         *
         * @param r 부탁
         * @return 답
         */
        WorkerDoor.Reply call(WorkerRequest r);
    }

    private final Door door;
    /** 잇달아 바쁘다고 한 횟수 */
    private int busies;
    /** 상주가 떠 있지만 답하지 않는다 (바쁨이 잇달았다) */
    private volatile boolean stuck;

    WorkerLine(Door door) { this.door = door; }

    /**
     * 부탁 하나 (막힌다).
     *
     * @param r 부탁
     * @return 답. 줄 선 부탁의 바쁨이 {@link #BUSY_LIMIT} 번 잇달면 닿지 않음
     */
    WorkerDoor.Reply call(WorkerRequest r) { return r.verb().yields() ? door.call(r) : inLine(r); }

    /**
     * 줄은 서되 바쁨의 셈에는 넣지 않는다: 살펴보는 물음 (막힌다).
     *
     * @param r 부탁
     * @return 문의 답 그대로
     */
    synchronized WorkerDoor.Reply peek(WorkerRequest r) { return door.call(r); }

    /** @return 상주가 떠 있지만 멈췄다. 다시 띄울 때 먼저 내린다 (같은 인자의 새것은 쌍둥이로 보고 물러나므로) */
    boolean stuck() { return stuck; }

    private synchronized WorkerDoor.Reply inLine(WorkerRequest r) {
        WorkerDoor.Reply raw = door.call(r);
        WorkerDoor.Reply reply = judge(raw, busies);
        busies = reply.busy() ? busies + 1 : 0;
        if (raw.reached()) stuck = !reply.reached();
        return reply;
    }

    /**
     * 바쁨이 잇달면 닿지 않은 것으로 바꾼다.
     *
     * @param reply  문의 답
     * @param busies 이 답 앞에 잇달아 바쁘다고 한 횟수
     * @return 셈에 쓸 답 ({@link #BUSY_LIMIT} 번째 바쁨이면 닿지 않음)
     */
    @NotShown("로그용 까닭")
    static WorkerDoor.Reply judge(WorkerDoor.Reply reply, int busies) {
        return reply.busy() && busies + 1 >= BUSY_LIMIT ? WorkerDoor.Reply.unreached("일꾼 상주가 잇달아 답하지 않음") : reply;
    }
}
