package io.github.gjaku1031.pocketop.cpumode;

import io.github.gjaku1031.pocketop.cpulimit.CpuDesk;
import io.github.gjaku1031.pocketop.shellworker.WorkerVerb;
import io.github.gjaku1031.pocketop.text.NotShown;

/**
 * 언제 CPU 를 낮추고 언제 되돌리는지. '발열 줄이기' 를 골랐고 모니터에 우분투 데스크탑이 보이는 동안만 낮춘다. 데스크탑이 없어지고 {@link #GRACE_MS} 가 지나면 되돌리고,
 * '보통' 을 고르면 바로 되돌린다.
 * 절전 모드는 사용자의 것이기도 하다: 이미 켜져 있었거나 쓰는 중에 사용자가 껐으면 그 데스크탑을 닫을 때까지 손대지 않는다.
 * 셸 쪽에 시키기 전에 되돌릴 일이 있다고 적고({@link Store#owed}), 되돌렸다는 답을 들어야 지운다: 그 사이 앱이 죽었으면 다음에 뜰 때 이어서 되돌린다.
 * <p>
 * 모든 메서드는 한 스레드에서 부른다. 안드로이드 클래스를 쓰지 않는다 (단위 시험).
 */
@NotShown("로그")
final class CpuMode {
    /** 데스크탑이 없어진 뒤 되돌리기까지: 케이블이 잠깐 빠지거나 화면을 바꾸는 사이에 절전 모드를 껐다 켜지 않게 */
    static final long GRACE_MS = 10_000;
    /** 안 됐을 때 다시 하기까지 */
    static final long RETRY_MS = 30_000;
    /** 이만큼 되돌리지 못하면 사람에게 알린다: 폰을 켠 뒤 앱이 셸에 붙기까지보다 길다 */
    static final long WARN_MS = 120_000;

    /** 앱 쪽 디스크에 적어 두는 것 */
    interface Store {
        /** @return '발열 줄이기' 를 골랐다 */
        boolean cool();

        /** @return 되돌렸다는 답을 아직 듣지 못했다 */
        boolean owed();

        /** @param owed 돌아오면 적혀 있다 */
        void owed(boolean owed);
    }

    /**
     * 셸 쪽의 답.
     *
     * @param reached 일꾼 상주에 닿았다
     * @param ok      했다
     * @param out     첫 줄이 {@link CpuDesk} 의 낱말. 닿았는데 답을 받지 못했으면 빈 글
     */
    record Said(boolean reached, boolean ok, String out) {
        String word() { return out.split("\n", 2)[0].trim(); }
    }

    interface Port {
        long now();

        /** 같은 스레드에서 나중에 부른다 */
        void later(long ms, Runnable r);

        /** 일꾼 상주에 맡긴다. 막힌다 */
        Said ask(WorkerVerb verb);

        /** 되돌리지 못한 절전 모드를 사람에게 알린다. 거짓이면 거둔다 */
        void warn(boolean stuck);

        /** {@link #now} 가 바뀌었다 */
        void changed();

        void log(String line);
    }

    /** 화면과 명령이 읽는 지금 */
    enum Now { /** 낮추지 않았다 */ OFF, /** 낮추고 있다 */ LIMITED, /** 사용자가 켜 둔 절전 모드라 손대지 않는다 */ YOURS, /** 쓰는 중에 사용자가 절전 모드를 껐다 */ LET_GO,
        /** 셸에 닿지 못한다 */ NO_SHELL, /** 폰이 절전 모드를 켜지 않는다 */ REFUSED, /** 되돌리지 못하고 있다 */ STUCK }

    private final Port port;
    private final Store store;
    private boolean desktop, saver;
    /** 낮추고 있다, 이 데스크탑에는 손대지 않는다 */
    private boolean held, stood;
    private long nextTry, endAt = -1, owedSince = -1;
    private boolean givingBack;
    private volatile Now now = Now.OFF;

    CpuMode(Port port, Store store) {
        this.port = port;
        this.store = store;
    }

    Now now() { return now; }

    // ================= 들어오는 것 =================
    /** 앱이 떴거나 사람이 골랐다. 고른 것은 지금의 데스크탑에도 바로 듣는다 */
    void settings() {
        nextTry = 0;
        stood = false;
        step();
    }

