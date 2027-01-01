package io.github.gjaku1031.pocketop.vm;

import android.util.Log;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.text.Texts;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/**
 * 우분투를 까는 한 번. 까는 것은 가상 머신 안의 우분투가 스스로 하고, 여기는 켜고 듣고 언제 그만둘지 정한다.
 * <p>
 * 우분투가 안 된다고 하면 끈다: 우분투는 껐다 켜야 남은 걸음부터 다시 한다. 스스로 다시 해 보는 동안({@link InstallStep#retryS})은 끄지 않고 기다린다.
 * 설치 도중 우분투의 연결이 한 번 끊겼다 이어지는데 가상 머신은 그대로이므로 상태만 본다.
 */
public final class VmInstall {
    /** 진행을 듣고 그만둘 때를 정하는 쪽. 설치를 부른 스레드에서 불린다 */
    public interface Watch {
        /**
         * 진행이 바뀌었다.
         *
         * @param s 지금
         */
        void said(InstallStep s);

        /**
         * 그만둘 까닭이 생겼는지. 1초쯤마다 묻는다.
         *
         * @param s 지금
         * @return 그만두고 던질 것. 이어 가면 null
         */
        IOException stop(InstallStep s);

        /** 켜지 않고, 이미 돌던 설치에 붙었다 */
        default void joined() { }
    }

    /** 가상 머신을 끄지 못했다는 까닭의 이름 ({@link InstallStep#error}) */
    public static final String STILL_ON = "still-on";

    /** 그만둔 까닭의 이름을 아는 실패 */
    public static final class Failed extends ShownFailure {
        private final String error;

        /**
         * 만든다.
         *
         * @param error 까닭의 이름. 우분투가 말한 것({@link InstallStep#error})이거나 {@code metered}
         * @param text  보일 글
         */
        public Failed(String error, Supplier<String> text) {
            super(text);
            this.error = error;
        }
    }

    /**
     * 설치가 안 된 까닭의 이름.
     *
     * @param e 설치가 던진 것
     * @return {@link Failed} 의 것. 끄지 못한 것({@link StillOn})이면 그만둔 까닭이 무엇이든 {@link #STILL_ON}. 모르면 빈 글
     */
    public static String error(Throwable e) {
        return e instanceof Failed f ? f.error : e instanceof StillOn ? STILL_ON : "";
    }

    /** 그만뒀는데 가상 머신을 끄지 못했다: 우분투는 계속 깔고 있을 수 있다 */
    public static final class StillOn extends ShownFailure {
        /**
         * 만든다.
         *
         * @param why 그만둔 까닭 (로그)
         */
        public StillOn(Throwable why) { super(() -> Texts.get(R.string.setup_still_on), why); }
    }

    /** 기다리는 시간들 (ms). 시험은 줄여 쓴다 */
    static final class Times {
        /** {@code :vm} 프로세스가 뜨고 첫 상태가 오기까지 */
        long bind = 20_000;
        /** 그만둘지 묻는 틈 */
        long tick = 1000;
        /** 켜라고 한 뒤 켜기 시작하기까지 */
        long accept = 20_000;
        /** 켜진 우분투가 처음 무엇이든 알리기까지. 켜는 한도는 {@link VmEngine.Times#boot} 가 따로 잰다 */
        long quiet = 180_000;
        /** 우분투가 네트워크나 시계를 기다리며 조금도 나아가지 못하는 채로 둘 때. 그동안 폰은 자지 못한다 */
        long waiting = 600_000;
        /** 끄라고 하고 다 꺼지기까지. {@link VmDesk#QUIT_MS} 와 같은 셈이다 */
        long off = VmDesk.QUIT_MS;
    }

    /** 온 것 하나. 상태이거나 사건이다 */
    private record News(VmStatus status, long run, String name, String json) { }

