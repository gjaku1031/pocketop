package io.github.gjaku1031.pocketop.pacesetter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 종료 타일의 무선 디버깅 끄기에 쓸 WRITE_SECURE_SETTINGS 를 셸로 주는 때 (#496, #497 에서 옮김) */
class SecureSettingsGrantTest {
    private final SecureSettingsGrant grant = new SecureSettingsGrant();

    @Test
    void 무선_디버깅이_켜져_있고_권한이_없으면_준다() {
        assertTrue(grant.due(true, false));
    }

    @Test
    void 권한이_있거나_무선_디버깅이_꺼져_있으면_주지_않는다() {
        assertFalse(grant.due(true, true), "이미 있다");
        assertFalse(grant.due(false, false), "셸 길(무선 디버깅)이 없다");
    }

    @Test
    void 셸에서_한_번_돌았으면_다시_보내지_않는다() {
        // 셸이 거절했어도(pm 이 못 줌) 이 프로세스에서는 되풀이하지 않는다
        grant.ran();
        assertFalse(grant.due(true, false));
    }

    @Test
    void 셸에_붙지_못했으면_다음_때에_다시() {
        // 페어링이 풀렸거나 포트를 못 찾아 명령이 돌지 않았으면 보낸 것이 아니다
        assertTrue(grant.due(true, false));
        assertTrue(grant.due(true, false));
    }

    @Test
    void 보내는_명령() {
        assertEquals("pm grant io.github.gjaku1031.pocketop android.permission.WRITE_SECURE_SETTINGS", SecureSettingsGrant.command("io.github.gjaku1031.pocketop"));
    }
}
