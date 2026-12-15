package io.github.gjaku1031.pocketop.widget;

import io.github.gjaku1031.pocketop.widget.Widget.Shape;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * 위젯의 값을 언제 읽는가 (결정 38, 확장 규격 3.6 의 "도는 규칙"). 그리는 것은 {@link Screen} 이 한다.
 * <ul>
 * <li>보이는 동안({@link #start}~{@link #stop})만 돈다. 숨으면 돌던 명령을 죽인다.</li>
 * <li>명령은 선언한 간격으로, 같은 위젯을 겹쳐 띄우지 않고, 모두 합쳐 한 번에 {@link #AT_ONCE} 개까지 돈다.</li>
 * <li>{@link #TIMEOUT_MS} 안에 끝나지 않으면 죽이고 실패로 친다. 잇달아 {@link #GIVE_UP} 번 실패하면 멈추고, 사람이 누르면({@link #retry}) 한 번 더 해 본다.</li>
 * <li>우분투가 꺼져 있으면 명령을 띄우지 않고 "—" 를 보인다. 켜지면 바로 다시 읽는다.</li>
 * <li>앱에 든 원천은 값이 바뀔 때 스스로 알린다. 같은 원천을 여러 위젯이 써도 한 번만 연다.</li>
 * </ul>
 * 안드로이드 클래스를 쓰지 않는다. 모든 일은 한 스레드(앱에서는 메인)에서 한다.
 */
public final class WidgetEngine {
    public static final long TIMEOUT_MS = 2_000;
    /** 잇달아 이만큼 실패하면 멈춘다: 잠깐 바쁜 폰의 시간 초과 한두 번으로는 멈추지 않게 */
    static final int GIVE_UP = 3;
    /** 한 번에 도는 명령. 폰 화면이 나타날 때 여럿이 한꺼번에 떠서 시간 초과가 나지 않게 */
    static final int AT_ONCE = 2;
    private static final long MIN_EVERY_MS = Widget.MIN_EVERY_SEC * 1000L;
    /** 우분투가 켜졌는지 보는 간격. 켜고 꺼짐을 한 번에 알려 주는 곳이 없다: 데스크탑과 폰 터미널이 따로 산다 */
    static final long GUEST_WATCH_MS = MIN_EVERY_MS;
    /** 그래프가 이어 그리는 지난 값의 수 */
    public static final int HISTORY = 60;

    /** 앱에 든 원천. 열면 지금 값부터 낸다. 돌려준 것을 부르면 그만 낸다 */
    public interface Source { Runnable open(Consumer<WidgetValue> out); }

    /** 게스트 쪽 */
    public interface Guest {
        /** 우분투가 켜져 있다. 여기서 켜지 않는다 */
        boolean up();

        /**
         * 명령을 띄운다. 끝나면 done 을 한 번 부른다 (엔진의 스레드에서).
         * 돌려준 것을 부르면 명령을 죽인다. 그 뒤의 done 은 엔진이 버린다
         */
        Runnable run(Widget.Command command, Consumer<Outcome> done);
    }

    /** 명령이 실패한 까닭 */
    public enum Failure {
        /** {@link #TIMEOUT_MS} 안에 끝나지 않음 */
        TIMEOUT,
        /** 그런 명령이 없거나 띄울 수 없음 */
        MISSING,
        /** 0 이 아닌 코드로 끝남 */
        EXIT,
        /** 낸 것이 비었거나 읽을 수 없음 */
        OUTPUT
    }

    /** 명령 한 번의 끝: 값이나 까닭 가운데 하나 */
    public record Outcome(WidgetValue value, Failure why) {
        public static Outcome of(WidgetValue v) { return new Outcome(v, null); }
        public static Outcome failed(Failure why) { return new Outcome(null, why); }
    }

    /** 늦춰 돌리기. 돌려준 것을 부르면 취소한다 */
    public interface Timer { Runnable after(long ms, Runnable r); }

    public interface Screen { void show(Shown s); }

    /**
     * 위젯 하나에 보일 것.
     *
     * @param history {@link Shape#GRAPH} 의 지난 값 (오래된 것부터). 다른 모양은 비었다
     * @param why     거듭 실패해 멈췄으면 마지막 실패의 까닭, 아니면 null. 멈췄을 때 value 는 마지막으로 읽은 값이다
     */
    public record Shown(Widget widget, WidgetValue value, List<Float> history, Failure why) {
        public boolean stopped() { return why != null; }
    }

    private static final class Cell {
        final Widget widget;
        WidgetValue value = WidgetValue.NONE;
        final ArrayDeque<Float> history = new ArrayDeque<>();
        int failures;
        /** 마지막 실패의 까닭 */
        Failure why;
        /** 마지막으로 띄운 때와, 다음에 띄울 때 */
        long startedAt = -MIN_EVERY_MS, nextAt;
        /** 기다리는 것을 취소하기. 없으면 null */
        Runnable waiting;
        /** 도는 명령을 죽이기. 없으면 null */
        Runnable kill;

        Cell(Widget widget) { this.widget = widget; }

        boolean stopped() { return failures >= GIVE_UP; }
        /** 보일 값이 없다: 간격이 긴 위젯이 다음 때까지 비어 있지 않게 당긴다. 가장 짧은 간격은 지킨다 */
        void soon() { nextAt = Math.min(nextAt, startedAt + MIN_EVERY_MS); }

        Widget.Command command() { return widget.source() instanceof Widget.Command c ? c : null; }
    }

    private final Map<String, Source> sources;
    private final Guest guest;
    private final Timer timer;
    private final LongSupplier clock;
    private final Screen screen;

    private final Map<String, Cell> cells = new LinkedHashMap<>();
    /** 열어 둔 원천의 이름 → 닫기 */
    private final Map<String, Runnable> open = new HashMap<>();
    /** 돌 차례를 기다리는 것 */
    private final ArrayDeque<Cell> queue = new ArrayDeque<>();
    private int running;
    private boolean visible, guestUp;
    private Runnable guestWatch;

    /**
     * @param sources 앱에 든 원천의 이름 → 원천
     * @param clock   ms. 뒤로 가지 않는 시계
     */
    public WidgetEngine(Map<String, Source> sources, Guest guest, Timer timer, LongSupplier clock, Screen screen) {
        this.sources = Map.copyOf(sources);
        this.guest = guest;
        this.timer = timer;
        this.clock = clock;
        this.screen = screen;
    }

    /** 보일 위젯을 바꾼다. 그대로인 위젯은 읽은 값과 다음 때를 이어 간다 */
    public void set(Collection<Widget> widgets) {
        boolean was = visible;
        stop();
        Map<String, Cell> before = new HashMap<>(cells);
        cells.clear();
        for (Widget w : widgets) {
            Cell old = before.get(w.id());
            cells.put(w.id(), old != null && old.widget.equals(w) ? old : new Cell(w));
        }
        for (Cell c : cells.values()) show(c);
        if (was) start();
    }

    public void start() {
        if (visible) return;
        visible = true;
        for (Cell c : cells.values()) if (c.widget.source() instanceof Widget.Builtin b) open(b.name());
        if (cells.values().stream().noneMatch(c -> c.command() != null)) return;
        guest(guest.up());
        guestWatch = timer.after(GUEST_WATCH_MS, this::watchGuest);
    }

    public void stop() {
        if (!visible) return;
        visible = false;
        open.values().forEach(Runnable::run);
        open.clear();
        if (guestWatch != null) guestWatch.run();
        guestWatch = null;
        for (Cell c : cells.values()) halt(c);
    }

    /** 사람이 위젯을 눌렀다. 멈춘 위젯이면 한 번 다시 돌리고 true. 안 보이는 자리의 것은 다음에 보일 때 돈다 */
    public boolean retry(String id) {
        Cell c = cells.get(id);
        if (c == null || !c.stopped()) return false;
        if (!visible) {
            c.failures = 0;
            c.soon();
            show(c);
        } else if (guestUp && c.kill == null) enqueue(c);
        return true;
    }

    /** 지금 보이는 것 (디버그) */
    public List<Shown> shown() {
        List<Shown> out = new ArrayList<>();
        for (Cell c : cells.values()) out.add(shown(c));
        return out;
    }

    // ================= 앱에 든 원천 =================
    private void open(String name) {
        Source s = sources.get(name);
        if (s == null || open.containsKey(name)) return;
        open.put(name, () -> { });   // 여는 중에 값이 와도 두 번 열지 않게
        open.put(name, s.open(v -> {
            if (!visible) return;
            for (Cell c : cells.values()) if (c.widget.source() instanceof Widget.Builtin b && b.name().equals(name)) got(c, v);
        }));
    }

    // ================= 게스트 명령 =================
    private void watchGuest() {
        checkGuest();
        guestWatch = timer.after(GUEST_WATCH_MS, this::watchGuest);
    }

    private void checkGuest() {
        boolean up = guest.up();
        if (up != guestUp) guest(up);
    }

    /** 우분투가 켜졌거나 꺼졌다. 꺼지면 옛 값을 지우고, 켜지면 새로 시작한다 */
    private void guest(boolean up) {
        guestUp = up;
        for (Cell c : cells.values()) {
            if (c.command() == null) continue;
            if (up) { schedule(c); continue; }
            halt(c);
            c.soon();
            c.failures = 0;
            c.value = WidgetValue.NONE;
            show(c);
        }
    }

    private void schedule(Cell c) {
        if (c.waiting != null) c.waiting.run();
        c.waiting = c.stopped() ? null : timer.after(Math.max(0, c.nextAt - clock.getAsLong()), () -> { c.waiting = null; enqueue(c); });
    }

    private void enqueue(Cell c) {
        if (!queue.contains(c)) queue.add(c);
        pump();
    }

    private void pump() {
        while (running < AT_ONCE && !queue.isEmpty()) begin(queue.poll());
    }

    private void begin(Cell c) {
        if (!guest.up()) { checkGuest(); return; }
        running++;
        c.startedAt = clock.getAsLong();
        c.nextAt = c.startedAt + c.command().everySec() * 1000L;
        boolean[] over = {false};
        Runnable[] kill = {null}, timeout = {null};
        Consumer<Outcome> end = o -> {
            if (over[0]) return;
            over[0] = true;
            timeout[0].run();
            running--;
            c.kill = null;
            finished(c, o);
            pump();
        };
        timeout[0] = timer.after(TIMEOUT_MS, () -> { kill[0].run(); end.accept(Outcome.failed(Failure.TIMEOUT)); });
        c.kill = () -> {
            over[0] = true;
            timeout[0].run();
            kill[0].run();
            running--;
            c.kill = null;
            c.soon();
        };
        kill[0] = guest.run(c.command(), end);
    }

    private void finished(Cell c, Outcome o) {
        if (!guest.up()) { checkGuest(); return; }   // 우분투가 꺼지며 같이 죽은 것은 명령의 탓이 아니다
        if (o.why == null) {
            c.failures = 0;
            got(c, o.value);
        } else {
            c.why = o.why;
            c.failures = Math.min(GIVE_UP, c.failures + 1);
            if (c.stopped()) show(c);
        }
        schedule(c);
    }

    private void halt(Cell c) {
        if (c.waiting != null) c.waiting.run();
        c.waiting = null;
        queue.remove(c);
        if (c.kill != null) c.kill.run();
    }

    // ================= 보이기 =================
    private void got(Cell c, WidgetValue v) {
        c.value = v;
        if (c.widget.shape() == Shape.GRAPH && !Float.isNaN(v.value())) {
            c.history.add(v.value());
            if (c.history.size() > HISTORY) c.history.poll();
        }
        show(c);
    }

    private void show(Cell c) { screen.show(shown(c)); }

    private static Shown shown(Cell c) { return new Shown(c.widget, c.value, new ArrayList<>(c.history), c.stopped() ? c.why : null); }
}