    private final VmDesk.Remote remote;
    /** 디스크를 만들 허락. {@code :vm} 이 가져갔거나 그만두면 null */
    private final AtomicReference<VmDisks.Fresh> permit;
    private final Watch watch;
    private final Times times;
    private final Deque<News> queue = new ArrayDeque<>();
    private VmStatus now;
    /** 켜라고 하기 전의 {@link VmStatus#run}. 이미 돌고 있었으면 -1. 지금 것이 이것과 같으면 켜라는 말이 아직 닿지 않았다 */
    private long before = -1;
    private InstallStep step = InstallStep.STARTING;
    /** 가장 멀리 간 걸음. 우분투가 상한 꾸러미를 다시 받으러 앞 걸음으로 돌아가도 그대로 둔다: 되돌리면 받지 못하고 도는 동안 한도가 매번 풀린다 */
    private int farStep;
    /**
     * 걸음과 그때의 전체마다 가장 많이 한 양. 다시 받을 때는 이미 받은 것이 전체에서 빠지고 양도 0 부터라, 같은 걸음에 전체도 같은 것끼리만 견준다.
     * 전체가 바뀐 것만으로는 나아간 것이 아니다
     */
    private final Map<List<Long>, Long> most = new HashMap<>();
    /** 거기서 더 나아가지 못하고 기다리기 시작한 때. 기다리지 않으면 0 */
    private long waitingFrom;
    /** 무엇을 기다리는지 ({@link InstallStep#error}) */
    private String waitingFor = "";

    VmInstall(VmDesk.Remote remote, VmDisks.Fresh fresh, Watch watch) { this(remote, fresh, watch, new Times()); }

    VmInstall(VmDesk.Remote remote, VmDisks.Fresh fresh, Watch watch, Times times) {
        this.remote = remote;
        permit = new AtomicReference<>(fresh);
        this.watch = watch;
        this.times = times;
    }

    private static long clock() { return System.nanoTime() / 1_000_000; }

    private void put(News n) {
        synchronized (queue) {
            queue.add(n);
            queue.notifyAll();
        }
    }

    /** @return 온 것. 그 안에 오지 않았으면 null */
    private News next(long ms) throws IOException {
        long by = clock() + ms;
        synchronized (queue) {
            while (queue.isEmpty()) {
                long left = by - clock();
                if (left <= 0) return null;
                try {
                    queue.wait(left);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new InterruptedIOException();
                }
            }
            return queue.remove();
        }
    }

    /** 다 될 때까지 돌아오지 않는다. 안 되면 끈 뒤에 던진다 */
    void run() throws IOException {
        remote.watch(new VmClient.StatusListener() {
            @Override public void status(VmStatus s) { put(new News(s, s.run(), null, null)); }

            @Override public void event(long run, String name, String json) { put(new News(null, run, name, json)); }
        });
        News first;
        // 첫 상태보다 사건이 먼저 올 수 있다. 버려도 된다: 첫 상태에는 그때까지의 사건이 모두 뒤따른다
        for (long by = clock() + times.bind; ; ) {
            first = next(Math.max(0, by - clock()));
            if (first == null) throw new ShownFailure(() -> Texts.get(R.string.vm_no_reply));
            if (first.status != null) break;
        }
        now = first.status;
        watch.said(step);
        try {
            follow();
            permit.set(null);   // 돌던 것에 붙었으면 아무도 가져가지 않았다
        } catch (IOException | RuntimeException e) {
            permit.set(null);   // 켜라는 말이 뒤늦게 닿아도 디스크를 바꾸지 못한다
            if (!off()) throw new StillOn(e);
            throw e;
        }
    }

