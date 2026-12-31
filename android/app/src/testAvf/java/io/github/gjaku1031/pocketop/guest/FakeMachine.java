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
    private java.util.function.Consumer<VmClient.Ubuntu> ubuntu;
    /** 켜면 먼저 initrd 가 답한다. 디스크의 우분투는 {@link #turn} 으로 */
    volatile boolean slow;
    /** 켜라는 말이 닿기 바로 전에 일어나는 일 */
    volatile Runnable turningOn = () -> { };

    FakeMachine(VmClient.State now) throws IOException { this.now = now; }

    @Override public synchronized void listen(VmClient.Listener l) {
        listener = l;
        l.vm(now, null);
    }

    @Override public synchronized void listenUbuntu(java.util.function.Consumer<VmClient.Ubuntu> l) {
        ubuntu = l;
        l.accept(now == VmClient.State.UP ? VmClient.Ubuntu.RUNNING : VmClient.Ubuntu.ABSENT);
    }

    /** 폰에서처럼 우분투의 것이 먼저 간다 */
    synchronized void turn(VmClient.State to) { turn(to, to == VmClient.State.UP); }

    /** initrd 가 답한다 */
    synchronized void turnInitrd() { turn(VmClient.State.UP, false); }

    private void turn(VmClient.State to, boolean inUbuntu) {
        now = to;
        if (ubuntu != null) ubuntu.accept(inUbuntu ? VmClient.Ubuntu.RUNNING : VmClient.Ubuntu.ABSENT);
        if (listener != null) listener.vm(to, null);
    }

    @Override public void turnOn() throws IOException {
        starts.incrementAndGet();
        turningOn.run();
        if (broken != null) throw broken;
        synchronized (this) {
            // 진짜처럼 켜져 있으면 아무 일도 없다. 다 살핀 것을 살피는 중으로 되돌리지 않는다
            if (now != VmClient.State.UP) turn(VmClient.State.UP, !slow);
        }
    }

    @Override public RelayLink dial(int port) throws IOException { return guest.dial(port); }

    @Override public void close() throws IOException { guest.close(); }
}
