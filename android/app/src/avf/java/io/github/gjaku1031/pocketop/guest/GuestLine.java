package io.github.gjaku1031.pocketop.guest;

import android.content.Context;

import io.github.gjaku1031.pocketop.R;
import io.github.gjaku1031.pocketop.failure.ShownFailure;
import io.github.gjaku1031.pocketop.relay.RelayDialer;
import io.github.gjaku1031.pocketop.relay.RelayLink;
import io.github.gjaku1031.pocketop.text.Texts;
import io.github.gjaku1031.pocketop.vm.VmClient;
import io.github.gjaku1031.pocketop.vm.VmPort;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 가상 머신의 우분투에 닿는 길. 켜져 있는지 알고, 켜고, 붙는다. 처음 쓸 때부터 상태를 듣는다.
 * 붙는 것({@link #dial})은 가상 머신을 켜지 않는다: 켜는 것은 {@link #turnOn} 뿐이다.
 */
final class GuestLine implements RelayDialer {
    /** 가상 머신에 시키는 일. 폰에서는 {@link VmClient} 와 {@link VmPort} */
    interface Machine extends RelayDialer {
        /**
         * 상태를 듣는다. 지금의 것이 곧 한 번 온다.
         *
         * @param l 들을 쪽
         */
        void listen(VmClient.Listener l);

        /**
         * 켜고 우분투가 답할 때까지 기다린다.
         *
         * @throws IOException 켜지 못함. 까닭은 {@code ShownFailure} 의 글
         */
        void turnOn() throws IOException;
    }

    /** {@code :vm} 프로세스가 뜨고 첫 상태가 오기까지 (ms) */
    private static final long FIRST_MS = 20_000;
    /** 켜졌다는 답을 받은 뒤 그 상태가 여기에도 들리기까지 (ms) */
    private static final long HEARD_MS = 10_000;

    private final Machine machine;
    private final List<Runnable> observers = new CopyOnWriteArrayList<>();
    private boolean listening;
    /** 아직 듣지 못했으면 null */
    private Boolean up;
    /** 켜진 것을 본 횟수 */
    private int boots;
    /** 마지막으로 켜지 못한 까닭 */
    private IOException failed;

    GuestLine(Machine machine) { this.machine = machine; }

    /**
     * 이 폰의 것. 쓰기 전에는 {@code :vm} 프로세스를 띄우지 않는다. 쓴 뒤에는 이 프로세스가 사는 동안 묶어 둔다.
     *
     * @param app 앱
     * @param vm  켜는 길
     * @return 아직 아무것도 듣지 않는 것
     */
    static GuestLine of(Context app, VmPort vm) {
        return new GuestLine(new Machine() {
            private VmClient client;

            private synchronized VmClient client() {
                if (client == null) client = new VmClient(app);
                return client;
            }

            @Override public void listen(VmClient.Listener l) { client().listen(l); }
            @Override public RelayLink dial(int port) throws IOException { return client().dial(port); }
            @Override public void turnOn() throws IOException { vm.start(0, s -> { }); }
        });
    }

    /**
     * 켜지거나 꺼질 때마다 부른다. 메인 스레드에서 불리므로 붙잡지 않는다.
     *
     * @param r 바뀐 것은 {@link #up} 으로 본다
     */
    void observe(Runnable r) {
        observers.add(r);
        listen();
    }

    void forget(Runnable r) { observers.remove(r); }

    private void listen() {
        synchronized (this) {
            if (listening) return;
            listening = true;
        }
        machine.listen((now, why) -> heard(now == VmClient.State.UP));
    }

    private void heard(boolean now) {
        synchronized (this) {
            if (up != null && up == now) return;
            up = now;
            if (now) {
                boots++;
                failed = null;
            }
            notifyAll();
        }
        for (Runnable r : observers) r.run();
    }

    /** @return 켜져 있고 우분투가 답했다. 처음에는 가상 머신의 서비스가 답할 때까지 기다린다: 뒷 스레드에서 */
    boolean up() {
        listen();
        return waitFor(null, FIRST_MS);
    }

    /** @return 이 프로세스가 사는 동안 켜진 것을 본 횟수. 달라졌으면 그사이 게스트의 {@code /run} 이 비었다 */
    synchronized int boots() { return boots; }

    /** up 이 want(null 이면 아무 값)가 될 때까지. 돌아오는 것은 지금 값 */
    private synchronized boolean waitFor(Boolean want, long ms) {
        long end = System.nanoTime() + ms * 1_000_000;
        try {
            for (long left; (up == null || want != null && !want.equals(up)) && (left = (end - System.nanoTime()) / 1_000_000) > 0; ) wait(left);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return up != null && up;
    }

    /**
     * 꺼져 있으면 켜고 우분투가 답할 때까지 기다린다. 뒷 스레드에서.
     *
     * @throws IOException 켜지 못함. 까닭은 {@code ShownFailure} 의 글
     */
    void turnOn() throws IOException {
        if (up()) return;
        try {
            machine.turnOn();
        } catch (IOException e) {
            synchronized (this) {
                failed = e;
            }
            throw e;
        }
        if (!waitFor(true, HEARD_MS)) throw off();
    }

    @Override public RelayLink dial(int port) throws IOException {
        if (!up()) throw off();
        return machine.dial(port);
    }

    private synchronized IOException off() {
        return failed != null ? failed : new ShownFailure(() -> Texts.get(R.string.guest_off));
    }
}
