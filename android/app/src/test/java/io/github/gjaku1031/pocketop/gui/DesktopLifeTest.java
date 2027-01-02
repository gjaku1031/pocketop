package io.github.gjaku1031.pocketop.gui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 메인이 아는 데스크탑의 지금 (#114): 사용자가 끈 것과 스스로 죽은 것을 가른다 */
class DesktopLifeTest {
    private final DesktopLife life = new DesktopLife();

    private void up() {
        life.surface(0);
        life.cameUp();
    }

    @Test void 처음_띄우는_것은_죽은_것이_아니다() {
        assertTrue(life.surface(1_000));
        assertFalse(life.lost());
        assertEquals(4_000, life.startingMs(5_000));
        assertFalse(life.surface(6_000), "이미 띄우는 중이면 시계를 되돌리지 않는다");
        assertEquals(5_000, life.startingMs(6_000));
        life.cameUp();
        assertTrue(life.up());
        assertEquals(0, life.startingMs(9_000));
    }

    @Test void 떠_있다가_다시_띄우는_중이면_스스로_죽은_것이다() {
        up();
        life.starting(10_000);
        life.starting(12_000);   // 컴포지터는 끝났을 때와 띄우기 바로 전에 한 번씩 알린다
        assertTrue(life.lost());
        assertFalse(life.up());
        life.cameUp();
        assertFalse(life.lost());
    }

    @Test void 다시_띄우다_멈춰도_죽은_것으로_남는다() {
        up();
        life.starting(10_000);
        life.stopped(DesktopCodes.DESKTOP_GAVE_UP);
        assertTrue(life.gaveUp() && life.lost());
        assertEquals(0, life.startingMs(99_000));
        assertTrue(life.surface(100_000), "새 화면이면 컴포지터가 다시 띄운다");
        assertFalse(life.gaveUp());
    }

    @Test void 끈_것은_죽은_것이_아니다() {
        up();
        life.quit();
        assertFalse(life.lost());
        assertTrue(life.surface(1_000));
        assertFalse(life.lost());
    }

    @Test void 우분투가_꺼진_것은_죽은_것이_아니다() {
        up();
        life.starting(1_000);   // 화면이 먼저 끊겼다
        life.stopped(DesktopCodes.DESKTOP_UBUNTU_OFF);
        assertTrue(life.gaveUp() && life.ubuntuOff());
        assertFalse(life.lost() || life.failed() || life.otherApp());
        life.starting(2_000);
        assertFalse(life.ubuntuOff() || life.lost(), "다시 켜면 처음 띄우는 것과 같다");
        life.stopped(DesktopCodes.DESKTOP_FAILED);
        assertTrue(life.gaveUp() && life.failed());
        assertFalse(life.ubuntuOff());
    }

    @Test void 한_번도_뜨지_못하고_멈추면_닫힌_프로그램이_없다() {
        life.surface(0);
        life.stopped(DesktopCodes.DESKTOP_GAVE_UP);
        assertTrue(life.gaveUp());
        assertFalse(life.lost());
    }

    @Test void 깔리기를_기다린_시간은_세지_않는다() {
        life.surface(0);
        life.installed(400_000);
        assertEquals(10, life.startingMs(400_010));
        life.cameUp();
        life.installed(500_000);   // 떠 있는 동안 우분투 일이 끝났다
        assertTrue(life.up());
        assertEquals(0, life.startingMs(500_010));
    }

    @Test void 화면이_없는_동안은_오래_걸리는_것으로_세지_않는다() {
        up();
        life.starting(0);
        life.surfaceGone();
        assertEquals(0, life.startingMs(200_000));
        assertTrue(life.surface(300_000));
        assertTrue(life.lost(), "그새 닫힌 것은 돌아왔을 때 알린다");
    }

    @Test
    void 다른_Pocketop_때문에_그만둔_것은_다시_띄우면_잊는다() {
        life.starting(0);
        life.stopped(DesktopCodes.DESKTOP_OTHER_APP);
        assertTrue(life.gaveUp() && life.otherApp());
        life.starting(1);
        assertFalse(life.otherApp());
        life.stopped(DesktopCodes.DESKTOP_GAVE_UP);
        assertFalse(life.otherApp());
    }

    @Test void 메모리_까닭은_모자란_양과_함께_오고_다시_띄우면_잊는다() {
        life.starting(0);
        life.stopped(DesktopCodes.DESKTOP_NO_ROOM | 596 << DesktopCodes.DESKTOP_MB_SHIFT);
        assertTrue(life.gaveUp());
        assertEquals(596, life.shortMb());
        assertFalse(life.ranOut() || life.otherApp() || life.ubuntuOff() || life.failed());
        life.starting(1);
        assertEquals(0, life.shortMb());
        life.stopped(DesktopCodes.DESKTOP_RAN_OUT);
        assertTrue(life.ranOut());
        assertEquals(0, life.shortMb());
    }
}
