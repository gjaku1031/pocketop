package io.github.gjaku1031.pocketop.vm;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.log.LogRedact;
import io.github.gjaku1031.pocketop.text.Texts;

import java.io.Closeable;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

/** {@link VmPort} 의 구현: 상태를 들으며 끝날 때까지 기다린다. 부를 때마다 묶었다 풀어 {@code :vm} 프로세스를 붙잡아 두지 않는다 */
final class VmDesk implements VmPort {
    /** 가상 머신에 닿는 길. 폰에서는 {@link VmClient} */
    interface Remote {
        void watch(VmClient.StatusListener l);

        /** 다 깔린 우분투를 켠다. 덜 깔렸으면 {@link VmWhy.Kind#UNFINISHED} 로 거절된다 */
        void start(int memMb);

        /** 깔려고 켠다. 디스크를 만들 수 있는 길은 이것 하나다 */
        void install(VmDisks.Permit p);

        void stop(boolean force) throws IOException;

        /** 폰의 램을 스왑으로 쓸지 고른다 */
        void swap(SwapPlan.Choice choice) throws IOException;

        /** @param gainedMb 쉬는 앱을 정리해 는 메모리 (MB). 정리하지 못했으면 음수 */
        default void roomMade(int gainedMb) { }

        /** 닫을 때까지 켜라는 말을 모두 거절하게 한다 */
        void hold() throws IOException;

        void close();
    }

    /** {@code :vm} 프로세스가 뜨고 첫 상태가 오기까지 (ms) */
    private static final long BIND_MS = 20_000;
    /** 켜고 끄는 일의 한도는 {@link VmEngine.Times} 가 쥔다. 이것은 그것들이 다 지나고도 말이 없을 때다 (ms) */
    private static final long LONGEST_MS = 400_000;

    /** 앱이 내려가기 전에 끄는 한도: {@link VmEngine.Times#powerOff} 에 끊고 멈췄다는 말을 듣는 {@link VmEngine.Times#killed} 를 더하고 여유 (ms) */
    static final long QUIT_MS = 40_000;

    private final Supplier<Remote> remote;
    private final VmLog log;
    private final long quitMs;

    /** 폰의 메모리의 몫들을 읽는 길 */
    private final Supplier<PhoneMemory> memory;

    VmDesk(Supplier<Remote> remote, VmLog log, long quitMs) { this(remote, log, quitMs, () -> PhoneMemory.NONE); }

    VmDesk(Supplier<Remote> remote, VmLog log, long quitMs, Supplier<PhoneMemory> memory) {
        this.memory = memory;
        this.quitMs = quitMs;
        this.remote = remote;
        this.log = log;
    }

    /** 한 번의 부름 동안 받은 상태들 */
    private static final class Seen implements AutoCloseable {
        final Remote remote;
        private final List<VmStatus> queue = new ArrayList<>();

        Seen(Remote remote) {
            this.remote = remote;
            remote.watch(s -> {
                synchronized (queue) {
                    queue.add(s);
                    queue.notifyAll();
                }
            });
        }

        VmStatus until(Predicate<VmStatus> done, long ms, Consumer<String> progress) throws IOException {
            long by = System.nanoTime() / 1_000_000 + ms;
            VmClient.State said = null;
            while (true) {
                VmStatus s;
                synchronized (queue) {
                    while (queue.isEmpty()) {
                        long left = by - System.nanoTime() / 1_000_000;
                        if (left <= 0) throw new ShownFailure(() -> Texts.get(R.string.vm_no_reply));
                        try {
                            queue.wait(left);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            throw new InterruptedIOException();
                        }
                    }
                    s = queue.remove(0);
                }
                if (done.test(s)) return s;
                if (s.live() && s.state() != said) progress.accept(name(s.state()));
                said = s.state();
            }
        }

        @Override public void close() { remote.close(); }
    }

    private static String name(VmClient.State s) {
        return Texts.get(switch (s) {
            case OFF -> R.string.vm_off;
            case STARTING -> R.string.vm_starting;
            case UP -> R.string.vm_on;
            case STOPPING -> R.string.vm_stopping;
            case DIED -> R.string.vm_died;
        });
    }

    private static String headline(VmStatus s) { return name(s.state()) + (s.why() == null ? "" : ": " + s.why().text()); }

    private static String text(VmStatus s) {
        StringBuilder b = new StringBuilder(headline(s));
        if (s.memMb() > 0) {
            b.append('\n').append(Texts.get(R.string.vm_memory, s.memMb())).append('\n').append(Texts.get(R.string.vm_cores, s.cpus()))
                    .append('\n').append(Texts.get(s.network() ? R.string.vm_network_on : R.string.vm_network_off))
                    .append('\n').append(Texts.get(s.answers() ? R.string.vm_answers : R.string.vm_silent));
        }
        b.append('\n').append(Texts.get(R.string.vm_limit, s.limitMb()));
        b.append('\n').append(text(s.swap(), s.memMb() > 0));
        if (s.lessMb() != 0) b.append('\n').append(Texts.get(R.string.vm_less, s.lessMb(), VmEngine.DEFAULT_MB));
        if (s.before() != null && !s.before().equals(s.why())) b.append('\n').append(Texts.get(R.string.vm_before, s.before().text()));
        if (s.ended().count() > 0) b.append('\n').append(Texts.get(R.string.vm_ended, s.ended().count(), s.ended().last()));
        switch (s.disk()) {
            case CHECKING -> b.append('\n').append(Texts.get(R.string.vm_disk_checking));
            case REPAIRED -> b.append('\n').append(Texts.get(R.string.vm_disk_repaired));
            case BROKEN -> b.append('\n').append(Texts.get(R.string.vm_disk_broken));
            case FINE -> { }
        }
        return b.toString();
    }

