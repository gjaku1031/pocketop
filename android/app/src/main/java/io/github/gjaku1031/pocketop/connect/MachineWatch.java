package io.github.gjaku1031.pocketop.connect;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import io.github.gjaku1031.pocketop.guest.LinuxRuntime;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;

/**
 * 상단 바 머신 칩의 값 (#372). 두 박자가 따로 돈다:
 * <ul>
 * <li>붙은 herdr 보기 ({@link HerdrTarget}, {@link #TARGET_MS}마다 파일 하나 읽기): herdr 에서 빠지면 이 안에 칩이 숨는다
 *     (12-05 실기: 들여다보기 뒤에 붙여 읽던 때는 15~20초 걸렸다).</li>
 * <li>머신 들여다보기 ({@link MachineProbe}, 붙여 둔 ssh 위에서): {@link #SLOW_MS}마다, 모니터링 창이 열려 있으면 {@link #FAST_MS}마다.</li>
 * </ul>
 * 로컬 셸·로컬 herdr 이면 머신이 없어 칩이 숨는다. 시작·멈춤·읽기는 메인 스레드에서, 바뀌면 {@code changed} 를 메인 스레드에서 부른다.
 */
public final class MachineWatch {
    /** 붙은 herdr 보기 · 칩만 볼 때 들여다보기 · 모니터링 창이 열렸을 때 */
    public static final long TARGET_MS = 2_000, SLOW_MS = 10_000, FAST_MS = 2_000;
    private static final ExecutorService PROBE_IO = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "pocketop-machine-watch");
        t.setDaemon(true);
        return t;
    });
    private static final ExecutorService TARGET_IO = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "pocketop-herdr-target");
        t.setDaemon(true);
        return t;
    });

    /** 메인 스레드 박자 (진짜는 Handler, 시험은 손으로 돌리는 줄, #377) */
    public interface Main {
        void post(Runnable r);
        void postDelayed(Runnable r, long ms);
        void remove(Runnable r);
    }

    /** 바깥 일: 붙은 herdr 읽기·머신 들여다보기 (진짜는 파일·ssh, 시험은 가짜) */
    public interface Io {
        String attached();
        MachineStats probe(String host, long deadlineMs);
        void target(Runnable r);
        void probe(Runnable r);
    }

    private final Main main;
    private final Io io;
    private final Runnable changed;
    private final BooleanSupplier active;

    private boolean running, fast, busy, targetBusy;
    private String target;
    private MachineStats stats;
    /** 붙은 머신이 있는데 마지막 들여다보기가 실패했다 (옛 값을 그대로 보인다) */
    private boolean failing;
    /** 마지막으로 값을 받은 때 (벽시계 ms, 없으면 0) */
    private long statsAt;
    private long probeStarted;

    /**
     * @param active 지금 들여다볼 만한가 (모니터 앱이 터미널·데스크탑일 때: 데스크탑은 위 메뉴 막대가 같은 값을 보인다, #418). 아니면 붙은 herdr 만 본다
     * @param changed 값·붙은 머신이 바뀜 (메인 스레드)
     */
    public MachineWatch(BooleanSupplier active, Runnable changed) { this(handlerMain(), realIo(), active, changed); }

    MachineWatch(Main main, Io io, BooleanSupplier active, Runnable changed) {
        this.main = main;
        this.io = io;
        this.active = active;
        this.changed = changed;
    }

    private static Main handlerMain() {
        Handler h = new Handler(Looper.getMainLooper());
        return new Main() {
            @Override public void post(Runnable r) { h.post(r); }
            @Override public void postDelayed(Runnable r, long ms) { h.postDelayed(r, ms); }
            @Override public void remove(Runnable r) { h.removeCallbacks(r); }
        };
    }

    private static Io realIo() {
        return new Io() {
            @Override public String attached() { return readAttached(); }
            @Override public MachineStats probe(String host, long deadlineMs) { return MachineProbe.run(host, deadlineMs); }
            @Override public void target(Runnable r) { TARGET_IO.execute(r); }
            @Override public void probe(Runnable r) { PROBE_IO.execute(r); }
        };
    }

    private final Runnable targetTick = this::targetTick, probeTick = this::probeTick;

    /**
     * 보기 시작 (두 번 불러도 하나만 돈다). 멈추기 전에 붙은 머신이 있었으면 들여다보기도 다시 건다:
     * 모니터를 다시 꽂으면(stop → start) 붙은 머신이 그대로라 {@link #setTarget} 이 아무것도 하지 않아 값이 멈췄었다 (#377)
     */
    public void start() {
        if (running) return;
        running = true;
        main.remove(targetTick);
        main.remove(probeTick);
        main.post(targetTick);
        if (target != null && !busy) main.post(probeTick);
    }

    /** 멈춘다. 돌던 일은 끝나도 버린다 */
    public void stop() {
        running = false;
        main.remove(targetTick);
        main.remove(probeTick);
    }

    /** 모니터링 창이 열림·닫힘: 2초·10초 박자. 열릴 땐 곧바로 한 번 */
    public void setFast(boolean on) {
        if (fast == on) return;
        fast = on;
        if (on && running && !busy && target != null) { main.remove(probeTick); main.post(probeTick); }
    }

    /** 붙은 머신 이름 (없으면 null: 칩을 숨긴다) */
    public String target() { return target; }
    /** 마지막 값 (아직 없으면 null) */
    public MachineStats stats() { return stats; }
    public boolean failing() { return failing; }
    public long statsAt() { return statsAt; }
    /** 지금 들여다보기 박자 (ms) */
    public long period() { return fast ? FAST_MS : SLOW_MS; }

    private void targetTick() {
        if (!running || targetBusy) return;
        targetBusy = true;
        io.target(() -> {
            String t = HerdrTarget.machine(io.attached());
            main.post(() -> {
                targetBusy = false;
                if (!running) return;
                setTarget(t);
                main.postDelayed(targetTick, TARGET_MS);
            });
        });
    }

    private void setTarget(String t) {
        if (t == null ? target == null : t.equals(target)) return;
        // 다른 머신이 됐거나 붙은 머신이 없어졌다: 옛 머신의 값·그래프는 버린다
        Log.i(GuestSsh.TAG, "붙은 머신: " + (target == null ? "없음" : target) + " → " + (t == null ? "없음" : t));
        target = t;
        MachineLink.keep(t);
        stats = null;
        statsAt = 0;
        failing = false;
        main.remove(probeTick);
        if (t != null && !busy) main.post(probeTick);
        changed.run();
    }

    private void probeTick() {
        String t = target;
        if (!running || busy || t == null) return;
        if (!active.getAsBoolean()) { main.postDelayed(probeTick, period()); return; }
        busy = true;
        probeStarted = SystemClock.elapsedRealtime();
        long deadline = fast ? 5_000 : 8_000;
        io.probe(() -> {
            MachineStats s = io.probe(t, deadline);
            main.post(() -> probed(t, s));
        });
    }

    private void probed(String t, MachineStats s) {
        busy = false;
        if (!running || !t.equals(target)) { if (running && target != null) main.post(probeTick); return; }
        if (s != null) {
            stats = s;
            statsAt = System.currentTimeMillis();
            failing = false;
        } else failing = true;
        changed.run();
        main.postDelayed(probeTick, Math.max(200, period() - (SystemClock.elapsedRealtime() - probeStarted)));
    }

    /**
     * 게스트 /run/pocketop/herdr-target (앱 files/.wayland-rt) → 붙은 herdr: 머신 이름·{@link HerdrTarget#LOCAL}·없음(null).
     * 폰 터미널·데스크탑 터미널 중 마지막으로 붙어 아직 도는 것 (#412, 줄이 붙은 차례로 쌓인다).
     * 쓴 셸이 죽어 남은 줄은 없는 것으로 본다. 지우지 않는다: 지우기 직전에 새 pocketop-herdr 가 쓴 표시를 지울 수 있다 (#377).
     * 다음에 표시를 고치는 pocketop-herdr 가 지운다. 뒷 스레드에서 (파일 하나 읽기)
     */
    public static String readAttached() {
        if (LinuxRuntime.context() == null) return null;
        File f = LinuxRuntime.guestRun(HerdrTarget.FILE);
        if (!f.isFile()) return null;
        String a;
        try {
            String text = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            a = HerdrTarget.parse(text, pid -> new File("/proc/" + pid).exists());
        } catch (IOException e) {
            return null;
        }
        return HerdrTarget.STALE.equals(a) ? null : a;
    }
}
