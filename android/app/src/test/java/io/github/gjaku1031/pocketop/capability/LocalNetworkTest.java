package io.github.gjaku1031.pocketop.capability;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import android.app.AppOpsManager;
import org.junit.jupiter.api.Test;

class LocalNetworkTest {
    /** 안드로이드 17 실기: '근처 기기' 를 끄면 권한은 granted=true 그대로이고 앱옵만 ignore 였다 (#110) */
    @Test void 폰_설정에서_끄면_허용됨으로_남아도_못_쓴다() {
        assertFalse(LocalNetwork.allowed(true, AppOpsManager.MODE_IGNORED));
        assertFalse(LocalNetwork.allowed(true, AppOpsManager.MODE_ERRORED));
    }

    @Test void 둘_다_열려_있어야_쓴다() {
        assertTrue(LocalNetwork.allowed(true, AppOpsManager.MODE_ALLOWED));
        assertFalse(LocalNetwork.allowed(false, AppOpsManager.MODE_ALLOWED));
    }
}
