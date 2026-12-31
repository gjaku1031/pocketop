package io.github.gjaku1031.pocketop.guest;

import io.github.gjaku1031.pocketop.relay.FakeGuest;
import io.github.gjaku1031.pocketop.relay.RelayLink;
import io.github.gjaku1031.pocketop.vm.VmClient;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;

/** 켜고 끄는 것을 시험이 정하는 가상 머신. 붙는 것은 {@link FakeGuest} 로 간다 */
final class FakeMachine implements GuestLine.Machine, AutoCloseable {
    final FakeGuest guest = new FakeGuest();
    final AtomicInteger starts = new AtomicInteger();
    /** 켤 수 없는 까닭. null 이면 켜진다 */
    volatile IOException broken;
    private VmClient.State now;
    private VmClient.Listener listener;

    FakeMachine(VmClient.State now) throws IOException { this.now = now; }

    @Override public synchronized void listen(VmClient.Listener l) {
        listener = l;
        l.vm(now, null);
    }

    synchronized void turn(VmClient.State to) {
        now = to;
        if (listener != null) listener.vm(to, null);
    }

    @Override public void turnOn() throws IOException {
        starts.incrementAndGet();
        if (broken != null) throw broken;
        turn(VmClient.State.UP);
    }

    @Override public RelayLink dial(int port) throws IOException { return guest.dial(port); }

    @Override public void close() throws IOException { guest.close(); }
}