    private void follow() throws IOException {
        // 앱만 죽었다 다시 떴으면 가상 머신은 깔던 채로 돌고 있다: 켜라는 말은 아무 일도 하지 않고 지금 것을 듣는다
        boolean joined = now.state() == VmClient.State.STARTING || now.state() == VmClient.State.UP;
        if (joined) watch.joined();
        else before = now.run();
        remote.install(() -> permit.getAndSet(null));
        long acceptBy = clock() + times.accept, quietBy = 0;
        boolean heard = false;
        while (true) {
            News n = next(times.tick);
            IOException enough = watch.stop(step);
            if (enough != null) throw enough;
            if (n != null && n.status != null) {
                now = n.status;
                if (now.run() != before && !now.live()) {
                    // 다른 쪽(모니터의 데스크탑)이 먼저 켜려다 거절된 것이다. 설치가 켜라고 한 것의 답은 이 뒤에 온다
                    if (now.why() == null || now.why().kind() != VmWhy.Kind.UNFINISHED) throw ended(now);
                    before = now.run();
                }
            }
            if (now.run() == before) {
                if (clock() > acceptBy) throw new ShownFailure(() -> Texts.get(R.string.vm_no_reply));
                continue;
            }
            if (n != null && n.name != null && n.run == now.run()) {
                heard = true;
                if (done(n)) return;
            }
            if (waitingFrom != 0 && clock() - waitingFrom > times.waiting) {
                String error = waitingFor;
                Log.w("PocketopVm", "더 나아가지 못해 그만둠: " + error);
                throw new Failed(error, () -> InstallStep.failure(error));
            }
            if (heard || now.state() != VmClient.State.UP) continue;
            if (quietBy == 0) quietBy = clock() + times.quiet;
            else if (clock() > quietBy) throw new ShownFailure(() -> Texts.get(R.string.setup_failed_quiet));
        }
    }

    private static ShownFailure ended(VmStatus s) {
        VmWhy why = s.why();
        if (why != null && why.kind() == VmWhy.Kind.METERED) return new Failed("metered", why::text);
        return new Failed(why != null && why.kind() == VmWhy.Kind.STORAGE ? "space" : "", () -> Texts.get(R.string.setup_vm_off, why == null ? Texts.get(R.string.vm_off) : why.text()));
    }

    /** @return 다 깔렸으면 true */
    private boolean done(News n) throws IOException {
        JSONObject e;
        try {
            e = new JSONObject(n.json);
        } catch (JSONException bad) {
            throw new IOException(bad);
        }
        String state = e.optString("state"), error = e.optString("error");
        if (n.name.equals("boot") || n.name.equals("install")) {
            // 시계를 기다리는 것만은 켜 둔 채로 스스로 이어진다 (vm/system/README.md)
            if (state.equals("failed") && !error.equals("clock")) {
                Log.w("PocketopVm", "우분투가 설치를 그만둠: " + n.json);
                throw new Failed(error, () -> InstallStep.failure(error));
            }
        }
        InstallStep was = step;
        if (n.name.equals("install")) {
            if (state.equals("done")) return true;
            step = InstallStep.of(e);
            Long max = most.get(List.of((long) step.step(), step.total()));
            if (step.step() > farStep || max != null && step.done() > max) waitingFrom = 0;
            farStep = Math.max(farStep, step.step());
            most.merge(List.of((long) step.step(), step.total()), step.done(), Math::max);
            if (!error.isEmpty()) {
                waitingFor = error;
                if (waitingFrom == 0) waitingFrom = clock();   // 다시 해 볼 때마다 새로 재지 않는다
            }
        } else if (n.name.equals("boot") && (state.equals("checking") || state.equals("repairing"))) step = InstallStep.CHECKING;
        if (!step.equals(was)) watch.said(step);
        return false;
    }

    /** 끄고 꺼진 것을 본다. @return 꺼졌으면 true */
    private boolean off() {
        try {
            // 켜라고 하자마자 그만뒀으면 켜지기 시작한 것을 본 뒤에 끈다: 먼저 끄면 뒤늦게 켜진다
            for (long by = clock() + times.accept; now.run() == before && clock() < by; ) {
                News n = next(times.tick);
                if (n != null && n.status != null) now = n.status;
            }
            if (!now.live()) return true;
            remote.stop(false);
            for (long by = clock() + times.off; now.live(); ) {
                News n = next(Math.max(0, by - clock()));
                if (n == null) throw new IOException("the virtual machine is still running");
                if (n.status != null) now = n.status;
            }
            return true;
        } catch (IOException e) {
            Log.w("PocketopVm", "그만둔 설치의 가상 머신을 끄지 못함", e);
            return false;
        }
    }
}
