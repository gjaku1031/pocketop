package io.github.gjaku1031.pocketop.ui;

/**
 * 터미널 글꼴 설정({@code termFont}) 하나에서 쓸 글꼴 둘을 정하는 한 곳: 터미널 글자는 사용자가 고른 글꼴,
 * 폰 쪽 아이콘(타일·머리줄 카메라/마이크·에이전트·문라이트·모니터 안내·배터리 옆 번개/콘센트)은 설정과 무관하게 늘 내장 OpenMono Nerd.
 * <p>
 * 예전엔 아이콘이 터미널 글꼴을 그대로 써서, {@code mono}·{@code d2coding} 을 고르면 Nerd 글리프가 빈 네모(□)로 보였다
 * (12-08 실기: 데스크탑 페이지 타일 7개 중 6개). 글꼴 파일 가져오기는 0.6.0 에서 없앴다 (결정 114). 안드로이드 클래스를 쓰지 않는다 (JVM 시험). 실제 Typeface 는 {@link Fonts}.
 *
 * @param terminal 터미널 글꼴의 종류
 * @param terminalAsset 터미널 주 글꼴로 읽을 한 파일짜리 내장 글꼴 (assets/fonts/, D2Coding 만). OpenMono 는 굵게·기울임 짝이 있어
 *                      {@link Fonts#terminal} 이 스타일마다 읽으므로 null, 시스템 고정폭도 null
 * @param iconAsset 아이콘 글꼴 파일: 늘 {@link #ICON_ASSET}
 */
public record FontChoice(Term terminal, String terminalAsset, String iconAsset) {
    /** 터미널 글꼴 종류: 내장 OpenMono Nerd(기본), 내장 D2Coding, 시스템 고정폭 */
    public enum Term { OPENMONO, D2CODING, MONO }

    /** 아이콘을 그리는 내장 Nerd 글꼴 (Nerd 글리프가 든 OpenMono 보통 굵기) */
    public static final String ICON_ASSET = "OpenMonoNerd-Regular.ttf";
    static final String D2CODING_ASSET = "D2Coding-Regular.ttf";

    /**
     * 설정 값(openmono·d2coding·mono)으로. 모르는 값(옛 판의 file 포함)은 기본(OpenMono)
     *
     * @param termFont 설정 {@code termFont} 의 값
     * @return 고른 글꼴
     */
    public static FontChoice of(String termFont) {
        Term t = term(termFont);
        return new FontChoice(t, t == Term.D2CODING ? D2CODING_ASSET : null, ICON_ASSET);
    }

    private static Term term(String s) {
        if (s == null) return Term.OPENMONO;
        switch (s) {
            case "d2coding": return Term.D2CODING;
            case "mono": return Term.MONO;
            default: return Term.OPENMONO;   // openmono, 모르는 값, 옛 판의 file
        }
    }
}
