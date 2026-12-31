package io.github.gjaku1031.pocketop;

import android.content.Context;

import io.github.gjaku1031.pocketop.backup.GuestBackup;
import io.github.gjaku1031.pocketop.backup.HookGuestBackup;
import io.github.gjaku1031.pocketop.guest.Guest;
import io.github.gjaku1031.pocketop.guest.GuestInstall;
import io.github.gjaku1031.pocketop.guest.HookGuest;
import io.github.gjaku1031.pocketop.guest.OldMcpEntries;
import io.github.gjaku1031.pocketop.guest.UbuntuSetup;
import io.github.gjaku1031.pocketop.pacesetter.GuestAdb;
import io.github.gjaku1031.pocketop.wine.AndroidWineOpenings;

/**
 * 지금 판의 부품을 꽂는다 (docs/avf/DESIGN.md "앱 안의 이음새"): 우분투가 앱의 프로세스로 돈다.
 * 판마다 같은 이름의 것이 하나씩 있다({@code src/avf}). 두 판이 함께 쓰는 코드는 어느 판인지 묻지 않고 인터페이스만 안다.
 */
final class EngineParts {
    private EngineParts() { }

    /**
     * 우분투를 돌리는 것, 까는 것, 백업하는 것과 무선 디버깅에 붙는 adb 를 꽂는다. 앱의 모든 프로세스에서, 우분투를 쓰는 다른 것보다 먼저.
     *
     * @param app 앱
     */
    static void plug(Context app) {
        Guest.use(new HookGuest(app));
        UbuntuSetup.use(GuestInstall::get);
        GuestBackup.use(HookGuestBackup::new);
        GuestAdb.plugIn();
    }

    /**
     * 우분투의 일이 데스크탑을 붙잡는 길을 단다. 메인 프로세스에서 한 번.
     *
     * @param gate 데스크탑의 문
     */
    static void desktopGate(UbuntuSetup.DesktopGate gate) { GuestInstall.desktopGate(gate); }

    /**
     * 앱의 서비스가 떴다. 메인 스레드.
     *
     * @param app 앱
     */
    static void serviceStarted(Context app) {
        // 윈도우 프로그램을 여는 동안 폰에 '여는 중' (ADR-0071): 게스트의 Wine 감싸개가 /run/pocketop/wine-opening 에 둔다
        AndroidWineOpenings.of(app).start();
    }

    /**
     * 설정 '화면 꺼져도 세션 유지' 를 지킬 쪽에 전한다. 메인 스레드.
     *
     * @param app     앱
     * @param setting 설정이 켜져 있는지
     * @return 앱의 서비스가 깨워 둘지. 우분투가 이 앱 안에서 돌므로 설정 그대로다
     */
    static boolean keepAwake(Context app, boolean setting) { return setting; }

    /**
     * 앞 프로세스가 하다 죽은 일을 다 이은 뒤. 뒷 스레드.
     *
     * @param app 앱
     */
    static void resumed(Context app) {
        // 옛 판이 우분투의 Claude Code 설정에 넣은 MCP 서버 항목을 치운다 (ADR-0070: MCP 를 없앰). 앱이 쓴 꼴 그대로인 것만
        OldMcpEntries.sweep(app);
    }
}
