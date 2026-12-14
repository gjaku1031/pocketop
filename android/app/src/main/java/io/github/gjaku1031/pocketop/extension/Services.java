package io.github.gjaku1031.pocketop.extension;

import android.util.Log;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CountDownLatch;
import java.util.function.IntConsumer;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * 깔린 확장의 저절로 도는 프로그램 (규격 3.9, ADR-0046). 게스트에 systemd 가 없어 앱이 띄우고 지켜보고 내린다.
 * <p>
 * 무엇이 떠 있어야 하는지는 {@link #settle} 하나가 엔진의 기록에서 다시 정한다. 무슨 일이 있었는지(설치, 실패한 업데이트, 제거)는 묻지 않는다:
 * 일하는 동안 {@link #hold} 로 내려 두었다가 놓으면, 어떻게 끝났든 그때 깔려 있는 판의 것이 뜬다.
 * <p>
 * 상태는 서비스 스레드 하나만 만진다 ({@link Port#post}): 내리느라 기다리는 동안 다른 것이 띄우지 못한다.
 * 폰의 것은 {@link Port} 뒤에 있어 안드로이드 없이 돈다 (단위 시험).
 */
public final class Services {
    private static final String TAG = "DeckExtRun";
    /** 이만큼 돌았으면 제대로 뜬 것이다: 간격과 죽은 횟수를 처음부터 다시 센다 */
    static final long STEADY_MS = 60_000;
    /** 다시 띄우기까지의 간격: 처음 값에서 두 배씩, 상한까지 */
    static final long FIRST_DELAY_MS = 1_000, MAX_DELAY_MS = 60_000;
    /** 제대로 뜨지 못하고 이만큼 이어서 죽으면 멈추고 '고장' 이다. 간격까지 합쳐 15초쯤이다 */
    static final int GIVE_UP = 5;
    /**
     * 확장을 올리거나 지울 때 끄지 않고 놓아 주는 것: desktop-terminal 1.0 이 바탕에 깔던 터미널 (#169 에서 뺐다). 그 안에 사람이 쓰던 셸이 있다.
     * 새 판의 기록에는 이 서비스가 없어, 놓아 준 뒤에는 닫으면 다시 뜨지 않는다. 모두 내릴 때와 앱이 새로 뜰 때는 다른 것처럼 내린다
     */
    static final String LET_GO = "service:desktop-terminal/window";
    /** startup 이 끝나야 하는 시간 (규격 3.9) */
    static final long STARTUP_MS = 30_000;

    /** 프로그램 하나의 이름 */
    record Key(String ext, Records.Program.Kind kind, String name) {
        /** 그 프로그램과 그것이 낳은 모든 프로세스의 환경에 남는 표시 (ext_engine.py 의 POCKETOP_RUN) */
        String mark() { return kind.word + ":" + ext + "/" + name; }
    }

    enum State {
        RUNNING,
        /** 죽어서 다시 띄우기를 기다린다 */
        WAITING,
        /** 할 일을 마쳤다 (startup, 다시 띄우지 않는 서비스). 남긴 프로세스는 있을 수 있다 */
        ENDED,
        /** 거듭 죽어 그만 띄운다 */
        BROKEN
    }

    /** 폰의 것 (운영은 {@link AndroidServicesPort}, 시험은 가짜) */
    interface Port extends MarkedProcesses.Phone {
        /** 엔진의 기록에 있는 확장 모두. 하다 만 것도 든다 */
        Map<String, Records.Entry> records();
        /** 설치 폴더가 제자리에 있다. 우분투를 다시 깔면 기록만 남고 (규격 5.4), 업데이트를 되돌리는 동안에도 새 판의 것은 이미 없다 */
        boolean placed(Records.Entry e);
        Fit.Ubuntu ubuntu();
        /** 데스크탑이 지금 떠 있나. 멈춘 데스크탑이면 답을 잠깐 기다린다 */
        boolean desktopUp();
        /** 띄운다. 끝나면 ended 에 끝 코드를 준다 (아무 스레드에서) */
        void start(Key key, boolean desktop, IntConsumer ended) throws IOException;
        long now();
        /** 서비스 스레드에서, delay 뒤에 (0 이면 온 차례대로) */
        void post(long delay, Runnable r);
    }

    /** 띄운 것 하나. 끝난 뒤에도 내릴 때까지 남는다: 그것이 낳은 프로세스를 함께 치워야 하고, startup 을 또 돌리지 않아야 한다 */
    private static final class Run {
        final Key key;
        final Records.Program program;
        State state;
        long since;
        /** 몇 번째로 띄웠나: 앞 프로세스의 늦은 소식을 가린다 */
        int launch;
        /** 이어서 {@link #STEADY_MS} 를 못 채운 횟수, 그 가운데 0 이 아닌 코드로 죽은 횟수 */
        int quick, deaths;

        Run(Key key, Records.Program program) { this.key = key; this.program = program; }
    }

    private final Port port;
    private final Runnable settled;
    /** 아래는 서비스 스레드만 */
    private final Map<Key, Run> runs = new LinkedHashMap<>();
    /** 이번에 이미 돈 startup → 데스크탑의 것인가. 업데이트로 내렸다 띄워도 다시 돌리지 않는다 */
    private final Map<Key, Boolean> started = new HashMap<>();
    /** 내려 둔 확장과 겹쳐 내린 횟수 */
    private final Map<String, Integer> held = new HashMap<>();
    private int allHeld;
    private long turns;
    private boolean on, desktop;
    /** 아무 스레드에서 읽는다 */
    private volatile Set<String> broken = Set.of();
    /** 프로그램을 띄워도 되는 확장 → 그렇게 된 차례. 내렸다가 다시 쓸 수 있게 되면 번호가 달라진다 */
    private volatile Map<String, Long> ready = Map.of();
    private volatile String described = "";

    /**
     * @param settled 깔린 것이 달라졌을 수 있다 ({@link Declared#refresh}, {@link ExtensionSettings#settled}). 서비스 스레드에서, 새 프로그램을
     *                띄우기 앞에 부른다: 프로그램이 뜨자마자 제 설정값을 읽는다. 내려 둔 것이 있는 동안, 곧 깔거나 지우거나 우분투를 갈아
     *                끼우는 도중에는 부르지 않고 끝난 뒤에 한 번 부른다
     */
    public Services(Port port, Runnable settled) {
        this.port = port;
        this.settled = settled;
    }

    // ================= 밖에서 (아무 스레드) =================
    /** 우분투를 쓰기 시작했다 (앱이 떴다). 지난 앱이 죽으며 남긴 것부터 치운다: 그대로 두면 두 벌이 된다 */
    public void on() {
        port.post(0, () -> {
            if (on) return;
            on = true;
            sweep(mark -> true);
            // 메인 프로세스만 다시 떴으면 데스크탑은 돌고 있고, 떴다는 말(desktop)은 화면이 붙어야 온다 (F-150)
            if (port.desktopUp()) desktop = true;
            settle();
        });
    }

    /** 모두 내리고 다시 띄우지 않는다 (종료 타일). 다 내려가기를 기다리지 않는다 */
    public void off() { port.post(0, () -> { on = false; settle(); }); }

    /** 데스크탑이 떴거나 내려갔다 */
    public void desktop(boolean up) { port.post(0, () -> { desktop = up; settle(); }); }

    /** 우분투가 깔렸거나 바뀌었다: 떠 있어야 할 것을 다시 정한다 */
    public void refresh() { port.post(0, this::settle); }

    /**
     * 그 확장들의 것을 내린다. 사람이 띄운 것({@link Actions})도 함께다: 설치 폴더가 바뀐다. 다 내려가면 돌아온다.
     * 돌려준 것을 부르면 그때 깔려 있는 대로 다시 띄운다. 사람이 띄운 것은 사람이 다시 띄운다
     */
    public Runnable hold(Collection<String> ids) {
        List<String> all = List.copyOf(ids);
        return hold(mark -> all.contains(ExtensionRun.ext(mark)) && !mark.equals(LET_GO), () -> {
            all.forEach(id -> held.merge(id, 1, Integer::sum));
            if (all.contains(ExtensionRun.ext(LET_GO))) runs.keySet().removeIf(key -> key.mark().equals(LET_GO));
        }, () -> all.forEach(id -> held.computeIfPresent(id, (k, n) -> n > 1 ? n - 1 : null)));
    }

    /** 모두 내린다 (우분투를 갈아 끼우거나 백업하거나 데스크탑을 지울 때). 그동안 {@link #ubuntuOff} 가 없었으면 이미 돈 startup 은 다시 돌지 않는다 */
    public Runnable holdAll() { return hold(mark -> true, () -> allHeld++, () -> allHeld--); }

    /** 우분투의 프로그램을 모두 끝낸다 ({@code GuestInstall.stopGuest}). 이 뒤에 띄우는 것은 우분투가 새로 켜진 것이라 startup 도 다시 돈다 */
    public void ubuntuOff() { port.post(0, started::clear); }

    private Runnable hold(Predicate<String> theirs, Runnable take, Runnable give) {
        CountDownLatch down = new CountDownLatch(1);
        port.post(0, () -> {
            take.run();
            try {
                settle();
                sweep(theirs);
            } finally { down.countDown(); }
        });
        boolean interrupted = false;
        for (;;) {
            try {
                down.await();   // 내리는 시간에는 상한이 있다 (stop)
                break;
            } catch (InterruptedException e) {
                interrupted = true;
            }
        }
        if (interrupted) Thread.currentThread().interrupt();
        return () -> port.post(0, () -> { give.run(); settle(); });
    }

    /** 거듭 죽어 멈춘 프로그램이 있는 확장 (마켓의 '고장', 규격 5.5) */
    public Set<String> broken() { return broken; }

    /** 그 확장의 프로그램을 지금 띄워도 된다: 우분투를 쓰고 있고, 깔려 있고, 내려 두지 않았고, 쉬지 않는다 */
    public boolean ready(String ext) { return turn(ext) != 0; }

    /** {@link #ready} 가 아니면 0, 맞으면 그렇게 된 차례의 번호. 띄운 쪽이 쥐고 있다가 견주면 그 사이에 내렸는지를 안다: 내렸다가 벌써 놓았어도 */
    public long turn(String ext) { return ready.getOrDefault(ext, 0L); }

    /** 디버그 명령의 답: 프로그램마다 한 줄 */
    @NotShown("디버그 인텐트의 답")
    public String describe() { return described.isEmpty() ? "없음" : described; }

    // ================= 무엇이 떠 있어야 하나 (아래는 모두 서비스 스레드) =================
    /** 프로그램을 띄워도 되는 확장 */
    private List<Records.Entry> usable(Collection<Records.Entry> records) {
        List<Records.Entry> out = new ArrayList<>();
        Fit.Ubuntu ubuntu = !on || allHeld > 0 ? Fit.Ubuntu.NONE : port.ubuntu();
        for (Records.Entry e : records) {
            if (!e.installed() || held.containsKey(e.id()) || ubuntu == Fit.Ubuntu.NONE || !port.placed(e)) continue;
            if (e.ubuntu().equals("desktop") && ubuntu != Fit.Ubuntu.DESKTOP) continue;   // 쉼 (규격 3.2)
            out.add(e);
        }
        return out;
    }

    /** 떠 있는 것을 떠 있어야 할 것에 맞춘다. 이미 맞는 것은 건드리지 않는다 */
    private void settle() {
        Map<String, Records.Entry> records = port.records();
        List<Records.Entry> usable = usable(records.values());
        Map<String, Long> now = new HashMap<>();
        for (Records.Entry e : usable) now.put(e.id(), ready(e.id()) ? turn(e.id()) : ++turns);
        ready = now;   // 내리기 전에: 내리는 사이에 새로 뜨지 않고, 내린 것의 끝을 실패로 치지 않게
        Map<Key, Records.Program> want = new LinkedHashMap<>();
        for (Records.Entry e : usable) for (Records.Program p : e.programs()) if (!p.desktop() || desktop) want.put(new Key(e.id(), p.kind(), p.id()), p);
        stop(runs.values().stream().filter(r -> !r.program.equals(want.get(r.key))).collect(Collectors.toList()));
        // 지워진 확장의 것만 잊는다 (기록이 없다). 설치 폴더만 없는 것은 되돌리는 중일 수 있다
        started.entrySet().removeIf(s -> !on || s.getValue() && !desktop || !records.containsKey(s.getKey().ext()));
        if (on && allHeld == 0 && held.isEmpty()) settled.run();
        want.forEach((key, p) -> {
            if (runs.containsKey(key) || p.kind() == Records.Program.Kind.STARTUP && started.put(key, p.desktop()) != null) return;
            Run r = new Run(key, p);
            runs.put(key, r);
            launch(r);
        });
        tell();
    }

    // ================= 띄우고 지켜보기 =================
    private void launch(Run r) {
        int n = ++r.launch;
        r.state = State.RUNNING;
        r.since = port.now();
        try {
            port.start(r.key, r.program.desktop(), code -> port.post(0, () -> ended(r, n, code)));
            Log.i(TAG, "띄움: " + r.key.mark() + (n > 1 ? " (" + n + "번째)" : ""));
        } catch (IOException e) {
            Log.w(TAG, "띄우지 못함: " + r.key.mark(), e);
            port.post(0, () -> ended(r, n, -1));
        }
        if (r.key.kind() == Records.Program.Kind.STARTUP) port.post(STARTUP_MS, () -> {
            if (!current(r, n) || r.state != State.RUNNING) return;
            Log.w(TAG, r.key.mark() + " 이(가) " + STARTUP_MS / 1000 + "초 안에 끝나지 않아 내림");
            r.state = State.ENDED;
            sweep(r.key.mark()::equals);
            tell();
        });
    }

    private boolean current(Run r, int launch) { return runs.get(r.key) == r && r.launch == launch; }

    private void ended(Run r, int launch, int code) {
        if (!current(r, launch) || r.state != State.RUNNING) return;   // 우리가 내렸다
        long ran = port.now() - r.since;
        Log.i(TAG, "끝남: " + r.key.mark() + " 코드 " + code + ", " + ran / 1000 + "초 돎");
        Records.Program.Restart restart = r.program.restart();
        if (r.key.kind() == Records.Program.Kind.STARTUP || restart == Records.Program.Restart.NEVER || restart == Records.Program.Restart.ON_FAILURE && code == 0) {
            r.state = State.ENDED;
            tell();
            return;
        }
        sweep(r.key.mark()::equals);   // 낳아 둔 것이 새로 띄울 것과 겹치지 않게
        if (ran >= STEADY_MS) r.quick = r.deaths = 0;
        r.quick++;
        if (!noDesktop(r)) r.deaths = code == 0 ? 0 : r.deaths + 1;
        if (r.deaths >= GIVE_UP) {
            r.state = State.BROKEN;
            Log.w(TAG, r.key.mark() + " 이(가) 거듭 죽어 그만 띄움");
        } else {
            later(r);
        }
        tell();
    }

    /** 화면이 없어져 함께 죽은 것은 프로그램의 잘못이 아니다: 고장으로 세지 않고, 화면이 돌아올 때까지 띄우지 않는다. 데스크탑이 아주 내려갔으면 {@link #desktop} 이 내린다 */
    private boolean noDesktop(Run r) { return r.program.desktop() && !port.desktopUp(); }

    private void later(Run r) {
        int launch = r.launch;
        r.state = State.WAITING;
        port.post(delay(r.quick), () -> {
            if (!current(r, launch) || r.state != State.WAITING) return;
            if (noDesktop(r)) {
                r.quick++;
                later(r);
            } else {
                launch(r);
                tell();
            }
        });
    }

    /** @param quick 이어서 일찍 끝난 횟수, 1부터 */
    static long delay(int quick) { return Math.min(MAX_DELAY_MS, FIRST_DELAY_MS << Math.min(quick - 1, 10)); }

    // ================= 내리기 =================
    private void stop(List<Run> gone) {
        if (gone.isEmpty()) return;
        Set<String> marks = gone.stream().map(r -> r.key.mark()).collect(Collectors.toSet());
        for (Run r : gone) runs.remove(r.key);   // 먼저 뺀다: 끝났다는 소식이 다시 띄우지 않게
        Log.i(TAG, "내림: " + marks);
        sweep(marks::contains);
    }

    private void sweep(Predicate<String> mark) { MarkedProcesses.end(port, mark); }

    @NotShown("디버그 인텐트의 답")
    private void tell() {
        Set<String> bad = new TreeSet<>();
        List<String> lines = new ArrayList<>();
        for (Run r : runs.values()) {
            if (r.state == State.BROKEN) bad.add(r.key.ext());
            lines.add(r.key.mark() + " " + r.state + " " + r.launch + "번째");
        }
        broken = Set.copyOf(bad);
        described = String.join(" | ", lines);
    }
}