    private static String text(VmStatus.Swap s, boolean on) {
        return Texts.get(R.string.vm_swap, switch (s.now()) {
            case NEEDLESS -> Texts.get(R.string.vm_swap_needless);
            case UNABLE -> Texts.get(R.string.vm_swap_unable);
            case OFF -> Texts.get(R.string.vm_swap_off);
            case WAITING -> on ? Texts.get(R.string.vm_swap_waiting) : Texts.get(R.string.vm_swap_ready, s.mb());
            case ON -> Texts.get(R.string.vm_swap_on, s.mb(), s.heldMb());
            case FULL -> Texts.get(R.string.vm_swap_full, s.mb(), s.heldMb());
            case FAILED -> Texts.get(R.string.vm_swap_failed);
        });
    }

    @Override public String swap(String choice) throws IOException {
        try (Seen seen = new Seen(remote.get())) {
            VmStatus s = seen.until(x -> true, BIND_MS, p -> { });
            if (choice == null) return text(s.swap(), s.memMb() > 0);
            seen.remote.swap(SwapPlan.Choice.valueOf(choice.toUpperCase(java.util.Locale.ROOT)));
            return Texts.get(s.live() ? R.string.vm_swap_next : R.string.vm_swap_set, choice);
        }
    }

    /** 끊었는데 멈추지 않는다: 더 기다려도 끝난다는 약속이 없다 */
    private static boolean stuck(VmStatus s) { return s.why() != null && s.why().kind() == VmWhy.Kind.STUCK; }

    private static ShownFailure failed(int text, VmStatus s) {
        return new ShownFailure(() -> Texts.get(text, s.why() == null ? name(s.state()) : s.why().text()));
    }

    @Override public String status() throws IOException {
        try (Seen seen = new Seen(remote.get())) {
            PhoneMemory m = memory.get();
            return text(seen.until(s -> true, BIND_MS, p -> { })) + (m.availableMb() < 0 ? "" : '\n' + Texts.get(R.string.vm_phone_memory, m.availableMb()))
                    + (m.gpuPoolMb() <= 0 ? "" : '\n' + Texts.get(R.string.vm_phone_gpu, Math.max(0, m.gpuMb()), m.gpuPoolMb()));
        }
    }

    @Override public String start(int memMb, Consumer<String> progress) throws IOException {
        try (Seen seen = new Seen(remote.get())) {
            VmStatus was = seen.until(s -> true, BIND_MS, progress);
            if (was.state() == VmClient.State.UP) return text(was);
            if (stuck(was)) throw failed(R.string.vm_start_failed, was);
            // 앞의 것이 제대로 꺼지지 못했으면 켜는 사람이 알아야 한다: 쓰던 파일이 상했을 수 있다
            if (!was.live() && was.why() != null && was.why().kind().cut) progress.accept(headline(was));
            seen.remote.start(memMb);
            // 켜는 중이던 것이면 그것을, 아니면 새로 켠 것을 기다린다
            boolean joined = was.state() == VmClient.State.STARTING;
            VmStatus end = seen.until(s -> stuck(s) || (joined || s.run() != was.run()) && (s.state() == VmClient.State.UP || !s.live()), LONGEST_MS, progress);
            if (end.state() != VmClient.State.UP) throw failed(R.string.vm_start_failed, end);
            return text(end);
        }
    }

    @Override public String stop(boolean force, Consumer<String> progress) throws IOException {
        try (Seen seen = new Seen(remote.get())) {
            VmStatus was = seen.until(s -> true, BIND_MS, progress);
            if (!was.live()) return text(was);
            seen.remote.stop(force);
            if (stuck(was)) throw failed(R.string.vm_stop_failed, was);
            // 꺼지자마자 다른 쪽이 켰으면 꺼진 상태는 지나가 버리고 새로 켠 것만 온다
            VmStatus end = seen.until(s -> !s.live() || stuck(s) || s.run() != was.run(), LONGEST_MS, progress);
            if (stuck(end)) throw failed(R.string.vm_stop_failed, end);
            return text(end);
        }
    }

    @Override public String powerOff() throws IOException {
        long by = System.nanoTime() / 1_000_000 + quitMs;
        try (Seen seen = new Seen(remote.get())) {
            VmStatus s = seen.until(x -> true, quitMs, p -> { });
            while (s.live()) {
                if (stuck(s)) throw failed(R.string.vm_stop_failed, s);
                long run = s.run();
                seen.remote.stop(false);
                // 꺼지자마자 다른 쪽이 켰으면 그것도 끈다
                s = seen.until(x -> !x.live() || stuck(x) || x.run() != run, by - System.nanoTime() / 1_000_000, p -> { });
            }
            return s.state() + (s.why() == null ? "" : " " + s.why());
        }
    }

    @Override public void install(VmDisks.Fresh fresh, VmInstall.Watch w) throws IOException {
        Remote r = remote.get();
        try {
            new VmInstall(r, fresh, w).run();
        } finally {
            r.close();
        }
    }

    @Override public Closeable hold() throws IOException {
        Seen seen = new Seen(remote.get());
        try {
            seen.until(s -> true, BIND_MS, p -> { });
            seen.remote.hold();
            return seen::close;
        } catch (IOException e) {
            seen.close();
            throw e;
        }
    }

    @Override public List<String> log(boolean previous, int lines) throws IOException {
        List<String> out = new ArrayList<>();
        for (String l : log.tail(previous, lines)) out.add(LogRedact.redact(l));
        return out;
    }
}
