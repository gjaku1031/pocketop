package io.github.gjaku1031.pocketop.text;

import java.util.Locale;

/**
 * 우분투 안 프로그램에 넘길 언어 (#10): 앱 글과 같은 언어. 값은 게스트가 만들어 두는 로캘 둘({@code deck-guest-setup} 의 LOCALES) 가운데 하나다.
 * 사람이 보는 것(폰 터미널·데스크탑)에만 넘긴다. 앱이 출력을 읽는 명령은 {@link #FIXED}:
 * apt·tar 의 영어 글로 까닭을 가르고, ssh 는 LANG 을 원격 머신에도 넘긴다.
 */
public final class GuestLanguage {
    /** 앱이 출력을 읽는 게스트 명령의 LANG */
    public static final String FIXED = "en_US.UTF-8";

    private GuestLanguage() { }

    /** {@code LANG}: "ko_KR.UTF-8" */
    public static String lang() { return name(Texts.locale()) + ".UTF-8"; }

    /** {@code LANGUAGE} (gettext·KDE 번역 차례): 한국어면 "ko:en" (번역이 없는 글은 영어), 영어면 "en_US" */
    public static String language() {
        Locale l = Texts.locale();
        return l.getLanguage().equals("en") ? name(l) : l.getLanguage() + ":en";
    }

    private static String name(Locale l) { return l.getLanguage() + "_" + l.getCountry(); }
}
