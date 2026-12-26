package io.github.gjaku1031.pocketop.camera;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 카메라의 끊김 소식을 우리 것으로 볼지. 여닫는 일은 폰의 Camera2 가 있어야 돌아 여기서는 판단만 본다 */
class CameraSessionTest {
    private final Object now = "지금 카메라", before = "앞 카메라";

    @Test void 여는_중에_빠지면_열림_없이_끊김만_온다_우리_카메라다() {
        assertTrue(CameraSession.lostOurs(null, now, true));
    }

    @Test void 여는_중에_끄기나_다른_카메라를_골랐으면_늦은_소식이다() {
        assertFalse(CameraSession.lostOurs(null, before, false));
    }

    @Test void 연_뒤에는_쥔_카메라의_것만_본다() {
        assertTrue(CameraSession.lostOurs(now, now, true));
        assertFalse(CameraSession.lostOurs(now, before, true));
    }
}
