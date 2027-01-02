package io.github.gjaku1031.pocketop.vm;

import android.content.Context;

import java.util.function.IntConsumer;

/**
 * 가상 머신이 도는 동안 폰에 남아 있어야 하는 메모리. 이보다 적으면 앱이 담은 스왑을 서둘러 압축하므로({@link SwapPlan#HURRY_MB}), 뒤 앱도 그때 정리한다:
 * 가상 머신이 켜거나 도는 데 자리가 모자라면 그쪽에서 먼저 부탁하기도 한다({@link RoomAsk}).
 * 더 기다리면 스왑이 담기를 멈추고({@link SwapPlan#STOP_MB}), 그다음은 가상 머신이 꺼진다({@link VmEngine#LOW_MB}).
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

    /**
     * 지금 남아 있어야 하는 양.
     *
     * @return MB. 가상 머신이 꺼져 있거나 아직 상태를 듣지 못했으면 0
     */
    public long mb() { return live ? SwapPlan.HURRY_MB : 0; }
}
