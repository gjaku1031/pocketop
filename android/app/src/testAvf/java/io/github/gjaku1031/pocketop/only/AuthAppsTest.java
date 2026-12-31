package io.github.gjaku1031.pocketop.only;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 인증 앱을 이름으로 알아본다 */
class AuthAppsTest {
    @Test void 인증_앱() {
        assertTrue(AuthApps.is("com.example.authenticator2", "Example"));
        assertTrue(AuthApps.is("com.example.app", "모바일 인증서"));
        assertTrue(AuthApps.is("com.example.otp", "Example"));
        assertTrue(AuthApps.is("com.example.app", "Example PASS"));
        assertTrue(AuthApps.is("com.example.mdm.agent", "Agent"));
    }

    @Test void 그_밖의_앱() {
        assertFalse(AuthApps.is("com.example.hotplace", "맛집"));
        assertFalse(AuthApps.is("com.example.author", "Author"));
        assertFalse(AuthApps.is("com.example.compass", "나침반"));
        assertFalse(AuthApps.is("com.example.chat", "Chat"));
    }

    @Test void 낱말이_붙은_인증_앱() {
        org.junit.jupiter.api.Assertions.assertAll(
                () -> assertTrue(AuthApps.is("com.example.smartotp", "SmartOTP")),
                () -> assertTrue(AuthApps.is("com.example.motp", "mOTP")),
                () -> assertTrue(AuthApps.is("com.example.duomobile", "Duo Mobile")));
    }
}
