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
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * 가상 머신의 우분투에 닿는 길. 켜져 있는지 알고, 켜고, 붙는다. 처음 쓸 때부터 상태를 듣는다.
 * 붙는 것({@link #dial})은 가상 머신을 켜지 않는다: 켜는 것은 {@link #turnOn} 뿐이다.
 * <p>
 * 가상 머신이 켜졌어도 디스크를 오래 살피는 부팅에서는 initrd 가 답한다. 거기에는 우리 계정도 프로그램도 없으므로 켜진 것으로 치지 않는다
 * ({@link #checking}).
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
         * 안의 우분투가 어디까지 됐는지 듣는다. 지금의 것이 곧 한 번 온다.
         *
         * @param l 들을 쪽
         */
        void listenUbuntu(Consumer<VmClient.Ubuntu> l);

        /**
         * 켜고 가상 머신이 답할 때까지 기다린다. 답한 것이 아직 initrd 일 수 있다.
         *
         * @throws IOException 켜지 못함. 까닭은 {@code ShownFailure} 의 글
         */
        void turnOn() throws IOException;
    }

    /** {@code :vm} 프로세스가 뜨고 첫 상태가 오기까지 (ms) */
    private static final long FIRST_MS = 20_000;
    /** 켜졌다는 답을 받은 뒤 그 상태가 여기에도 들리기까지 (ms) */
    private static final long HEARD_MS = 10_000;
    /** 켜진 가상 머신에서 디스크의 우분투가 답하기까지 (ms). 상한 큰 디스크를 고치는 데는 몇 분이 걸린다 */
    private static final long UBUNTU_MS = 10 * 60_000;

    private final Machine machine;
    private final List<Runnable> observers = new CopyOnWriteArrayList<>();
    private boolean listening;
    /** 아직 듣지 못했으면 null */
    private VmClient.State state;
    private VmClient.Ubuntu ubuntu = VmClient.Ubuntu.ABSENT;
    /** 떠 있던 우분투가 없어졌다는 것만 들었다. 꺼졌다는 상태가 바로 뒤에 온다 */
    private boolean leaving;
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
            @Override public void listenUbuntu(Consumer<VmClient.Ubuntu> l) { client().listenUbuntu(l); }
            @Override public RelayLink dial(int port) throws IOException { return client().dial(port); }
            @Override public void turnOn() throws IOException { vm.start(0, s -> { }); }
        });
    }

    /**
     * 켜지거나 꺼지거나 {@link #checking} 이 바뀔 때마다 부른다. 메인 스레드에서 불리므로 붙잡지 않는다.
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
        // 한 상태가 둘로 나뉘어 온다. 우분투의 것을 먼저 듣는다: 보통의 부팅에서 살피는 중으로 비치지 않게
        machine.listenUbuntu(now -> heard(() -> {
            // 한 번 켠 동안 우분투는 뒤로 가지 않는다. 그러니 살피는 중으로 돌아간 것이 아니라 꺼진 것이다
            if (isUp() && now == VmClient.Ubuntu.ABSENT) leaving = true;
            ubuntu = now;
        }));
        machine.listen((now, why) -> heard(() -> {
            state = now;
            leaving = false;
        }));
    }

    private void heard(Runnable news) {
        synchronized (this) {
            boolean first = state == null, wasUp = isUp(), wasChecking = checking();
            news.run();
            notifyAll();
            boolean now = isUp();
            if (now && !wasUp) {
                boots++;
                failed = null;
            }
            if (now == wasUp && checking() == wasChecking && first == (state == null)) return;
        }
        for (Runnable r : observers) r.run();
    }

    private synchronized boolean isUp() { return state == VmClient.State.UP && ubuntu != VmClient.Ubuntu.ABSENT; }

    /** @return 가상 머신은 켜졌는데 아직 디스크의 우분투가 아니다: 디스크를 살피거나 고치는 중이다 */
    synchronized boolean checking() { return state == VmClient.State.UP && ubuntu == VmClient.Ubuntu.ABSENT && !leaving; }

    /** @return 켜져 있고 디스크의 우분투가 답했다. 처음에는 가상 머신의 서비스가 답할 때까지 기다린다: 뒷 스레드에서 */
    boolean up() {
        listen();
        waitFor(() -> state != null, FIRST_MS);
        return isUp();
    }

    /** @return 이 프로세스가 사는 동안 켜진 것을 본 횟수. 달라졌으면 그사이 게스트의 {@code /run} 이 비었다 */
    synchronized int boots() { return boots; }

    /** done 이 될 때까지. done 은 this 를 쥐고 부른다 */
    private synchronized void waitFor(BooleanSupplier done, long ms) {
        long end = System.nanoTime() + ms * 1_000_000;
        try {
            for (long left; !done.getAsBoolean() && (left = (end - System.nanoTime()) / 1_000_000) > 0; ) wait(left);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * 꺼져 있으면 켜고 디스크의 우분투가 답할 때까지 기다린다. 가상 머신이 그 전에 꺼지면 바로 그만둔다. 뒷 스레드에서.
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
        waitFor(() -> state == VmClient.State.UP, HEARD_MS);
        waitFor(() -> !checking(), UBUNTU_MS);
        if (!isUp()) throw off();
    }

    @Override public RelayLink dial(int port) throws IOException {
        if (!up()) throw off();
        return machine.dial(port);
    }

    private synchronized IOException off() {
        if (checking()) return new ShownFailure(() -> Texts.get(R.string.guest_checking));
        return failed != null ? failed : new ShownFailure(() -> Texts.get(R.string.guest_off));
    }
}
