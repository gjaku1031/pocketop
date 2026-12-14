package io.github.gjaku1031.pocketop.capability;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.gjaku1031.pocketop.capability.Readings.Found;

import org.junit.jupiter.api.Test;

/** 옛 DeX 와 새 DeX 의 흔적 (#20) */
class DexSignsTest {
    @Test void 옛_서비스가_있으면_기능_목록을_못_읽어도_DeX_폰이다() {
        assertTrue(DexSigns.present(true, null));
    }

    @Test void 서비스가_없어도_모니터_DeX_를_할_줄_알면_DeX_폰이다() {
        assertTrue(DexSigns.present(false, "standalone,dual,wireless,newdex"));
        assertTrue(DexSigns.present(false, "dual"));
    }

    @Test void 다른_회사_폰과_모니터_DeX_가_없는_삼성_폰은_아니다() {
        assertFalse(DexSigns.present(false, null));
        assertFalse(DexSigns.present(false, ""));
        assertFalse(DexSigns.present(false, "wireless,dualx"));
    }

    @Test void 설정값이_1_이면_켜짐이고_적힌_적이_없으면_꺼짐이다() {
        assertEquals(Found.YES, DexSigns.on("1\n"));
        assertEquals(Found.NO, DexSigns.on("0\n"));
        assertEquals(Found.NO, DexSigns.on("null\n"));
        assertEquals(Found.NO, DexSigns.on(null));
    }

    @Test void 알아볼_수_없는_셸의_답은_모름이다() {
        assertEquals(Found.UNKNOWN, DexSigns.on(""));
        assertEquals(Found.UNKNOWN, DexSigns.on("cmd: Failure calling service settings"));
    }
}
