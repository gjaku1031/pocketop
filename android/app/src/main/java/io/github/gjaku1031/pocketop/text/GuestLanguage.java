package io.github.gjaku1031.pocketop.text;

import java.util.Locale;

/**
 * 우분투 안 프로그램에 넘길 언어: 앱 글과 같은 언어. 값은 게스트가 만들어 두는 로캘 둘({@code pocketop-guest-setup} 의 LOCALES) 가운데 하나다.
 * 사람이 보는 것(폰 터미널·데스크탑)에만 넘긴다. 앱이 출력을 읽는 명령은 {@link #FIXED}:
 * apt·tar 의 영어 글로 까닭을 가르고, ssh 는 LANG 을 원격 머신에도 넘긴다.
 */
public final class GuestLanguage {
    /** 앱이 출력을 읽는 게스트 명령의 LANG */
    public static final String FIXED = "en_US.UTF-8";

    /**
     * 게스트 스크립트가 제 글의 언어를 고르는 변수: {@link #code}. 앱이 출력을 읽는 명령에도 넘긴다.
     * LANG 을 바꾸지 않으므로 apt·tar 의 글은 영어로 남고, 설치 단계 이름처럼 앱이 그대로 보이는 글만 따라온다.
     * 사람이 쓰는 터미널·데스크톱에는 넘기지 않는다: 거기서 돌린 스크립트의 글은 영어다 (터미널 글은 영어만, 기획서 결정 128)
     */
    public static final String VARIABLE = "POCKETOP_LANG";

    private GuestLanguage() { }

    /**
     * 게스트 스크립트에 넘길 언어 코드.
     *
     * @return {@link #VARIABLE} 의 값: "ko"·"en"
     */
    public static String code() { return Texts.locale().getLanguage(); }

    /**
     * 사람이 보는 게스트 프로그램(폰 터미널·데스크탑)에 넘길 {@code LANG}.
     *
     * @return "ko_KR.UTF-8" 또는 "en_US.UTF-8"
     */
    public static String lang() { return name(Texts.locale()) + ".UTF-8"; }

    /**
     * {@code LANGUAGE} (gettext·KDE 번역 차례).
     *
     * @return 한국어면 "ko:en" (번역이 없는 글은 영어), 영어면 "en_US"
     */
    public static String language() {
        Locale l = Texts.locale();
        return l.getLanguage().equals("en") ? name(l) : l.getLanguage() + ":en";
    }

    private static String name(Locale l) { return l.getLanguage() + "_" + l.getCountry(); }
}
