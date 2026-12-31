package io.github.gjaku1031.pocketop.only;

import io.github.gjaku1031.pocketop.text.NotShown;

import java.util.Locale;
import java.util.regex.Pattern;

/** 인증 앱인지. 안드로이드가 따로 알려 주지 않아 이름의 낱말로 본다. 아닌 앱을 남기는 것은 괜찮고, 맞는 앱을 끄는 것이 문제다 */
@NotShown("앱 이름에서 찾는 낱말")
final class AuthApps {
    private static final Pattern WORDS = Pattern.compile("otp([^a-z]|$)|(^|[^a-z])(duo|2fa|mfa|auth|tauth|pass|passkey)([^a-z]|$)|authenticator|authy|인증|knox|(^|[^a-z])mdm([^a-z]|$)");

    private AuthApps() { }

    /**
     * @param pkg   패키지
     * @param label 앱의 이름
     * @return 인증하거나 기기를 관리하는 앱으로 보인다
     */
    static boolean is(String pkg, String label) { return WORDS.matcher((pkg + " " + label).toLowerCase(Locale.ROOT)).find(); }
}
