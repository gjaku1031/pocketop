package io.github.gjaku1031.pocketop.appstop;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.io.IOException;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 일꾼 상주가 다른 앱을 끄고 되돌리는 자리. 끄라고 한 뒤로 스레드 하나가 {@link #SCAN_MS} 마다 보며 다시 뜬 앱을 {@link StopRule} 대로 또 끈다.
 * <p>
 * <b>남는 것</b>: 끄기({@code am stop-app})는 아무것도 남기지 않는다. 남는 것은 뒤에서 돌기를 막은 것 하나이고, 막기 전에 {@link Port#keepRecord} 로 디스크에 적는다.
 * 적지 못하면 막지 않는다. 되돌리는 때는 넷이다: 앱의 부탁({@link #restore}), 앱이 {@link #GONE_MS} 동안 없음(죽었거나 지워짐), 상주가 새로 뜸({@link #recover}: 앞 상주가 죽었거나
 * 폰이 다시 켜짐), 상주가 끝남.
 * 안드로이드 클래스를 쓰지 않는다 (단위 시험).
 */
@NotShown("셸 프로세스가 앱에 넘기는 줄과 로그")
public final class StopDesk {
    /** 다시 뜬 앱을 보는 틈. 끈 것이 {@link #CALM_AFTER_MS} 동안 없으면 {@link #CALM_MS} */
    static final long SCAN_MS = 5_000, CALM_MS = 10_000, CALM_AFTER_MS = 120_000;
    /** 처음 한 바퀴 뒤로 한 번 볼 때 끄는 앱의 한도. 넘으면 다음에 끈다 */
    static final int PER_SCAN = 4;
    /** 앱의 메인 프로세스가 이만큼 없으면 되돌린다 */
    static final long GONE_MS = 10_000;
    /** 끌 앱을 다시 정하는 틈: 그새 바꾼 키보드나 켠 VPN 을 끄지 않게 */
    static final long REPLAN_MS = 600_000;
    /** 되돌리지 못한 것을 다시 해 보는 횟수와 틈 */
    static final int RESTORE_TRIES = 5;
    static final long RESTORE_GAP_MS = 2_000;
    private static final String OP = "RUN_ANY_IN_BACKGROUND";

    /** 도는 프로세스 하나 ({@code adj} 는 {@code oom_score_adj}) */
    record Proc(int uid, int adj) { }

    /** 폰에 닿는 길 */
    interface Port extends StopList.Shell {
        /** @return 사람의 앱들의 프로세스 */
        List<Proc> processes();

        /** @return 우리 앱의 메인 프로세스가 돈다 */
        boolean appRuns();

        /** @return 막아 둔 앱으로 적힌 것. 적은 것이 없으면 빈 것 */
        Set<String> recorded();

        /** @return 적은 것이 있고 읽힌다. 막아 둔 앱이 없다는 빈 기록도 적은 것이다 */
        boolean hasRecord();

        /**
         * 막아 둔 앱을 디스크에 적는다. 돌아오면 전원이 나가도 남는다.
         *
         * @param apps 모두. 비면 빈 기록을 남긴다
         * @throws IOException 적지 못했다
         */
        void keepRecord(Set<String> apps) throws IOException;

        /** @return 앱들이 더 쓸 수 있는 메모리 (MB), 모르면 0 */
        long availableMb();

        long now();

        void sleep(long ms) throws InterruptedException;

        /** @param e 까닭. 없으면 null */
        void log(String line, Throwable e);

        default void log(String line) { log(line, null); }
    }

    /** {@link #trim} 이 한 번에 정리하는 앱의 한도와, 쉬는(캐시된) 프로세스의 {@code oom_score_adj} */
    static final int TRIM_MOST = 80, CACHED = 900;

    private final Port port;
    private final String own, family;
    /** 폰을 바꾸는 일은 한 번에 하나 */
    private final Object work = new Object();
    /** 아래는 {@code this} 로 지킨다 */
    private Thread guard;
    private boolean on, swept;
    private Set<String> asked = Set.of();
    private boolean planDue;
    private final Set<String> left = new TreeSet<>(), busy = new TreeSet<>();
    private int stops;
    private long before;
    /** 지금 지키는 것. 아직 정하지 못했으면 null */
    private volatile StopList current;

    /**
     * @param port   폰에 닿는 길
     * @param own    우리 앱의 패키지
     * @param family 우리 앱의 판들이 함께 쓰는 이름의 앞부분
     */
    StopDesk(Port port, String own, String family) {
        this.port = port;
        this.own = own;
        this.family = family;
    }

    /**
     * 한 일의 답.
     *
     * @param ok   됐다
     * @param text 줄들
     */
    public record Answer(boolean ok, String text) { }

    /**
     * 무엇을 끄고 무엇을 남길지. 아무것도 바꾸지 않는다.
     *
     * @param asked 남기라고 한 앱들
     * @return {@code stop <패키지>}, {@code busy <패키지>}(끌 것이지만 지금 쓰는 중), {@code keep <까닭> <패키지>} 줄들
     */
    public Answer list(Collection<String> asked) {
        if (!supported()) return new Answer(false, "unsupported");
        try {
            StopList l = StopList.read(port, own, family, asked);
            Set<String> using = StopList.busy(port);
            StringBuilder b = new StringBuilder();
            for (String p : l.stop().keySet()) b.append(using.contains(p) ? "busy " : "stop ").append(p).append('\n');
            l.keep().forEach((p, w) -> b.append("keep ").append(w.name().toLowerCase(Locale.ROOT)).append(' ').append(p).append('\n'));
            return new Answer(true, b.toString());
        } catch (IOException e) {
            port.log("끌 앱을 정하지 못함", e);
            return new Answer(false, "unknown");
        }
    }

    /** 안드로이드 12 에는 {@code stop-app} 이 없다. {@code force-stop} 으로 물러서지 않는다: 앱의 알람과 예약을 지운다 */
    private boolean supported() {
        try {
            return port.run("cmd", "activity", "help").contains("stop-app");
        } catch (IOException e) {
            port.log("끄는 명령이 있는지 묻지 못함", e);
            return false;
        }
    }

    /**
     * 끄기 시작한다. 이미 끄는 중이면 남길 앱만 바꾼다. 다 끌 때까지 기다리지 않는다: {@link #state} 의 {@code swept} 를 본다.
     *
     * @param asked 남기라고 한 앱들
     * @return 이 안드로이드에 끄는 명령이 없으면 {@code unsupported}
     */
    public Answer start(Collection<String> asked) {
        if (!supported()) return new Answer(false, "unsupported");
        synchronized (this) {
            this.asked = Set.copyOf(asked);
            planDue = true;
            if (on) return new Answer(true, "on");
            on = true;
            swept = false;
            stops = 0;
            left.clear();
            busy.clear();
            before = port.availableMb();
            guard = new Thread(this::guard, "pocketop-app-stop");
            guard.setDaemon(true);
            guard.start();
        }
        return new Answer(true, "on");
    }

    /** @return 지금 다른 앱을 끄고 있다 */
    public synchronized boolean clearing() { return on; }

    /**
     * 아이콘 없는 시스템 앱까지, 쉬고 있는 앱의 프로세스를 정리한다({@code am kill}). 끄기({@link #start})는 아이콘 있는 앱만 끄므로 이것들이 메모리를 쥔 채 남는다.
     * 남기기로 한 앱은 두고, 무엇을 남길지 모르면 아무것도 하지 않는다. 앱은 불리면 다시 뜬다.
     *
     * @return 정리한 수를 적은 한 줄
     */
    public String trim() {
        StopList l = current;
        if (l == null) return "trimmed 0";
        int n = 0;
        try {
            Map<String, Integer> all = StopList.packages(port.run("cmd", "package", "list", "packages", "-U", "--user", "0"));
            Map<Integer, Integer> live = new HashMap<>();
            for (Proc p : port.processes()) live.merge(p.uid(), p.adj(), Math::min);
            Set<Integer> spared = new java.util.HashSet<>();
            Set<String> keeps;
            synchronized (this) { keeps = asked; }
            all.forEach((p, uid) -> { if (l.keep().containsKey(p) || keeps.contains(p) || p.equals(own)) spared.add(uid); });
            for (Map.Entry<String, Integer> e : all.entrySet()) {
                if (spared.contains(e.getValue()) || live.getOrDefault(e.getValue(), 0) < CACHED) continue;
                if (n++ >= TRIM_MOST) break;
                port.run("cmd", "activity", "kill", "--user", "0", e.getKey());
            }
        } catch (IOException e) {
            port.log("쉬는 앱을 정리하다 그만둠", e);
        }
        return "trimmed " + n;
    }

    /** @return {@code on|off}, {@code swept}, {@code stops <수>}, {@code memory <앞> <지금>}, {@code squeezed|left|busy <패키지>} 줄들 */
    public synchronized Answer state() {
        StringBuilder b = new StringBuilder(on ? "on\n" : "off\n");
        if (on && swept) b.append("swept\n");
        if (on) b.append("stops ").append(stops).append("\nmemory ").append(before).append(' ').append(port.availableMb()).append('\n');
        for (String p : port.recorded()) b.append("squeezed ").append(p).append('\n');
        if (on) {
            for (String p : left) b.append("left ").append(p).append('\n');
            for (String p : busy) b.append("busy ").append(p).append('\n');
        }
        return new Answer(true, b.toString());
    }

    /**
     * 그만 끄고, 막아 둔 것을 모두 푼다. 다 풀 때까지 막힌다.
     *
     * @param more 앱이 따로 적어 둔 막은 앱들. 셸 쪽의 기록이 없어졌을 때만 쓴다: 기록이 있으면 그것이 맞고,
     *             앱의 것은 낡아서 그새 사람이 막은 앱을 풀 수 있다
     * @return 풀지 못한 앱이 있으면 거짓과 {@code squeezed <패키지>} 줄들
     */
    public Answer restore(Collection<String> more) {
        synchronized (this) {
            on = false;
            guard = null;
            current = null;
            notifyAll();
        }
        synchronized (work) {   // 끄던 한 앱이 끝날 때까지
            Set<String> todo = port.recorded();
            if (!port.hasRecord()) todo.addAll(more);
            Set<String> undone = open(todo);
            StringBuilder b = new StringBuilder();
            for (String p : undone) b.append("squeezed ").append(p).append('\n');
            return new Answer(undone.isEmpty(), b.toString());
        }
    }

    /** 상주가 뜰 때: 앞 상주가 막아 둔 채 남긴 것을 뒷 스레드에서 푼다 */
    void recover() {
        if (port.recorded().isEmpty()) return;
        Thread t = new Thread(() -> {
            if (isOn()) return;
            port.log("앞에서 막아 둔 앱을 풂: " + (restore(List.of()).ok() ? "됨" : "다 풀지 못함"));
        }, "pocketop-app-stop-recover");
        t.setDaemon(true);
        t.start();
    }

    // ================= 되돌리기 =================
    /** @return 풀지 못한 것 (기록에 남는다) */
    private Set<String> open(Set<String> apps) {
        Set<String> todo = new TreeSet<>(apps);
        for (int n = 0; n < RESTORE_TRIES && !todo.isEmpty(); n++) {
            try {
                if (n > 0) port.sleep(RESTORE_GAP_MS);
            } catch (InterruptedException e) {
                break;
            }
            todo.removeIf(this::open);
        }
        try {
            port.keepRecord(todo);
        } catch (IOException e) {
            port.log("기록을 고치지 못함 (다음에 한 번 더 푼다)", e);
        }
        return todo;
    }

    /** {@code default} 로 돌리지 않는다: 이 항목에서 그것은 '허락 아님' 으로 읽혀 막힌 채 남는다 */
    private boolean open(String app) {
        try {
            port.run("cmd", "appops", "set", "--user", "0", app, OP, "allow");
            return !blocked(app);
        } catch (IOException e) {
            // 그새 지운 앱이면 풀 것이 없다
            return gone(app);
        }
    }

    private boolean blocked(String app) throws IOException { return port.run("cmd", "appops", "get", "--user", "0", app, OP).matches("(?s).*" + OP + ": (ignore|deny).*"); }

    private boolean gone(String app) {
        try {
            return !StopList.packages(port.run("cmd", "package", "list", "packages", "-U", "--user", "0")).containsKey(app);
        } catch (IOException e) {
            return false;
        }
    }

    // ================= 끄기 =================
    private synchronized boolean isOn() { return on; }
    /** 지금의 지킴이다: 그만둔 직후 다시 시작하면 앞 스레드는 끝난다 */
    private synchronized boolean mine() { return on && guard == Thread.currentThread(); }

    private void guard() {
        Map<String, StopRule> rules = new HashMap<>();
        StopList plan = null;
        long planned = 0, seen = port.now(), stopped = seen;
        try {
            while (mine()) {
                long now = port.now();
                if (port.appRuns()) seen = now;
                else if (now - seen >= GONE_MS) {
                    port.log("앱이 없음: 끄기를 그만두고 되돌림");
                    giveUp();
                    return;
                }
                boolean due;
                synchronized (this) {
                    due = planDue;
                    planDue = false;
                }
                if (due || now - planned >= REPLAN_MS) {
                    StopList next = plan(plan);
                    if (next == null) {
                        if (plan == null) {
                            giveUp();
                            return;
                        }
                    } else current = plan = next;
                    planned = now;
                }
                int n = pass(plan, rules);
                if (n > 0) stopped = port.now();
                synchronized (this) {
                    if (n >= 0 && !swept) {
                        port.log("한 바퀴 끔: 앱 " + stops + "개, 메모리 " + before + " → " + port.availableMb() + "MB");
                        swept = true;
                    }
                    if (on) wait(port.now() - stopped >= CALM_AFTER_MS && !planDue ? CALM_MS : SCAN_MS);
                }
            }
        } catch (InterruptedException e) {
            port.log("끄기가 끊김");
            giveUp();
        } catch (RuntimeException e) {
            port.log("끄기가 뜻밖의 예외로 끝남", e);
            giveUp();
        }
    }

    private void giveUp() { if (mine()) restore(List.of()); }

    /** 새로 정하고, 이제 남길 앱이 된 것은 푼다. 정하지 못했으면 null */
    private StopList plan(StopList old) {
        try {
            Set<String> keeps;
            synchronized (this) { keeps = asked; }
            StopList l = StopList.read(port, own, family, keeps);
            synchronized (work) {
                Set<String> held = port.recorded(), freed = new TreeSet<>(held);
                freed.removeAll(l.stop().keySet());
                if (mine() && !freed.isEmpty()) {
                    Set<String> undone = open(freed);
                    held.removeAll(freed);
                    held.addAll(undone);
                    port.keepRecord(held);
                }
            }
            return l;
        } catch (IOException e) {
            port.log("끌 앱을 정하지 못함" + (old == null ? ": 끄지 않음" : ": 앞에 정한 대로"), e);
            return null;
        }
    }

    /** 한 번 본다. 끈 앱의 수, 쓰는 중인 앱을 묻지 못해 끄지 않았으면 -1 */
    private int pass(StopList plan, Map<String, StopRule> rules) {
        Map<Integer, Integer> live = new HashMap<>();
        for (Proc p : port.processes()) live.merge(p.uid(), p.adj(), Math::min);
        long now = port.now();
        Map<String, StopRule.Do> todo = new HashMap<>();
        Set<String> keeps;
        synchronized (this) { keeps = asked; }
        for (Map.Entry<String, Integer> e : plan.stop().entrySet()) {
            if (keeps.contains(e.getKey())) continue;   // 방금 남기라고 했는데 다시 정하지 못했으면 plan 은 앞의 것이다
            StopRule r = rules.computeIfAbsent(e.getKey(), k -> new StopRule());
            Integer adj = live.get(e.getValue());
            if (adj == null) {
                r.absent();
                continue;
            }
            StopRule.Do d = r.running(now, adj);
            if (d != StopRule.Do.NOTHING) todo.put(e.getKey(), d);
        }
        Set<String> using = Set.of();
        if (!todo.isEmpty()) {
            try {
                using = StopList.busy(port);
            } catch (IOException e) {
                port.log("쓰는 중인 앱을 묻지 못함: 이번에는 끄지 않음", e);
                return -1;
            }
        }
        synchronized (this) {
            busy.clear();
            for (String p : todo.keySet()) if (using.contains(p)) busy.add(p);
        }
        int n = 0;
        for (String p : new TreeSet<>(todo.keySet())) {
            if (using.contains(p)) continue;
            synchronized (this) {
                if (swept && n >= PER_SCAN) break;
            }
            if (act(p, todo.get(p), rules.get(p))) n++;
        }
        return n;
    }

    private boolean act(String app, StopRule.Do what, StopRule r) {
        synchronized (work) {
            if (!mine()) return false;
            if (what == StopRule.Do.SQUEEZE) {
                if (squeeze(app)) r.squeezed();
                else {
                    r.leave();
                    what = StopRule.Do.LEAVE;
                }
            }
            if (what == StopRule.Do.LEAVE) {
                port.log("계속 다시 떠서 둠: " + app);
                synchronized (this) { left.add(app); }
                return false;
            }
            try {
                port.run("cmd", "activity", "stop-app", "--user", "0", app);
            } catch (IOException e) {
                port.log("끄지 못함: " + app, e);
            }
            r.stopped(port.now());   // 끄지 못한 것도 센다: 안 되는 일을 되풀이하지 않게
            synchronized (this) { stops++; }
            return true;
        }
    }

    /** 먼저 적고 막는다. 사람이 이미 막아 둔 앱은 적지도 막지도 않는다: 되돌릴 때 풀어 버리게 된다 */
    private boolean squeeze(String app) {
        try {
            if (blocked(app)) return false;
            Set<String> all = port.recorded();
            all.add(app);
            port.keepRecord(all);
            if (!port.recorded().contains(app)) return false;
            port.run("cmd", "appops", "set", "--user", "0", app, OP, "ignore");
            port.log("자꾸 다시 떠서 뒤에서 돌지 못하게 함: " + app);
            return true;
        } catch (IOException e) {
            port.log("뒤에서 돌기를 막지 못함: " + app, e);
            return false;
        }
    }
}
