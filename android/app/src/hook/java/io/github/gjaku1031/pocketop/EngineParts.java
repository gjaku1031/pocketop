package io.github.gjaku1031.pocketop;

import android.content.Context;

import io.github.gjaku1031.pocketop.guest.Guest;
import io.github.gjaku1031.pocketop.guest.GuestInstall;
import io.github.gjaku1031.pocketop.guest.HookGuest;
import io.github.gjaku1031.pocketop.guest.UbuntuSetup;

/**
 * 지금 판의 부품을 꽂는다 (docs/avf/DESIGN.md "앱 안의 이음새"): 우분투가 앱의 프로세스로 돈다.
 * 판마다 같은 이름의 것이 하나씩 있다({@code src/avf}). 두 판이 함께 쓰는 코드는 어느 판인지 묻지 않고 인터페이스만 안다.
 */
final class EngineParts {
    private EngineParts() { }

    /**
     * 우분투를 돌리는 것과 까는 것을 꽂는다. 앱의 모든 프로세스에서, 우분투를 쓰는 다른 것보다 먼저.
     *
     * @param app 앱
     */
    static void plug(Context app) {
        Guest.use(new HookGuest(app));
        UbuntuSetup.use(GuestInstall::get);
    }

    /**
     * 우분투의 일이 데스크탑을 붙잡는 길을 단다. 메인 프로세스에서 한 번.
     *
     * @param gate 데스크탑의 문
     */
    static void desktopGate(UbuntuSetup.DesktopGate gate) { GuestInstall.desktopGate(gate); }
}
