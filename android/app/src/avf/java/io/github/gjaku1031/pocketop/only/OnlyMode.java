package io.github.gjaku1031.pocketop.only;

import io.github.gjaku1031.pocketop.shellworker.WorkerVerb;
import io.github.gjaku1031.pocketop.text.NotShown;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * 언제 다른 앱을 끄고 언제 되돌리는지. 모드를 켜 두었고 모니터에서 데스크탑을 쓰는 동안만 끈다. 모니터를 뽑거나 우분투가 꺼진 채 {@link #GRACE_MS} 가 지나면 되돌린다.
 * 끄기가 끝날 때까지 데스크탑을 붙잡아 비운 메모리로 우분투를 켜고, 끄지 못했으면 그냥 보통대로 켠다.
 * 셸 쪽에 시키기 전에 되돌릴 일이 있다고 적고({@link Store#owed}), 되돌렸다는 답을 들어야 지운다: 그 사이 앱이 죽었으면 다음에 뜰 때 이어서 되돌린다.
 * <p>
 * 모든 메서드는 한 스레드에서 부른다. 안드로이드 클래스를 쓰지 않는다 (단위 시험).
 */
@NotShown("로그")
final class OnlyMode {
    /** 데스크탑을 붙잡는 한도. 넘으면 다 끄지 못했어도 켠다 */
    static final long HOLD_MS = 20_000;
    /** 모니터가 꽂히거나 붙잡은 것을 푼 뒤 우분투가 켜지기를 기다리는 시간 */
    static final long OPEN_MS = 60_000;
    /** 데스크탑이 없어진 뒤 되돌리기까지: 케이블을 다시 꽂거나 우분투를 다시 켜는 사이에 앱들을 켰다 껐다 하지 않게 */
    static final long GRACE_MS = 60_000;
    /** 끄는 중에 묻는 틈과, 끈 뒤에 묻는 틈 */
    static final long POLL_MS = 1_000, TICK_MS = 30_000;
    /** 안 됐을 때 다시 하기까지 */
    static final long RETRY_MS = 30_000;
    /** 막아 둔 앱을 이만큼 풀지 못하면 사람에게 알린다: 폰을 켠 뒤 앱이 셸에 붙기까지보다 길다 */
    static final long WARN_MS = 120_000;

    /** 앱 쪽 디스크에 적어 두는 것 */
    interface Store {
        /** @return 사람이 모드를 켜 두었다 */
        boolean on();

        /** @return 되돌렸다는 답을 아직 듣지 못했다 */
        boolean owed();

        /** @param owed 돌아오면 적혀 있다 */
        void owed(boolean owed);

        /** @return 뒤에서 돌지 못하게 막아 둔 앱들 (셸 쪽 기록의 사본) */
        Set<String> squeezed();

        void squeezed(Set<String> apps);
    }

    /**
     * 셸 쪽의 답.
     *
     * @param reached 일꾼 상주에 닿았다
     * @param ok      했다
     * @param out     줄들. 못 했으면 그 까닭의 낱말
     */
    record Said(boolean reached, boolean ok, String out) { }

    interface Port {
        long now();

        /** 같은 스레드에서 나중에 부른다 */
        void later(long ms, Runnable r);

        /** 일꾼 상주에 맡긴다. 막힌다 */
        Said ask(WorkerVerb verb, Collection<String> names);

        /** @return 남기라고 할 앱들: 사람이 고른 것과 인증 앱 */
        Set<String> keep();

        /** 모니터의 데스크탑을 붙잡고 푼다 */
        void hold(boolean on);

        /** 다음에 켤 우분투가 비운 메모리를 써도 되는지 */
        void cleared(boolean yes);

        /** 막힌 채 남은 앱을 사람에게 알린다. 비면 거둔다 */
        void warn(Set<String> stuck);

        /** {@link #view} 가 바뀌었다 */
        void changed();

        void log(String line);
    }

    enum Phase { OFF, SWEEPING, ON }

    /** 안 되는 까닭 */
    enum Problem { /** 안드로이드 12 이하 */ UNSUPPORTED, /** 셸에 닿지 못함 */ SHELL, /** 폰이 답하지 않음 */ PHONE }

    /**
     * 화면과 명령이 읽는 지금.
     *
     * @param stops  끈 횟수
     * @param before 끄기 전에 앱들이 더 쓸 수 있던 메모리와 지금 (MB)
     * @param left   자꾸 다시 떠서 두는 앱
     * @param busy   쓰는 중이라 기다리는 앱
     * @param stuck  되돌리지 못한 앱
     */
    record View(Phase phase, int stops, long before, long now, Set<String> squeezed, Set<String> left, Set<String> busy, Set<String> stuck, Problem problem) {
        static final View OFF = new View(Phase.OFF, 0, 0, 0, Set.of(), Set.of(), Set.of(), Set.of(), null);

        /** @return 상주가 다른 앱을 끄고 있다 */
        boolean clearing() { return phase != Phase.OFF && problem == null; }
    }

    private final Port port;
    private final Store store;
    private Phase phase = Phase.OFF;
    private Problem problem;
    private boolean monitor, live, held;
    /** 상주가 지금의 남길 앱을 받았다. 아니면 {@link #poll} 이 다시 보낸다 */
    private boolean told;
    private long openUntil, nextTry, endAt = -1, sweepBy, owedSince = -1;
    /** 바뀌면 앞의 되풀이가 끝난다 */
    private int turn;
    private boolean givingBack;
    private volatile View view = View.OFF;

    OnlyMode(Port port, Store store) {
        this.port = port;
        this.store = store;
    }

    View view() { return view; }

    // ================= 들어오는 것 =================
    /** 앱이 떴거나, 사람이 모드를 켜고 껐거나, 남길 앱을 바꿨다 */
    void settings() {
        nextTry = 0;
        if (phase != Phase.OFF && store.on()) tell();   // 끄는 중이면 남길 앱만 바뀐다
        step();
    }

    void monitor(boolean plugged) {
        if (plugged && !monitor) opening();
        monitor = plugged;
        step();
    }

    /** 부르는 쪽이 이미 데스크탑을 붙잡았다: 뒤이어 {@link #monitor} 나 {@link #reopened} 가 온다 */
    void grabbed() { held = true; }

    /** 사람이 껐던 데스크탑을 다시 연다 */
    void reopened() {
        opening();
        step();
    }

    private void opening() {
        openUntil = port.now() + OPEN_MS;
        nextTry = 0;
        port.later(OPEN_MS + 1, this::step);
    }

    void vm(boolean on) {
        live = on;
        step();
    }

    /** 일꾼 상주가 떴다: 못 한 것을 이어서 한다 */
    void shell() {
        nextTry = 0;
        if (phase == Phase.ON) poll(++turn);   // 앞의 되풀이를 끝내고 묻는다: 다시 닿을 때마다 한 줄씩 늘지 않게
        step();
    }

    /** 남길 앱을 보내며 끄게 한다 */
    private Said tell() {
        Said s = port.ask(WorkerVerb.APPS_STOP, port.keep());
        told = s.ok();
        if (!told) port.log("남길 앱을 상주에 전하지 못함: " + (s.reached() ? "받지 않음 " : "닿지 못함 ") + s.out());
        return s;
    }

    /** 일꾼 상주를 내리기 전이나 앱이 곧 없어질 때: 다시 해 볼 때가 없으므로 못 되돌린 것은 바로 알린다. 적어 둔 것은 남아 다음에 Pocketop 이 뜰 때 이어서 한다 */
    void shellEnds() {
        if (phase != Phase.OFF || store.owed()) {
            end();
            if (store.owed()) port.warn(store.squeezed());
        }
        nextTry = port.now() + RETRY_MS;
    }

    // ================= 판단 =================
    private void step() {
        long now = port.now();
        boolean use = monitor && (live || held || now < openUntil);
        if (store.on() && use) {
            endAt = -1;
            if (phase == Phase.OFF && now >= nextTry) begin();
        } else if (phase == Phase.OFF) {
            if (store.owed()) giveBack();
        } else if (!store.on()) end();
        else if (endAt < 0) {
            endAt = now + GRACE_MS;
            port.later(GRACE_MS, this::step);
        } else if (now >= endAt) end();
        if (held && phase == Phase.OFF) release();   // 붙잡았는데 끌 일이 없다
        show(null);
    }

    private void begin() {
        if (!live && !held) {
            held = true;
            port.hold(true);
        }
        boolean owed = store.owed();
        store.owed(true);
        port.cleared(false);
        Said s = tell();
        if (!s.ok()) {
            problem = problem(s);
            port.log("다른 앱을 끄지 못함: " + problem + " " + s.out());
            if (!s.reached() || problem == Problem.UNSUPPORTED) store.owed(owed);   // 시작하지 않았다
            nextTry = problem == Problem.UNSUPPORTED ? Long.MAX_VALUE : port.now() + RETRY_MS;
            release();
            if (problem != Problem.UNSUPPORTED) port.later(RETRY_MS, this::step);
            return;
        }
        problem = null;
        phase = Phase.SWEEPING;
        sweepBy = port.now() + HOLD_MS;
        int mine = ++turn;
        port.later(POLL_MS, () -> poll(mine));
    }

    private static Problem problem(Said s) { return !s.reached() ? Problem.SHELL : s.out().trim().equals("unsupported") ? Problem.UNSUPPORTED : Problem.PHONE; }

    private void poll(int mine) {
        if (mine != turn || phase == Phase.OFF) return;
        Said s = port.ask(WorkerVerb.APPS_STATE, List.of());
        State now = s.ok() ? State.of(s.out()) : null;
        if (now != null) {
            if (!now.squeezed.equals(store.squeezed())) store.squeezed(now.squeezed);
            // 껐다면: 상주가 새로 떴거나, 남길 앱을 정하지 못해 스스로 그만뒀다
            problem = now.on ? null : Problem.PHONE;
            if (!told || !now.on && phase == Phase.ON) tell();
        } else if (!s.reached()) problem = Problem.SHELL;   // 상주가 죽었으면 끄는 쪽이 없다
        if (phase == Phase.SWEEPING) {
            if (now != null && now.swept) {
                phase = Phase.ON;
                port.cleared(true);
            } else if (port.now() >= sweepBy || now != null && !now.on) {
                port.log("한 바퀴를 끝까지 보지 못하고 데스크탑을 켬");
                phase = Phase.ON;
            }
            if (phase == Phase.ON) release();
        }
        show(now);
        port.later(phase == Phase.SWEEPING ? POLL_MS : TICK_MS, () -> poll(mine));
    }

    private void release() {
        if (!held) return;
        held = false;
        openUntil = port.now() + OPEN_MS;
        port.later(OPEN_MS + 1, this::step);
        port.hold(false);
    }

    // ================= 되돌리기 =================
    private void end() {
        phase = Phase.OFF;
        turn++;
        endAt = -1;
        release();
        giveBack();
    }

    private void giveBack() {
        port.cleared(false);   // 앱이 죽었다 떴으면 앞의 표시가 남아 있다
        Said s = port.ask(WorkerVerb.APPS_RESTORE, store.squeezed());
        if (s.ok()) {
            port.log("앱들을 되돌림");
            store.squeezed(Set.of());
            store.owed(false);
            owedSince = -1;
            port.warn(Set.of());
            show(null);
            return;
        }
        if (s.reached()) {
            Set<String> undone = State.of(s.out()).squeezed;
            if (!undone.isEmpty()) store.squeezed(undone);
        }
        long now = port.now();
        if (owedSince < 0) owedSince = now;
        if (now - owedSince >= WARN_MS) port.warn(store.squeezed());
        show(null);
        if (givingBack) return;
        givingBack = true;
        port.later(RETRY_MS, () -> {
            givingBack = false;
            step();
        });
    }

    // ================= 보이기 =================
    private void show(State s) {
        View was = view;
        boolean off = phase == Phase.OFF;
        View now = off ? new View(phase, 0, 0, 0, Set.of(), Set.of(), Set.of(), store.owed() ? store.squeezed() : Set.of(), problem)
                : s == null ? new View(phase, was.stops, was.before, was.now, was.squeezed, was.left, was.busy, Set.of(), problem)
                : new View(phase, s.stops, s.before, s.now, s.squeezed, s.left, s.busy, Set.of(), problem);
        if (now.equals(was)) return;
        view = now;
        port.changed();
    }

    /** {@code StopDesk.state} 와 되돌리기의 답 */
    private static final class State {
        boolean on, swept;
        int stops;
        long before, now;
        final Set<String> squeezed = new TreeSet<>(), left = new TreeSet<>(), busy = new TreeSet<>();

        static State of(String out) {
            State s = new State();
            for (String l : out.split("\n")) {
                String[] w = l.trim().split(" ");
                switch (w[0]) {
                    case "on" -> s.on = true;
                    case "swept" -> s.swept = true;
                    case "stops" -> s.stops = (int) number(w, 1);
                    case "memory" -> {
                        s.before = number(w, 1);
                        s.now = number(w, 2);
                    }
                    case "squeezed" -> add(s.squeezed, w);
                    case "left" -> add(s.left, w);
                    case "busy" -> add(s.busy, w);
                    default -> { }
                }
            }
            return s;
        }

        private static void add(Set<String> to, String[] w) { if (w.length == 2) to.add(w[1]); }

        private static long number(String[] w, int at) { return w.length > at && w[at].matches("\\d{1,9}") ? Long.parseLong(w[at]) : 0; }
    }
}
