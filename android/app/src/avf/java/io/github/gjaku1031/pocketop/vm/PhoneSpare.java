package io.github.gjaku1031.pocketop.vm;

import android.content.Context;

/**
 * 가상 머신이 도는 동안 폰에 남아 있어야 하는 메모리. 이보다 적으면 앱이 담은 스왑을 서둘러 압축하므로({@link SwapPlan#HURRY_MB}), 뒤 앱도 그때 정리한다:
 * 더 기다리면 스왑이 담기를 멈추고({@link SwapPlan#STOP_MB}), 그다음은 가상 머신이 꺼진다({@link VmEngine#LOW_MB}).
 */
public final class PhoneSpare {
    private volatile boolean live;

    /**
     * 상태를 듣기 시작한다. 이 프로세스가 사는 동안 듣고, 가상 머신을 켜지는 않는다.
     *
     * @param c 아무 Context
     */
    public PhoneSpare(Context c) { this(new VmClient(c)); }

    PhoneSpare(VmDesk.Remote machine) { machine.watch(s -> live = s.live()); }

    /**
     * 지금 남아 있어야 하는 양.
     *
     * @return MB. 가상 머신이 꺼져 있거나 아직 상태를 듣지 못했으면 0
     */
    public long mb() { return live ? SwapPlan.HURRY_MB : 0; }
}
