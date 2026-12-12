package io.github.gjaku1031.pocketop.connect;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 머신 연결을 남겨 두는 규칙 (#377): 붙은 머신 하나만 남기고, 연결 창 확인은 창이 닫혀 있으면 끝나면 닫는다 */
class MachineLinkTest {
    @Test
    void 창이_닫혀_있으면_붙은_머신_밖의_연결은_확인_뒤_닫는다() {
        assertTrue(MachineLink.closeAfterCheck("hp", "dev", false));
        assertTrue(MachineLink.closeAfterCheck("hp", null, false), "붙은 머신이 없으면 모두 닫는다");
    }

    @Test
    void 붙은_머신의_연결은_남긴다() {
        assertFalse(MachineLink.closeAfterCheck("dev", "dev", false));
    }

    @Test
    void 창이_열린_동안은_5초마다_다시_쓰니_남긴다() {
        assertFalse(MachineLink.closeAfterCheck("hp", "dev", true));
    }
}
