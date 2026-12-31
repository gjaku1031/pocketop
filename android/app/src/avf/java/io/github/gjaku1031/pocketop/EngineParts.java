package io.github.gjaku1031.pocketop;

import android.content.Context;

import io.github.gjaku1031.pocketop.guest.AvfGuest;
import io.github.gjaku1031.pocketop.guest.AvfSetup;
import io.github.gjaku1031.pocketop.guest.Guest;
import io.github.gjaku1031.pocketop.guest.UbuntuSetup;

/** avf 판의 부품을 꽂는다: 우분투가 가상 머신에서 돈다. 지금 판의 짝은 {@code src/hook} 에 있다 */
final class EngineParts {
    private EngineParts() { }

    /**
     * 우분투를 돌리는 것과 까는 것을 꽂는다. 앱의 모든 프로세스에서, 우분투를 쓰는 다른 것보다 먼저.
     *
     * @param app 앱
     */
    static void plug(Context app) {
        Guest.use(new AvfGuest(app));
        UbuntuSetup setup = new AvfSetup(app);
        UbuntuSetup.use(c -> setup);
    }

    /**
     * 우분투의 일이 데스크탑을 붙잡는 길을 단다. 메인 프로세스에서 한 번.
     *
     * @param gate 데스크탑의 문
     */
    static void desktopGate(UbuntuSetup.DesktopGate gate) { }
}
