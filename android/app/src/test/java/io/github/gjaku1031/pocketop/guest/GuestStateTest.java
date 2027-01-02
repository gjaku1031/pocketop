package io.github.gjaku1031.pocketop.guest;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 읽은 것으로 설치의 단계를 가린다: 이어서 깔지, 갱신할지, 데스크톱을 열 수 있는지 */
class GuestStateTest {
    private static GuestState base(int rev, int wanted) { return new GuestState(true, "ubuntu", rev, wanted, null, false, false); }

    private static GuestState desktop(String done, boolean unpacked) { return new GuestState(true, "ubuntu", 1, 1, done, unpacked, false); }

    @Test void 갱신은_다_깔린_우분투의_판이_앱의_것보다_낮을_때만이다() {
        assertTrue(base(1, 2).refreshNeeded());
        assertFalse(base(2, 2).refreshNeeded());
        assertFalse(base(3, 2).refreshNeeded(), "앱이 더 옛 것이다");
        assertFalse(base(1, 0).refreshNeeded(), "앱의 판을 모른다");
        assertFalse(GuestState.NONE.refreshNeeded());
    }

    @Test void 깔다_끊긴_우분투는_갱신이_아니라_이어서_깐다() {
        GuestState g = base(0, 2);
        assertTrue(g.stage1Interrupted());
        assertFalse(g.stage1Done());
        assertFalse(g.refreshNeeded());
    }

    @Test void 데스크톱은_풀렸는데_마무리가_없으면_끊긴_것이다() {
        assertTrue(desktop(null, true).desktopInterrupted());
        assertFalse(desktop(null, true).desktopUsable());
        assertFalse(desktop("KDE", true).desktopInterrupted());
        assertTrue(desktop("KDE", true).desktopUsable());
        assertFalse(desktop(null, false).desktopInterrupted(), "아직 깔지 않았다");
        assertFalse(GuestState.NONE.desktopInterrupted());
    }
}
