package io.github.gjaku1031.pocketop.vm;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import io.github.gjaku1031.pocketop.R;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;
import java.util.function.LongSupplier;

/**
 * 모니터 안내가 말할 가상 머신의 지금: 켜지는 중이면 어디까지 왔는지, 꺼져 있으면 왜인지. 메인 프로세스에서 상태를 듣는다.
 * 데스크탑이 떴는지는 {@code :gpu} 가 알고 여기서는 모른다.
 */
public final class VmStage {
    /** 켜지는 차례 */
    public enum Step {
        /** 가상 머신은 켜졌고 디스크의 우분투가 아직 답하지 않는다 */
        UBUNTU,
        /** 디스크를 살피거나 고친다. 그동안은 initrd 가 답한다 */
        DISK,
        /** 우분투가 답한다. 남은 것은 데스크탑이다 */
        DESKTOP
    }

    /**
     * 한때의 답.
     *
     * @param step       켜지는 차례. 꺼져 있거나 끄는 중이거나 모르면 null
     * @param stepMs     그 차례가 된 뒤 흐른 시간 (ms)
     * @param diskBroken 디스크를 읽거나 고치지 못해 켜지다 말았다. 가상 머신은 스스로 꺼지지 않는다
     * @param why        꺼져 있는 까닭의 글. 부른 스레드의 언어다. 켜져 있거나, 우분투 안에서 껐거나, 모르면 null
     * @param todo       그때 할 일의 글 ({@code R.string}). 까닭의 글에 있거나 까닭이 없으면 0
     * @param tile       폰의 타일에 적을 글 ({@code R.string}). 따로 없으면 0
     */
    public record Now(Step step, long stepMs, boolean diskBroken, String why, int todo, int tile) { }

    private final Executor main;
    private final LongSupplier clock;
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    private VmStatus last;
    private Step step;
    private long since;

    /**
     * 상태를 듣기 시작한다.
     *
     * @param machine 가상 머신에 닿는 길. 닫지 않는다
     */
    public VmStage(VmClient machine) { this(machine, new Handler(Looper.getMainLooper())::post, SystemClock::elapsedRealtime); }

    VmStage(VmDesk.Remote machine, Executor main, LongSupplier clock) {
        this.main = main;
        this.clock = clock;
        machine.watch(this::heard);
    }

    private void heard(VmStatus s) {
        synchronized (this) {
            VmStatus was = last;
            last = s;
            Step now = step(s);
            Step before = step;
            if (now != before || was == null || was.run() != s.run()) since = clock.getAsLong();
            step = now;
            // 담은 스왑의 양처럼 안내와 상관없는 것도 온다
            if (was != null && was.state() == s.state() && was.disk() == s.disk() && now == before && java.util.Objects.equals(was.why(), s.why())) return;
        }
        for (Runnable r : listeners) main.execute(r);
    }

    private static Step step(VmStatus s) {
        if (s.state() != VmClient.State.STARTING && s.state() != VmClient.State.UP) return null;
        if (s.disk() == VmStatus.Disk.CHECKING) return Step.DISK;
        return s.ubuntu() == VmClient.Ubuntu.ABSENT ? Step.UBUNTU : Step.DESKTOP;
    }

    /**
     * 지금.
     *
     * @param nowMs 지금 시각 ({@link SystemClock#elapsedRealtime})
     * @return 마지막으로 들은 상태로 만든 답
     */
    public synchronized Now now(long nowMs) {
        if (last == null) return new Now(null, 0, false, null, 0, 0);
        VmWhy why = last.why();
        // 끄는 중의 까닭은 꺼진 뒤에 말한다. 끊고도 멈춘 것을 보지 못한 것은 거기서 끝이다
        if (why != null && (last.live() && why.kind() != VmWhy.Kind.STUCK || why.kind() == VmWhy.Kind.GUEST_OFF)) why = null;
        return new Now(step, nowMs - since, last.live() && last.disk() == VmStatus.Disk.BROKEN, why == null ? null : why.text(), why == null ? 0 : why.todo(),
                why != null && why.kind() == VmWhy.Kind.STORAGE ? R.string.home_desktop_no_storage : 0);
    }

    /** @return 우분투에 준 폰의 메모리 (kB): 가상 머신의 메모리와 담아 둔 스왑. 꺼져 있으면 0, 아직 모르면 -1 */
    public synchronized long ubuntuKb() {
        return last == null ? -1 : last.live() ? (last.memMb() + last.swap().heldMb()) * 1024L : 0;
    }

    /**
     * {@link #now} 의 답이 시간 말고 다른 것으로 바뀔 때마다 듣는다.
     *
     * @param r 메인 스레드에서 부를 것
     */
    public void add(Runnable r) { listeners.add(r); }

    /**
     * 그만 듣는다. 이미 보낸 것은 한 번 더 올 수 있다.
     *
     * @param r {@link #add} 에 넘긴 것
     */
    public void remove(Runnable r) { listeners.remove(r); }
}
