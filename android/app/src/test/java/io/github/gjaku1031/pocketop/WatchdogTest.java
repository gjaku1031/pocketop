package io.github.gjaku1031.pocketop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 감시 작업이 깨어났을 때 무엇을 할지, 자동 시작 뒤 한 번 더 확인할지 (#65), 꺼둠 표시가 둘 다 막는지 (#496) */
class WatchdogTest {

    @Test
    void PocketopService_가_안_떠_있으면_띄운다() {
        assertEquals(Watchdog.Action.START_SERVICE, Watchdog.decide(true, false, false));
    }

    @Test
    void PocketopService_가_떠_있으면_할_일이_없다() {
        // adb 통로(tailnet)는 공식 Tailscale 앱 몫이다 (ADR-0017)
        assertEquals(Watchdog.Action.NOTHING, Watchdog.decide(true, false, true));
    }

    @Test
    void 업데이트_뒤에는_한_번_더_확인한다() {
        // 설치 마무리의 두 번째 kill(pkg removed)에 지지 않게
        assertTrue(Watchdog.recheckAfter("android.intent.action.MY_PACKAGE_REPLACED"));
    }

    @Test
    void 재부팅_뒤에는_다시_확인하지_않는다() {
        assertFalse(Watchdog.recheckAfter("android.intent.action.BOOT_COMPLETED"));
    }

    @Test
    void 자동_시작을_껐으면_감시_작업도_띄우지_않는다() {
        // #230: 마법사·MCP 의 자동 시작 끔
        assertEquals(Watchdog.Action.NOTHING, Watchdog.decide(false, false, false));
    }

    @Test
    void 종료_타일로_껐으면_감시_작업이_띄우지_않는다() {
        // #496: 꺼둠 표시는 자동 시작 설정과 따로다 (설정은 켜 둔 채)
        assertEquals(Watchdog.Action.NOTHING, Watchdog.decide(true, true, false));
    }

    @Test
    void 재부팅_업데이트_자동_시작은_자동_시작이_켜졌고_꺼둠이_아닐_때만() {
        String boot = "android.intent.action.BOOT_COMPLETED", update = "android.intent.action.MY_PACKAGE_REPLACED";
        assertTrue(Watchdog.startOnBroadcast(boot, true, false));
        assertTrue(Watchdog.startOnBroadcast(update, true, false));
        assertFalse(Watchdog.startOnBroadcast(boot, true, true), "종료 타일로 껐다");
        assertFalse(Watchdog.startOnBroadcast(update, true, true), "종료 타일로 껐다");
        assertFalse(Watchdog.startOnBroadcast(boot, false, false), "자동 시작 끔");
        assertFalse(Watchdog.startOnBroadcast("android.intent.action.SCREEN_ON", true, false), "다른 방송");
    }
}
