package io.github.gjaku1031.pocketop.update;

/** 업데이트 채널 (결정 5·35, ADR-0039). 둘 다 release 종류이고 같은 키로 서명해, 오가도 덮어 깔린다 */
public enum Channel {
    /** 태그 vX.Y.Z. GitHub 의 latest 하나만 본다: 개발판이 쌓이면 마지막 안정판이 목록의 첫 쪽에서 밀려난다 */
    STABLE("v\\d+\\.\\d+\\.\\d+"),
    /** main 빌드 build-N. 목록에서 가장 큰 번호를 고른다 */
    DEV("build-\\d+");

    final java.util.regex.Pattern tag;

    Channel(String tag) { this.tag = java.util.regex.Pattern.compile(tag); }

    /**
     * 저장된 설정 값으로 채널을 고른다.
     *
     * @param stored {@code PocketopSettings.UPDATE_CHANNEL} 의 값 ("dev"·"stable", null 이어도 된다)
     * @return "dev" 면 개발판, 그 밖에는(모르는 값 포함) 안정판
     */
    public static Channel of(String stored) { return "dev".equals(stored) ? DEV : STABLE; }
}
