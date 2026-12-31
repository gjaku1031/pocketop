package io.github.gjaku1031.pocketop.guest;

import android.content.Context;

import io.github.gjaku1031.pocketop.vm.VmPort;

import java.io.IOException;

/** avf 판의 {@link Guest}: 가상 머신에서 도는 우분투. 아직 없음: 우분투가 없는 것으로 답한다 */
public final class AvfGuest extends NoGuest {
    private final VmPort vm;

    /**
     * 가상 머신의 우분투를 만든다. 앱의 모든 프로세스에서 불린다: 여기서 가상 머신을 켜지 않는다.
     *
     * @param app 앱
     */
    public AvfGuest(Context app) { vm = VmPort.of(app); }

    @Override public String powerOff() throws IOException { return vm.powerOff(); }
}
