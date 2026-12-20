package io.github.gjaku1031.pocketop.shellworker;

/**
 * 일꾼 상주에게 보내는 부탁 하나: 일과, {@link WorkerVerb#FORCE} 일 때만 화면 id. 문에서는 한 줄 ({@code force 4619827259835644672}).
 * 상주는 {@link #parse} 가 받아 준 것만 한다: 모르는 일, 남는 낱말, 수가 아닌 id 는 모두 거절한다. 안드로이드 클래스를 쓰지 않는다 (JVM 시험).
 *
 * @param verb 일
 * @param id   {@link WorkerVerb#FORCE} 의 SurfaceFlinger 화면 id (0 이상). 다른 일에서는 0
 */
public record WorkerRequest(WorkerVerb verb, long id) {
    /** 화면 id 의 자릿수 상한 (long 의 양수 범위 안: SF 의 물리 화면 id 는 19자리까지 나온다) */
    static final int ID_DIGITS = 19;

    /**
     * id 가 없는 일.
     *
     * @param verb {@link WorkerVerb#FORCE} 가 아닌 일
     * @return 부탁
     */
    public static WorkerRequest of(WorkerVerb verb) {
        if (verb == WorkerVerb.FORCE) throw new IllegalArgumentException("force 에는 화면 id 가 든다");
        return new WorkerRequest(verb, 0);
    }

    /**
     * 기준 화면을 그 화면으로.
     *
     * @param id SurfaceFlinger 화면 id ({@code pacesetter.SfDump.Display#idText} 의 수)
     * @return 부탁
     * @throws IllegalArgumentException id 가 음수다
     */
    public static WorkerRequest force(long id) {
        if (id < 0) throw new IllegalArgumentException("화면 id 는 0 이상");
        return new WorkerRequest(WorkerVerb.FORCE, id);
    }

    /**
     * 문에 보낼 꼴로 적는다. {@link #parse} 가 되읽는 꼴이다.
     *
     * @return 문에 보낼 한 줄 (줄바꿈 없음)
     */
    public String line() { return verb == WorkerVerb.FORCE ? verb.wire() + " " + id : verb.wire(); }

    /**
     * 문에서 받은 한 줄. 꼴이 하나라도 틀리면 null: 상주는 그 연결에 아무것도 하지 않는다.
     *
     * @param line 받은 줄
     * @return 부탁, 또는 null
     */
    static WorkerRequest parse(String line) {
        if (line == null) return null;
        String[] a = line.split(" ", -1);
        WorkerVerb v = WorkerVerb.of(a[0]);
        if (v == null) return null;
        if (v != WorkerVerb.FORCE) return a.length == 1 ? new WorkerRequest(v, 0) : null;
        if (a.length != 2 || !a[1].matches("[0-9]{1," + ID_DIGITS + "}")) return null;
        try {
            return new WorkerRequest(v, Long.parseLong(a[1]));
        } catch (NumberFormatException e) {
            return null;   // 19자리지만 long 을 넘는다
        }
    }
}