    /**
     * @param shown 모니터에 우분투 데스크탑이 보인다
     */
    void desktop(boolean shown) {
        desktop = shown;
        nextTry = 0;
        step();
    }

    /**
     * @param on 폰의 절전 모드가 켜져 있다
     */
    void saver(boolean on) {
        saver = on;
        check();
        if (held) show(saver ? Now.LIMITED : Now.LET_GO);   // 상주에 아직 묻지 못했어도 꺼진 것은 꺼진 것이다
    }

    /** 일꾼 상주가 떴다: 못 한 것을 이어서 한다 */
    void shell() {
        nextTry = 0;
        check();
        step();
    }

    /** 일꾼 상주를 내리기 전이나 앱이 곧 없어질 때: 다시 해 볼 때가 없으므로 못 되돌린 것은 바로 알린다. 적어 둔 것은 남아 다음에 Pocketop 이 뜰 때 이어서 한다 */
    void shellEnds() {
        if (held || store.owed()) {
            end();
            if (store.owed()) port.warn(true);
        }
        nextTry = port.now() + RETRY_MS;
        port.later(RETRY_MS, this::step);   // 데스크탑을 계속 쓰면 다시 걸거나, 못 거는 까닭을 보인다
    }

    // ================= 판단 =================
    private void step() {
        if (store.cool() && desktop) {
            endAt = -1;
            if (!held && !stood && port.now() >= nextTry) begin();
        } else if (store.cool() && (held || stood)) {
            if (endAt < 0) {
                endAt = port.now() + GRACE_MS;
                port.later(GRACE_MS, this::step);
            } else if (port.now() >= endAt) end();
        } else if (held || store.owed()) end();
        else show(Now.OFF);
    }

    private void begin() {
        boolean owed = store.owed();
        store.owed(true);
        Said s = port.ask(WorkerVerb.CPU_LIMIT);
        switch (s.word()) {
            case CpuDesk.HELD -> {
                held = saver = true;
                show(Now.LIMITED);
            }
            case CpuDesk.YOURS -> {
                store.owed(owed);   // 아무것도 바꾸지 않았다
                stand(Now.YOURS);
            }
            case CpuDesk.LET_GO -> letGo(s);   // 앱이 죽어 있는 사이에 껐다
            case CpuDesk.FAILED -> stand(Now.REFUSED);   // 되돌릴 것이 남았으면 데스크탑을 닫을 때 한다
            default -> {
                port.log("CPU 를 낮추지 못함: 상주에 " + (s.reached() ? "맡기지 못함" : "닿지 못함"));
                if (!s.reached()) store.owed(owed);   // 시작하지 않았다
                nextTry = port.now() + RETRY_MS;
                port.later(RETRY_MS, this::step);
                show(Now.NO_SHELL);
            }
        }
    }

    private void letGo(Said s) {
        if (s.ok()) store.owed(false);   // 나머지 값도 되돌아갔다
        stand(Now.LET_GO);
    }

    private void stand(Now why) {
        held = false;
        stood = true;
        show(why);
    }

    /** 낮추고 있는데 절전 모드가 꺼졌다: 사용자가 껐는지, 상주가 새로 뜨며 되돌렸는지는 상주가 안다 */
    private void check() {
        if (!held || saver) return;
        Said s = port.ask(WorkerVerb.CPU_STATE);
        switch (s.word()) {
            case CpuDesk.HELD -> saver = true;   // 그새 다시 켰다
            case CpuDesk.LET_GO -> letGo(s);
            case CpuDesk.NONE -> {
                held = false;
                step();
            }
            default -> port.later(RETRY_MS, this::check);
        }
    }

    // ================= 되돌리기 =================
    private void end() {
        held = stood = false;
        endAt = -1;
        show(Now.OFF);
        if (store.owed()) giveBack();
    }

    private void giveBack() {
        if (port.ask(WorkerVerb.CPU_RELEASE).ok()) {
            store.owed(false);
            owedSince = -1;
            port.warn(false);
            show(Now.OFF);
            return;
        }
        if (owedSince < 0) owedSince = port.now();
        if (port.now() - owedSince >= WARN_MS) port.warn(true);
        show(Now.STUCK);
        if (givingBack) return;
        givingBack = true;
        port.later(RETRY_MS, () -> {
            givingBack = false;
            step();
        });
    }

    private void show(Now next) {
        if (next == now) return;
        now = next;
        port.changed();
    }
}
