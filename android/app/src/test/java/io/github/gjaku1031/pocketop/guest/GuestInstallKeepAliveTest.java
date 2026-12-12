package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

/**
 * 긴 일(설치·지우기)을 시작하는 쪽은 GuestInstall 이다: 시작할 때 스스로 프로세스를 살려 둔다 (#510).
 * 부르는 쪽(디버그 처리기·MCP)이 따로 keepAlive 를 덧대지 않아도 된다.
 */
class GuestInstallKeepAliveTest {
    private final GuestWork work = new GuestWork();
    private int kept;
    private boolean extensionBusy;
    private final List<Runnable> started = new ArrayList<>();
    private final GuestInstall gi = new GuestInstall(null, () -> kept++, started::add, work, () -> extensionBusy, new FakePrograms());

    @Test void 긴_일을_시작하면_한_번_살려_둔다() {
        assertTrue(gi.start(GuestInstall.Job.REFRESH, false));
        assertEquals(1, kept);
        assertEquals(1, started.size());
    }

    @Test void 디버그_refresh_도_한_번_살려_둔다() {
        gi.debug("refresh");
        assertEquals(1, kept);
    }

    @Test void status_는_살려_두지_않는다() {
        gi.debug("status");
        assertEquals(0, kept);
        assertEquals(0, started.size());
    }

    @Test void cancel_은_살려_두지_않는다() {
        gi.debug("cancel");
        assertEquals(0, kept);
        assertEquals(0, started.size());
    }

    @Test void 이미_도는_중이면_다시_부르지_않는다() {
        gi.start(GuestInstall.Job.REFRESH, false);
        assertFalse(gi.start(GuestInstall.Job.DESKTOP, false));
        assertEquals(1, kept);
    }

    @Test void 확장을_까는_동안은_시작하지_않는다() {
        extensionBusy = true;
        assertFalse(gi.start(GuestInstall.Job.BASE, true));
        assertFalse(gi.running());
        assertNull(work.now(), "거절한 일이 자리를 쥐고 있지 않는다");
        assertEquals(0, started.size());
        extensionBusy = false;
        assertTrue(gi.start(GuestInstall.Job.BASE, true));
    }

    @Test void 우분투가_바뀌었을_때만_알린다() {
        int[] told = {0};
        GuestInstall.Listener l = gi.onGuestChanged(() -> told[0]++);
        l.onChanged();
        assertEquals(0, told[0], "로그 줄·진행률은 거른다 (#71)");
        gi.start(GuestInstall.Job.BASE, false);
        l.onChanged();
        l.onChanged();
        assertEquals(1, told[0], "일이 시작됨");
        LinuxRuntime.rootReplaced();
        l.onChanged();
        l.onChanged();
        assertEquals(2, told[0], "rootfs 가 들어감");
    }
}
