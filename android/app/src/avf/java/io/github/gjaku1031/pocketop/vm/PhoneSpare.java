package io.github.gjaku1031.pocketop.vm;

import android.content.Context;

import java.util.function.IntConsumer;

/**
 * 가상 머신이 도는 동안 뒤 앱 정리를 그쪽이 맡게 잇는다: 가상 머신이 부탁하면({@link RoomAsk}) 정리해 주고, 도는지를 정리하는 쪽에 알린다. 그동안 그쪽은 스스로 보지 않는다.
 */
public final class PhoneSpare {
    /** 쉬는 앱을 정리하고, 는 메모리(MB, 못 했으면 음수)를 아무 스레드에서나 돌려주는 쪽 */
    public interface Maker {
        /**
         * 바로 돌아와야 한다.
         *
         * @param done 끝나면 부른다
         */
        void make(IntConsumer done);
    }

    private volatile boolean live;

    /**
     * 상태를 듣기 시작한다. 이 프로세스가 사는 동안 듣고, 가상 머신을 켜지는 않는다.
     *
     * @param c     아무 Context
     * @param maker 가상 머신이 자리를 비워 달라고 하면 부를 것
     */
    public PhoneSpare(Context c, Maker maker) { this(new VmClient(c), maker); }

    PhoneSpare(VmDesk.Remote machine, Maker maker) {
        machine.watch(new VmClient.StatusListener() {
            @Override public void status(VmStatus s) { live = s.live(); }
            @Override public void room() { maker.make(machine::roomMade); }
        });
    }

    /** @return 가상 머신이 켜는 중이거나 돌거나 끄는 중인지. 아직 상태를 듣지 못했으면 거짓 */
    public boolean live() { return live; }
}
